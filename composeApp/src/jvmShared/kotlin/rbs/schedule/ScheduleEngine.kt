package rbs.schedule

import kotlinx.coroutines.CancellationException
import rbs.router.ActionResult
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

object ScheduleEngine {
    private const val SLACK_MS = 30_000L

    private fun base(rule: ScheduleRule): Long = when {
        rule.lastRun > 0 -> rule.lastRun
        rule.kind == ScheduleKind.ROTATE -> rule.created - rule.intervalMin * 60_000L
        else -> rule.created
    }

    fun nextFireAfter(rule: ScheduleRule, after: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (!rule.enabled || rule.masks.isEmpty()) return null
        val time = LocalTime.of(rule.minuteOfDay / 60, rule.minuteOfDay % 60)
        return when (rule.kind) {
            ScheduleKind.DAILY -> {
                val start = Instant.ofEpochMilli(after).atZone(zone).toLocalDate()
                (0..7).asSequence()
                    .map { start.plusDays(it.toLong()) }
                    .filter { d -> rule.days == 0 || (rule.days shr (d.dayOfWeek.value - 1)) and 1 == 1 }
                    .map { d -> d.atTime(time).atZone(zone).toInstant().toEpochMilli() }
                    .firstOrNull { it > after }
            }
            ScheduleKind.ONCE -> runCatching { LocalDate.parse(rule.onceDate) }.getOrNull()
                ?.atTime(time)?.atZone(zone)?.toInstant()?.toEpochMilli()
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
        if (t <= now + SLACK_MS) return "Due now"
        val z = Instant.ofEpochMilli(t).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val fmt = when (z.toLocalDate()) {
            today -> DateTimeFormatter.ofPattern("'today' HH:mm")
            today.plusDays(1) -> DateTimeFormatter.ofPattern("'tomorrow' HH:mm")
            else -> DateTimeFormatter.ofPattern("EEE d MMM HH:mm")
        }
        return "Next " + z.format(fmt)
    }

    suspend fun runDue(
        store: ScheduleStore,
        settings: Settings,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
        backendFactory: (Settings) -> RouterBackend = RouterBackendFactory::create,
    ): String? {
        val state = store.load()
        val due = state.rules.mapNotNull { r -> pending(r, zone)?.takeIf { it <= now + SLACK_MS }?.let { r to it } }
        if (due.isEmpty()) return null
        val (pick, _) = due.maxBy { it.second }
        val mask = pick.maskToApply() ?: return null
        val result = apply(settings, mask, backendFactory)
        val dueIds = due.map { it.first.id }.toSet()
        val stamp = Instant.ofEpochMilli(now).atZone(zone).format(DateTimeFormatter.ofPattern("EEE HH:mm"))
        val status = "$stamp · ${pick.name.ifBlank { pick.kind.label }}: ${result.message}"
        val fresh = store.load()
        store.save(
            fresh.copy(
                lastStatus = status,
                rules = fresh.rules.map { r ->
                    if (r.id !in dueIds) r
                    else r.copy(
                        lastRun = now,
                        rotateIndex = if (r.kind == ScheduleKind.ROTATE) r.rotateIndex + 1 else r.rotateIndex,
                        enabled = r.enabled && r.kind != ScheduleKind.ONCE,
                    )
                },
            ),
        )
        return status
    }

    suspend fun apply(
        settings: Settings,
        mask: ULong,
        backendFactory: (Settings) -> RouterBackend = RouterBackendFactory::create,
    ): ActionResult {
        var backend: RouterBackend? = null
        return try {
            backend = backendFactory(settings)
            val st = backend.readOnce(RouterStatus())
            val sup = st.supported?.lteMask ?: 0uL
            if (st.cfg != null && RouterOps.sameLock(st.cfg.lteMask, mask, sup)) {
                ActionResult(true, "Already on ${RouterOps.presetLabel(mask, sup)}")
            } else {
                val (res, _) = backend.setLteBands(mask, st)
                if (res.success) ActionResult(true, "Switched to ${RouterOps.presetLabel(mask, sup)}") else res
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            ActionResult(false, e.message ?: e::class.simpleName ?: "Failed")
        } finally {
            runCatching { backend?.close() }
        }
    }
}
