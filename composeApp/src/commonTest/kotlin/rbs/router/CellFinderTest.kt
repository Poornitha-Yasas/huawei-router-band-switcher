package rbs.router

import rbs.at.AtParser
import rbs.model.CellTarget
import rbs.model.Rat
import rbs.model.SeenCell
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CellFinderTest {
    @Test fun mergeKeepsBestRsrpAndClearsOldServing() {
        val a = SeenCell(Rat.LTE, 1650, 10, 3, rsrp = -90, lastSeen = 1, serving = true)
        val b = SeenCell(Rat.LTE, 3750, 20, 8, rsrp = -100, lastSeen = 2, serving = true)
        val merged = CellFinder.merge(CellFinder.merge(emptyList(), listOf(a)), listOf(b, a.copy(rsrp = -95, serving = false, lastSeen = 2)))
        val ma = merged.first { it.pci == 10 }
        assertEquals(-90, ma.bestRsrp)
        assertEquals(false, ma.serving)
        assertEquals(true, merged.first { it.pci == 20 }.serving)
    }

    @Test fun mergeIsCapped() {
        val many = (1..100).map { SeenCell(Rat.LTE, it, it, lastSeen = it.toLong()) }
        assertEquals(CellFinder.MAX, CellFinder.merge(emptyList(), many).size)
    }

    @Test fun distanceFromTimingAdvanceAndEstimate() {
        assertEquals(781.2, TowerDistance.fromTa(10, Rat.LTE)!!, 0.01)
        val near = TowerDistance.estimate(-75, 3)!!
        val far = TowerDistance.estimate(-110, 3)!!
        assertTrue(near < far)
        assertTrue(far in 1000.0..10_000.0)
        assertEquals("≈ 1.2 km", TowerDistance.label(1234.0, rough = true))
    }

    @Test fun parsesHuaweiNeighbourList() {
        val cells = AtParser.monnc(listOf("LTE,1650,0x1F,-97,-11,40", "NR,627264,0x2A,-90,-12,15", "GSM,1,2"), 5)
        assertEquals(2, cells.size)
        assertEquals(31, cells[0].pci)
        assertEquals(3, cells[0].band)
        assertEquals(-97, cells[0].rsrp)
        assertEquals(15.0, cells[1].sinr)
    }

    @Test fun parsesZteNeighbourString() {
        val cells = ZteHttpCodec.neighbours("1650,31,-97,-11;3750,200,-104,-14")
        assertEquals(2, cells.size)
        assertEquals(8, cells[1].band)
        assertEquals(-104, cells[1].rsrp)
    }

    @Test fun cellPrefsRoundTrip() {
        val p = CellPrefs(
            lock = CellTarget(Rat.LTE, 1650, 31, 3),
            lockSoft = true,
            restoreMask = 0x85uL,
            guardOn = true,
            primary = CellTarget(Rat.LTE, 1650, 31, 3),
            backups = listOf(CellTarget(Rat.NR, 627264, 42, 78, 30)),
            lookup = LookupMode.BEACONDB,
            homeLat = 6.9271,
            homeLon = 79.8612,
            towers = mapOf("41302:1:123" to TowerFix(6.9, 79.8, 500)),
        )
        assertEquals(p, CellPrefs.decode(p.encode()))
        assertEquals(CellPrefs(), CellPrefs.decode(null))
        assertNotNull(CellTarget.decode(p.lock!!.encode()))
    }

    @Test fun quectelServingCellWithNsa() {
        val lines = listOf(
            "\"servingcell\",\"NOCONN\"",
            "\"LTE\",\"FDD\",413,02,1A2B3C4,123,1650,3,5,5,ABCD,-95,-10,-65,15,9,230,-",
            "\"NR5G-NSA\",413,02,456,-88,20,-11,627264,78,12,1",
        )
        val s = QuectelCodec.serving(lines, null)!!
        assertEquals(1650, s.freq!!.dlEarfcn)
        assertEquals(123, s.cell!!.pci)
        assertEquals(-95, s.signal!!.rsrp)
        assertEquals(15.0, s.signal!!.sinr)
        assertEquals(78, s.nr!!.band)
        assertEquals(true, s.sys!!.hasService)
        val n = QuectelCodec.neighbours(listOf("\"neighbourcell intra\",\"LTE\",1650,77,-12,-101,-70,8,30,0"))
        assertEquals(77, n.single().pci)
        assertEquals("AT+QNWLOCK=\"common/4g\",1,1650,77", QuectelCodec.lock(CellTarget(Rat.LTE, 1650, 77), legacy = false))
        assertEquals(setOf(1, 3, 78), QuectelCodec.bandList("\"nr5g_band\",1:3:78"))
    }
}
