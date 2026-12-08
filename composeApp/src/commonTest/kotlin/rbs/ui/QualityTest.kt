package rbs.ui

import rbs.model.NrSignal
import rbs.model.Signal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class QualityTest {
    @Test fun strongRssiWithMiddlingRsrpAndCleanSinrIsGood() {
        val r = Quality.overall(Signal("LTE", rssi = -65, rsrp = -98, sinr = 18.0))!!
        assertEquals(Level.GOOD, r.level)
        assertEquals(Level.FAIR, r.strength)
        assertEquals(Level.EXCELLENT, r.quality)
    }

    @Test fun strongAndCleanIsExcellent() {
        assertEquals(Level.EXCELLENT, Quality.overall(Signal("LTE", rsrp = -82, sinr = 22.0))!!.level)
    }

    @Test fun cleanSignalCannotLiftVeryWeakStrengthMoreThanOneStep() {
        assertEquals(Level.FAIR, Quality.overall(Signal("LTE", rsrp = -115, sinr = 25.0))!!.level)
    }

    @Test fun noisySignalIsPoorEvenWhenStrong() {
        assertEquals(Level.FAIR, Quality.overall(Signal("LTE", rsrp = -80, sinr = -3.0))!!.level)
        assertEquals(Level.POOR, Quality.overall(Signal("LTE", rsrp = -108, sinr = -3.0))!!.level)
    }

    @Test fun takesBetterOfLteAndNr() {
        val r = Quality.overall(Signal("LTE", rsrp = -108, sinr = 2.0), NrSignal(rsrp = -88, sinr = 16.0))!!
        assertEquals(Level.EXCELLENT, r.level)
    }

    @Test fun missingSinrFallsBackToStrength() {
        assertEquals(Level.GOOD, Quality.overall(Signal("LTE", rsrp = -90))!!.level)
        assertNull(Quality.overall(Signal("LTE")))
    }
}
