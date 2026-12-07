package rbs.schedule

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rbs.at.BandMask
import rbs.model.NetMode
import rbs.router.RouterOps

enum class ScheduleKind(val label: String) { DAILY("Daily"), ONCE("One time"), ROTATE("Rotate") }

data class BandStep(val lte: ULong? = null, val nr: Set<Int>? = null, val mode: NetMode? = null) {
    val isEmpty: Boolean get() = lte == null && nr.isNullOrEmpty() && mode == null

    fun label(supported: ULong = 0uL): String = listOfNotNull(
        lte?.let { RouterOps.presetLabel(it, supported) },
        nr?.takeIf { it.isNotEmpty() }?.sorted()?.joinToString("+") { "n$it" },
        mode?.label,
    ).joinToString(" · ").ifEmpty { "No change" }
}

data class ScheduleRule(
    val id: Long,
    val name: String = "",
    val enabled: Boolean = true,
    val kind: ScheduleKind = ScheduleKind.DAILY,
    val minuteOfDay: Int = 8 * 60,
    val days: Int = 0,
    val onceDate: String = "",
    val intervalMin: Int = 60,
    val steps: List<BandStep> = emptyList(),
    val rotateIndex: Int = 0,
    val lastRun: Long = 0L,
    val created: Long = 0L,
    val endMinute: Int? = null,
    val inWindow: Boolean = false,
    val revert: BandStep? = null,
) {
    val isWindow: Boolean get() = kind == ScheduleKind.DAILY && endMinute != null && endMinute != minuteOfDay

    fun stepToApply(): BandStep? = when {
        steps.isEmpty() -> null
        kind == ScheduleKind.ROTATE -> steps[rotateIndex.mod(steps.size)]
        else -> steps.first()
    }
}

data class HistoryEntry(val at: Long, val rule: String, val step: String, val ok: Boolean, val message: String)

data class ScheduleState(
    val rules: List<ScheduleRule> = emptyList(),
    val lastStatus: String? = null,
    val history: List<HistoryEntry> = emptyList(),
) {
    fun withHistory(e: HistoryEntry): ScheduleState = copy(history = (listOf(e) + history).take(ScheduleCodec.HISTORY_MAX))
}

interface ScheduleStore {
    fun load(): ScheduleState
    fun save(state: ScheduleState)
}

object ScheduleCodec {
    const val RULES_KEY_V1 = "schedules_v1"
    const val RULES_KEY = "schedules_v2"
    const val STATUS_KEY = "schedule_status"
    const val HISTORY_KEY = "schedule_history"
    const val HISTORY_MAX = 20
    private val dateRegex = Regex("""^\d{4}-\d{2}-\d{2}$""")
    private val timeRegex = Regex("""^(\d{1,2}):(\d{2})$""")

    private fun clean(s: String, max: Int) = s.filterNot { it == '|' || it == ';' || it == '\n' }.take(max)

    fun encodeStep(st: BandStep): String = listOf(
        st.lte?.let { BandMask.hex(it) } ?: "-",
        st.nr?.sorted()?.joinToString("+") ?: "-",
        st.mode?.code ?: "-",
    ).joinToString("/")

    fun decodeStep(raw: String): BandStep? {
        val f = raw.split('/')
        if (f.size != 3) return null
        return BandStep(
            lte = f[0].takeIf { it != "-" }?.let { BandMask.parse(it) },
            nr = f[1].takeIf { it != "-" }?.split('+')?.mapNotNull { it.toIntOrNull() }?.toSet(),
            mode = f[2].takeIf { it != "-" }?.let { NetMode.fromCode(it) },
        ).takeIf { !it.isEmpty }
    }

    fun encode(rules: List<ScheduleRule>): String = rules.joinToString(";") { r ->
        listOf(
            r.id.toString(),
            clean(r.name, 40),
            if (r.enabled) "1" else "0",
            r.kind.name,
            r.minuteOfDay.toString(),
            r.days.toString(),
            r.onceDate,
            r.intervalMin.toString(),
            r.steps.joinToString(",") { encodeStep(it) },
            r.rotateIndex.toString(),
            r.lastRun.toString(),
            r.created.toString(),
            (r.endMinute ?: -1).toString(),
            if (r.inWindow) "1" else "0",
            r.revert?.let { encodeStep(it) }.orEmpty(),
        ).joinToString("|")
    }

    fun decode(raw: String?): List<ScheduleRule> = raw.orEmpty().split(';').filter { it.isNotBlank() }.mapNotNull { line ->
        val f = line.split('|')
        if (f.size < 15) return@mapNotNull null
        runCatching {
            ScheduleRule(
                id = f[0].toLong(),
                name = f[1],
                enabled = f[2] == "1",
                kind = ScheduleKind.valueOf(f[3]),
                minuteOfDay = f[4].toInt().coerceIn(0, 1439),
                days = f[5].toInt() and 0x7F,
                onceDate = f[6],
                intervalMin = f[7].toInt().coerceAtLeast(MIN_INTERVAL),
                steps = f[8].split(',').filter { it.isNotBlank() }.mapNotNull { decodeStep(it) },
                rotateIndex = f[9].toInt(),
                lastRun = f[10].toLong(),
                created = f[11].toLong(),
                endMinute = f[12].toInt().takeIf { it in 0..1439 },
                inWindow = f[13] == "1",
                revert = f[14].takeIf { it.isNotBlank() }?.let { decodeStep(it) },
            )
        }.getOrNull()
    }

    fun decodeV1(raw: String?): List<ScheduleRule> = raw.orEmpty().split(';').filter { it.isNotBlank() }.mapNotNull { line ->
        val f = line.split('|')
        if (f.size < 12) return@mapNotNull null
        runCatching {
            ScheduleRule(
                id = f[0].toLong(),
                name = f[1],
                enabled = f[2] == "1",
                kind = ScheduleKind.valueOf(f[3]),
                minuteOfDay = f[4].toInt().coerceIn(0, 1439),
                days = f[5].toInt() and 0x7F,
                onceDate = f[6],
                intervalMin = f[7].toInt().coerceAtLeast(MIN_INTERVAL),
                steps = f[8].split(',').mapNotNull { BandMask.parse(it) }.filter { it != 0uL }.map { BandStep(lte = it) },
                rotateIndex = f[9].toInt(),
                lastRun = f[10].toLong(),
                created = f[11].toLong(),
            )
        }.getOrNull()
    }

    fun encodeHistory(h: List<HistoryEntry>): String = h.take(HISTORY_MAX).joinToString(";") { e ->
        listOf(e.at.toString(), if (e.ok) "1" else "0", clean(e.rule, 40), clean(e.step, 60), clean(e.message, 160)).joinToString("|")
    }

    fun decodeHistory(raw: String?): List<HistoryEntry> = raw.orEmpty().split(';').filter { it.isNotBlank() }.mapNotNull { line ->
        val f = line.split('|')
        if (f.size < 5) null else f[0].toLongOrNull()?.let { HistoryEntry(it, f[2], f[3], f[1] == "1", f[4]) }
    }.take(HISTORY_MAX)

    fun parseTime(s: String): Int? = timeRegex.matchEntire(s.trim())?.let { m ->
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        if (h in 0..23 && min in 0..59) h * 60 + min else null
    }

    fun formatTime(minuteOfDay: Int): String =
        "${(minuteOfDay / 60).toString().padStart(2, '0')}:${(minuteOfDay % 60).toString().padStart(2, '0')}"

    fun isDate(s: String): Boolean = dateRegex.matches(s.trim())

    const val MIN_INTERVAL = 5

    fun dateToUtcMillis(s: String): Long? {
        if (!isDate(s)) return null
        val (y, m, d) = s.trim().split('-').map { it.toInt() }
        val yy = if (m <= 2) y - 1 else y
        val era = (if (yy >= 0) yy else yy - 399) / 400
        val yoe = yy - era * 400
        val doy = (153 * (if (m > 2) m - 3 else m + 9) + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return (era * 146097L + doe - 719468) * 86_400_000L
    }

    fun utcMillisToDate(millis: Long): String {
        val z = millis.floorDiv(86_400_000L) + 719468
        val era = z.floorDiv(146097L)
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        val y = yoe + era * 400 + if (m <= 2) 1 else 0
        return "${y.toString().padStart(4, '0')}-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"
    }
    val DAY_LABELS = listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")
}

class KeyValueScheduleStore(
    private val get: (String) -> String?,
    private val put: (String, String) -> Unit,
) : ScheduleStore {
    override fun load(): ScheduleState {
        val v2 = get(ScheduleCodec.RULES_KEY)
        val rules = if (v2 != null) ScheduleCodec.decode(v2) else ScheduleCodec.decodeV1(get(ScheduleCodec.RULES_KEY_V1))
        return ScheduleState(
            rules,
            get(ScheduleCodec.STATUS_KEY)?.takeIf { it.isNotBlank() },
            ScheduleCodec.decodeHistory(get(ScheduleCodec.HISTORY_KEY)),
        )
    }

    override fun save(state: ScheduleState) {
        put(ScheduleCodec.RULES_KEY, ScheduleCodec.encode(state.rules))
        put(ScheduleCodec.STATUS_KEY, state.lastStatus.orEmpty())
        put(ScheduleCodec.HISTORY_KEY, ScheduleCodec.encodeHistory(state.history))
    }
}

class ScheduleController(
    private val store: ScheduleStore,
    private val describeNext: (ScheduleRule) -> String,
    private val applyNow: suspend (BandStep) -> Pair<Boolean, String>,
    private val onChanged: () -> Unit,
    private val now: () -> Long,
    val backgroundNote: String,
    val formatStamp: (Long) -> String = { it.toString() },
) {
    private val _state = MutableStateFlow(store.load())
    val state: StateFlow<ScheduleState> = _state.asStateFlow()

    fun reload() {
        _state.value = store.load()
    }

    private fun mutate(block: (ScheduleState) -> ScheduleState) {
        val next = block(store.load())
        store.save(next)
        _state.value = next
        onChanged()
    }

    fun newId(): Long = now()

    fun upsert(rule: ScheduleRule) = mutate { s ->
        val stamped = if (rule.created == 0L) rule.copy(created = now()) else rule
        val exists = s.rules.any { it.id == rule.id }
        s.copy(rules = if (exists) s.rules.map { if (it.id == rule.id) stamped else it } else s.rules + stamped)
    }

    fun delete(id: Long) = mutate { s -> s.copy(rules = s.rules.filterNot { it.id == id }) }

    fun setEnabled(id: Long, on: Boolean) = mutate { s ->
        s.copy(rules = s.rules.map { if (it.id == id) it.copy(enabled = on, created = if (on) now() else it.created, lastRun = if (on) 0L else it.lastRun, inWindow = false, revert = null) else it })
    }

    fun nextLabel(rule: ScheduleRule): String = describeNext(rule)

    suspend fun runNow(rule: ScheduleRule): String {
        val step = rule.stepToApply() ?: return "No bands set"
        val (ok, msg) = applyNow(step)
        val title = rule.name.ifBlank { rule.kind.label }
        mutate { s -> s.copy(lastStatus = "Run now · $title: $msg").withHistory(HistoryEntry(now(), "$title (run now)", step.label(), ok, msg)) }
        return msg
    }
}
