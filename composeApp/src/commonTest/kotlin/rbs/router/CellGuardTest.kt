package rbs.router

import rbs.model.CellSource
import rbs.model.CellTarget
import rbs.model.Rat
import rbs.model.SeenCell
import rbs.ui.Level
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CellGuardTest {
    private val main = CellTarget(Rat.LTE, 1650, 100, 3)
    private val backup = CellTarget(Rat.LTE, 3750, 200, 8)
    private val prefs = CellPrefs(guardOn = true, primary = main, backups = listOf(backup), lock = main)

    private fun cell(t: CellTarget, rsrp: Int, sinr: Double, seen: Long) =
        SeenCell(t.rat, t.arfcn, t.pci, t.band, rsrp = rsrp, sinr = sinr, lastSeen = seen, source = CellSource.NEIGHBOUR)

    private fun input(now: Long, level: Level? = Level.GOOD, service: Boolean = true, net: Int = 0, cells: List<SeenCell> = emptyList(), neighbours: Boolean = true) =
        GuardInput(now, online = true, hasService = service, servingKey = null, level = level, internetFailures = net, cells = cells, canSeeNeighbours = neighbours, slowLock = false)

    @Test fun staysPutWhenHealthy() {
        val g = CellGuard()
        g.adopt(main, 0)
        assertIs<GuardAction.None>(g.tick(prefs, input(200_000)))
    }

    @Test fun switchesToBackupAfterNoService() {
        val g = CellGuard()
        g.adopt(main, 0)
        assertIs<GuardAction.None>(g.tick(prefs, input(100_000, service = false)))
        val a = g.tick(prefs, input(121_000, service = false))
        assertIs<GuardAction.Switch>(a)
        assertEquals(backup.key, a.target.key)
        assertEquals("no service", a.reason)
    }

    @Test fun shortWeakDipDoesNotSwitch() {
        val g = CellGuard()
        g.adopt(main, 0)
        g.tick(prefs, input(100_000, level = Level.POOR))
        g.tick(prefs, input(130_000, level = Level.POOR))
        assertIs<GuardAction.None>(g.tick(prefs, input(140_000, level = Level.FAIR)))
        assertIs<GuardAction.None>(g.tick(prefs, input(200_000, level = Level.POOR)))
    }

    @Test fun switchesOnRepeatedInternetFailures() {
        val g = CellGuard()
        g.adopt(main, 0)
        val a = g.tick(prefs, input(100_000, net = 3))
        assertIs<GuardAction.Switch>(a)
        assertEquals("no internet", a.reason)
    }

    @Test fun failsBackWhenMainIsStrongForAWhile() {
        val g = CellGuard()
        g.adopt(backup, 0)
        val strong = { t: Long -> listOf(cell(main, -85, 18.0, t), cell(backup, -100, 5.0, t)) }
        assertIs<GuardAction.None>(g.tick(prefs, input(100_000, cells = strong(100_000))))
        val a = g.tick(prefs, input(230_000, cells = strong(230_000)))
        assertIs<GuardAction.Switch>(a)
        assertEquals(main.key, a.target.key)
    }

    @Test fun probesMainOnBackoffWhenNeighboursAreHidden() {
        val g = CellGuard()
        g.adopt(backup, 0)
        assertIs<GuardAction.None>(g.tick(prefs, input(100_000, neighbours = false)))
        val a = g.tick(prefs, input(100_000 + 2 * 60_000 + 1, neighbours = false))
        assertIs<GuardAction.Switch>(a)
        assertTrue(a.reason.contains("main tower"))
    }

    @Test fun fallsBackToBestCellWhenListIsExhausted() {
        val g = CellGuard()
        g.adopt(main, 0)
        val other = CellTarget(Rat.LTE, 500, 300, 1)
        val p = prefs.copy(backups = emptyList())
        val a = g.tick(p, input(100_000, net = 3, cells = listOf(cell(other, -90, 12.0, 99_000))))
        assertIs<GuardAction.Switch>(a)
        assertEquals(other.key, a.target.key)
    }

    @Test fun offWhenDisabled() {
        val g = CellGuard()
        assertIs<GuardAction.None>(g.tick(prefs.copy(guardOn = false), input(500_000, service = false)))
        assertEquals("Off", g.status)
    }
}
