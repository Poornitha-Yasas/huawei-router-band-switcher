package rbs.schedule

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rbs.at.BandMask

enum class ScheduleKind(val label: String) { DAILY("Daily"), ONCE("One time"), ROTATE("Rotate") }

data class ScheduleRule(
    val id: Long,
    val name: String = "",
    val enabled: Boolean = true,
    val kind: ScheduleKind = ScheduleKind.DAILY,
    val minuteOfDay: Int = 8 * 60,
    val days: Int = 0,
    val onceDate: String = "",
    val intervalMin: Int = 60,
    val masks: List<ULong> = emptyList(),
    val rotateIndex: Int = 0,
    val lastRun: Long = 0L,
    val created: Long = 0L,
) {
    fun maskToApply(): ULong? = when {
        masks.isEmpty() -> null
        kind == ScheduleKind.ROTATE -> masks[rotateIndex.mod(masks.size)]
        else -> masks.first()
    }
}

data class ScheduleState(val rules: List<ScheduleRule> = emptyList(), val lastStatus: String? = null)

interface ScheduleStore {
    fun load(): ScheduleState
    fun save(state: ScheduleState)
}

object ScheduleCodec {
    const val RULES_KEY = "schedules_v1"
    const val STATUS_KEY = "schedule_status"
    private val dateRegex = Regex("""^\d{4}-\d{2}-\d{2}$""")
    private val timeRegex = Regex("""^(\d{1,2}):(\d{2})$""")

    fun encode(rules: List<ScheduleRule>): String = rules.joinToString(";") { r ->
        listOf(
            r.id.toString(),
            r.name.filterNot { it == '|' || it == ';' }.take(40),
            if (r.enabled) "1" else "0",
            r.kind.name,
            r.minuteOfDay.toString(),
            r.days.toString(),
            r.onceDate,
            r.intervalMin.toString(),
            r.masks.joinToString(",") { BandMask.hex(it) },
            r.rotateIndex.toString(),
            r.lastRun.toString(),
            r.created.toString(),
        ).joinToString("|")
    }

    fun decode(raw: String?): List<ScheduleRule> = raw.orEmpty().split(';').filter { it.isNotBlank() }.mapNotNull { line ->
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
                masks = f[8].split(',').mapNotNull { BandMask.parse(it) }.filter { it != 0uL },
                rotateIndex = f[9].toInt(),
                lastRun = f[10].toLong(),
                created = f[11].toLong(),
            )
        }.getOrNull()
    }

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
    override fun load() = ScheduleState(ScheduleCodec.decode(get(ScheduleCodec.RULES_KEY)), get(ScheduleCodec.STATUS_KEY)?.takeIf { it.isNotBlank() })
    override fun save(state: ScheduleState) {
        put(ScheduleCodec.RULES_KEY, ScheduleCodec.encode(state.rules))
        put(ScheduleCodec.STATUS_KEY, state.lastStatus.orEmpty())
    }
}

class ScheduleController(
    private val store: ScheduleStore,
    private val describeNext: (ScheduleRule) -> String,
    private val applyNow: suspend (ULong) -> String,
    private val onChanged: () -> Unit,
    private val now: () -> Long,
    val backgroundNote: String,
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
        s.copy(rules = s.rules.map { if (it.id == id) it.copy(enabled = on, created = if (on) now() else it.created, lastRun = if (on) 0L else it.lastRun) else it })
    }

    fun nextLabel(rule: ScheduleRule): String = describeNext(rule)

    suspend fun runNow(rule: ScheduleRule): String {
        val mask = rule.maskToApply() ?: return "No bands set"
        val msg = applyNow(mask)
        mutate { s -> s.copy(lastStatus = "Run now · ${rule.name.ifBlank { rule.kind.label }}: $msg") }
        return msg
    }
}
