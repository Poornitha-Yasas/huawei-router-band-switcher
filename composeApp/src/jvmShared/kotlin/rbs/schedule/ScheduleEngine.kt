package rbs.schedule

import kotlinx.coroutines.CancellationException
import rbs.model.NetMode
import rbs.router.BackendSession
import rbs.router.FreshSession
import rbs.router.RouterBackend
import rbs.router.RouterBackendFactory
import rbs.router.RouterOps
import rbs.router.RouterStatus
import rbs.router.Settings
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class ApplyOutcome(val ok: Boolean, val message: String, val before: BandStep?)

object ScheduleEngine {
    private const val SLACK_MS = 30_000L

    private fun base(rule: ScheduleRule): Long = when {
        rule.lastRun > 0 -> rule.lastRun
        rule.kind == ScheduleKind.ROTATE -> rule.created - rule.intervalMin * 60_000L
        else -> rule.created
    }

    private fun nextDaily(minuteOfDay: Int, days: Int, after: Long, zone: ZoneId): Long? {
        val time = LocalTime.of(minuteOfDay / 60, minuteOfDay % 60)
        val start = Instant.ofEpochMilli(after).atZone(zone).toLocalDate()
        return (0..8).asSequence()
            .map { start.plusDays(it.toLong()) }
            .filter { d -> days == 0 || (days shr (d.dayOfWeek.value - 1)) and 1 == 1 }
            .map { d -> d.atTime(time).atZone(zone).toInstant().toEpochMilli() }
            .firstOrNull { it > after }
    }

    fun windowEndAfter(rule: ScheduleRule, start: Long, zone: ZoneId = ZoneId.systemDefault()): Long? =
        rule.endMinute?.let { nextDaily(it, 0, start, zone) }

    fun nextFireAfter(rule: ScheduleRule, after: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (!rule.enabled || rule.steps.isEmpty()) return null
        return when (rule.kind) {
            ScheduleKind.DAILY ->
                if (rule.isWindow && rule.inWindow) windowEndAfter(rule, after, zone)
                else nextDaily(rule.minuteOfDay, rule.days, after, zone)
            ScheduleKind.ONCE -> runCatching { LocalDate.parse(rule.onceDate) }.getOrNull()
                ?.atTime(LocalTime.of(rule.minuteOfDay / 60, rule.minuteOfDay % 60))?.atZone(zone)?.toInstant()?.toEpochMilli()
                ?.takeIf { it > after }
            ScheduleKind.ROTATE -> after + rule.intervalMin.coerceAtLeast(ScheduleCodec.MIN_INTERVAL) * 60_000L
        }
    }

    fun pending(rule: ScheduleRule, zone: ZoneId = ZoneId.systemDefault()): Long? = nextFireAfter(rule, base(rule), zone)

    fun nextWake(state: ScheduleState, now: Long, zone: ZoneId = ZoneId.systemDefault()): Long? =
        state.rules.mapNotNull { pending(it, zone) }.minOrNull()?.coerceAtLeast(now + 1_000)

    fun describeNext(rule: ScheduleRule, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        if (!rule.enabled) return "Off"
        val t = pending(rule, zone) ?: return if (rule.kind == ScheduleKind.ONCE && rule.lastRun > 0) "Done" else "Never"
        val what = if (rule.isWindow && rule.inWindow) "Switches back" else "Next"
        if (t <= now + SLACK_MS) return "Due now"
        val z = Instant.ofEpochMilli(t).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val fmt = when (z.toLocalDate()) {
            today -> DateTimeFormatter.ofPattern("'today' HH:mm")
            today.plusDays(1) -> DateTimeFormatter.ofPattern("'tomorrow' HH:mm")
            else -> DateTimeFormatter.ofPattern("EEE d MMM HH:mm")
        }
        return "$what " + z.format(fmt)
    }

    suspend fun runDue(
        store: ScheduleStore,
        settings: Settings,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
        session: BackendSession? = null,
        backendFactory: (Settings) -> RouterBackend = RouterBackendFactory::create,
    ): String? {
        val sess = session ?: FreshSession { backendFactory(settings) }
        val due = store.load().rules
            .mapNotNull { r -> pending(r, zone)?.takeIf { it <= now + SLACK_MS }?.let { r to it } }
            .sortedBy { it.second }
        if (due.isEmpty()) return null
        val stamp = Instant.ofEpochMilli(now).atZone(zone).format(DateTimeFormatter.ofPattern("EEE HH:mm"))
        var status: String? = null
        for ((rule, scheduledAt) in due) {
            val title = rule.name.ifBlank { rule.kind.label }
            val (updated, entry) = runOne(rule, scheduledAt, title, now, zone, sess)
            val fresh = store.load()
            store.save(
                fresh.copy(
                    lastStatus = "$stamp · $title: ${entry.message}",
                    rules = fresh.rules.map { if (it.id == rule.id) updated else it },
                ).withHistory(entry),
            )
            status = "$stamp · $title: ${entry.message}"
        }
        return status
    }

    private suspend fun runOne(
        rule: ScheduleRule,
        scheduledAt: Long,
        title: String,
        now: Long,
        zone: ZoneId,
        session: BackendSession,
    ): Pair<ScheduleRule, HistoryEntry> {
        if (rule.isWindow && rule.inWindow) {
            val back = rule.revert
            val out = if (back == null) ApplyOutcome(true, "Nothing to switch back to", null) else apply(session, back)
            val r = rule.copy(lastRun = now, inWindow = false, revert = null)
            return r to HistoryEntry(now, "$title (end)", back?.label() ?: "--", out.ok, out.message)
        }
        val step = rule.stepToApply() ?: return rule.copy(lastRun = now) to HistoryEntry(now, title, "--", false, "No bands set")
        if (rule.isWindow) {
            val end = windowEndAfter(rule, scheduledAt, zone)
            if (end != null && end <= now) {
                return rule.copy(lastRun = now) to HistoryEntry(now, title, step.label(), false, "Missed window, skipped")
            }
            val out = apply(session, step)
            val r = rule.copy(lastRun = now, inWindow = out.ok, revert = if (out.ok) out.before else null)
            return r to HistoryEntry(now, "$title (start)", step.label(), out.ok, out.message)
        }
        val out = apply(session, step)
        val r = rule.copy(
            lastRun = now,
            rotateIndex = if (rule.kind == ScheduleKind.ROTATE) rule.rotateIndex + 1 else rule.rotateIndex,
            enabled = rule.enabled && rule.kind != ScheduleKind.ONCE,
        )
        return r to HistoryEntry(now, title, step.label(), out.ok, out.message)
    }

    suspend fun apply(
        settings: Settings,
        step: BandStep,
        backendFactory: (Settings) -> RouterBackend = RouterBackendFactory::create,
    ): ApplyOutcome = apply(FreshSession { backendFactory(settings) }, step)

    suspend fun apply(session: BackendSession, step: BandStep): ApplyOutcome =
        try {
            session.use { b -> applyWith(b, step) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            ApplyOutcome(false, e.message ?: e::class.simpleName ?: "Failed", null)
        }

    private suspend fun applyWith(b: RouterBackend, step: BandStep): ApplyOutcome {
        run {
            var st = b.readOnce(RouterStatus())
            val cfg = st.cfg
            val sup = st.supported?.lteMask ?: 0uL
            val before = cfg?.let { BandStep(lte = it.lteMask, nr = it.nrMask, mode = NetMode.fromCode(it.acqOrder)) }
            val caps = b.capabilities
            val parts = mutableListOf<String>()
            var ok = true
            step.mode?.let { m ->
                when {
                    !caps.canSetMode -> parts += "mode skipped: not supported"
                    st.cfg?.acqOrder == m.code -> parts += m.label
                    else -> {
                        val (r, s) = b.setMode(m, st)
                        st = s
                        if (r.success) parts += m.label else { ok = false; parts += "mode: ${r.message}" }
                    }
                }
            }
            step.lte?.let { mask ->
                val label = RouterOps.presetLabel(mask, sup)
                when {
                    !caps.canLockBands -> { ok = false; parts += "LTE skipped: not supported" }
                    RouterOps.sameLock(st.cfg?.lteMask, mask, sup) -> parts += label
                    else -> {
                        val (r, s) = b.setLteBands(mask, st)
                        st = s
                        if (r.success) parts += label else { ok = false; parts += "LTE: ${r.message}" }
                    }
                }
            }
            step.nr?.takeIf { it.isNotEmpty() }?.let { bands ->
                val label = bands.sorted().joinToString("+") { "n$it" }
                when {
                    !caps.canLockNrBands -> parts += "NR skipped: not supported"
                    st.cfg?.nrMask == bands -> parts += label
                    else -> {
                        val (r, s) = b.setNrBands(bands, st)
                        st = s
                        if (r.success) parts += label else { ok = false; parts += "NR: ${r.message}" }
                    }
                }
            }
            return ApplyOutcome(ok, parts.joinToString(", ").ifEmpty { "Nothing to change" }, before)
        }
    }
}
