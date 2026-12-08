package rbs.router

import rbs.model.CellTarget
import rbs.model.SeenCell
import rbs.ui.Level

data class GuardEvent(val at: Long, val text: String)

data class GuardInput(
    val now: Long,
    val online: Boolean,
    val hasService: Boolean,
    val servingKey: String?,
    val level: Level?,
    val internetFailures: Int,
    val cells: List<SeenCell>,
    val canSeeNeighbours: Boolean,
    val slowLock: Boolean,
)

sealed interface GuardAction {
    data object None : GuardAction
    data class Switch(val target: CellTarget, val reason: String) : GuardAction
}

class CellGuard(
    private val noServiceMs: Long = 20_000,
    private val weakMs: Long = 60_000,
    private val dwellMs: Long = 90_000,
    private val failBackStableMs: Long = 120_000,
    private val failMemoryMs: Long = 600_000,
) {
    var active: CellTarget? = null
        private set
    var status: String = "Off"
        private set

    private var noServiceSince: Long? = null
    private var weakSince: Long? = null
    private var lastSwitch: Long = 0
    private var primaryGoodSince: Long? = null
    private var probeIndex = 0
    private var nextProbe: Long? = null
    private val failed = HashMap<String, Long>()
    private val switches = ArrayDeque<Long>()

    fun reset() {
        active = null
        status = "Off"
        noServiceSince = null
        weakSince = null
        lastSwitch = 0
        primaryGoodSince = null
        probeIndex = 0
        nextProbe = null
        failed.clear()
        switches.clear()
    }

    fun adopt(target: CellTarget?, now: Long) {
        active = target
        lastSwitch = now
    }

    fun tick(prefs: CellPrefs, input: GuardInput): GuardAction {
        val primary = prefs.primary
        if (!prefs.guardOn || primary == null) {
            status = "Off"
            return GuardAction.None
        }
        val now = input.now
        if (active == null) active = prefs.lock ?: primary
        failed.entries.removeAll { now - it.value > failMemoryMs }
        while (switches.isNotEmpty() && now - switches.first() > 3_600_000) switches.removeFirst()

        noServiceSince = if (!input.online || !input.hasService) noServiceSince ?: now else null
        weakSince = when {
            input.level == Level.POOR -> weakSince ?: now
            input.level != null -> null
            else -> weakSince
        }

        val reason = when {
            noServiceSince?.let { now - it >= noServiceMs } == true -> "no service"
            weakSince?.let { now - it >= weakMs } == true -> "weak signal"
            input.online && input.hasService && input.internetFailures >= 3 && prefs.checkInternet -> "no internet"
            else -> null
        }

        val maxPerHour = if (input.slowLock) 3 else 6
        val canSwitch = now - lastSwitch >= dwellMs && switches.size < maxPerHour
        val current = active

        if (reason != null) {
            status = "Problem: $reason"
            if (!canSwitch) return GuardAction.None
            current?.let { failed[it.key] = now }
            val next = pickNext(prefs, input, current) ?: run {
                status = "Problem: $reason · no other tower to try"
                return GuardAction.None
            }
            if (current?.key == primary.key) scheduleProbe(now, reset = true)
            return switchTo(next, now, reason)
        }

        if (current != null && current.key != primary.key) {
            status = "On backup"
            if (!canSwitch) return GuardAction.None
            val p = input.cells.firstOrNull { it.key == primary.key && now - it.lastSeen < 30_000 }
            val cur = input.cells.firstOrNull { it.key == current.key }
            if (input.canSeeNeighbours && p != null) {
                val better = cur == null || CellFinder.score(p) >= CellFinder.score(cur) + 6
                primaryGoodSince = if (better && p.rsrp != null) primaryGoodSince ?: now else null
                if (primaryGoodSince?.let { now - it >= failBackStableMs } == true) {
                    primaryGoodSince = null
                    return switchTo(primary, now, "main tower is back")
                }
            } else if (!input.canSeeNeighbours) {
                val due = nextProbe ?: scheduleProbe(now, reset = false)
                if (now >= due && primary.key !in failed) {
                    scheduleProbe(now, reset = false)
                    return switchTo(primary, now, "checking if main tower is back")
                }
            }
            return GuardAction.None
        }

        status = "Watching main tower"
        probeIndex = 0
        nextProbe = null
        return GuardAction.None
    }

    private fun scheduleProbe(now: Long, reset: Boolean): Long {
        if (reset) probeIndex = 0
        val steps = longArrayOf(2, 5, 15, 30)
        val at = now + steps[probeIndex.coerceAtMost(steps.size - 1)] * 60_000
        probeIndex++
        nextProbe = at
        return at
    }

    private fun switchTo(t: CellTarget, now: Long, reason: String): GuardAction {
        active = t
        lastSwitch = now
        switches.addLast(now)
        noServiceSince = null
        weakSince = null
        return GuardAction.Switch(t, reason)
    }

    private fun pickNext(prefs: CellPrefs, input: GuardInput, current: CellTarget?): CellTarget? {
        val ordered = (listOfNotNull(prefs.primary) + prefs.backups).distinctBy { it.key }
        ordered.firstOrNull { it.key != current?.key && it.key !in failed }?.let { return it }
        if (!prefs.bestFallback) return null
        return input.cells
            .filter { it.key != current?.key && it.key !in failed && input.now - it.lastSeen < 600_000 }
            .maxByOrNull { CellFinder.score(it) }
            ?.target
    }
}
