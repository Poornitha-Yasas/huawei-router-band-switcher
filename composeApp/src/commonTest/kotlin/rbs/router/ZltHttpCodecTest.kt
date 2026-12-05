package rbs.router

import rbs.at.BandMask
import rbs.model.NetMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ZltHttpCodecTest {
    @Test
    fun parsesZltJsonTelemetryAndBandLockFormats() {
        val raw = """
            {
              "lte_rsrp": "-94",
              "lte_rsrq": "-8.5",
              "lte_rssi": "-65",
              "lte_snr": "13.2",
              "lte_pci": "114",
              "lte_earfcn": "39150",
              "lte_band": "B40",
              "cell_id": "204801",
              "lac_code": "43780",
              "network_type": "LTE",
              "network_provider": "41302",
              "bearer_preference": "Only_LTE",
              "lte_band_lock": "1,3,40",
              "lte_support_band": "1,3,5,8,40",
              "model_name": "ZLT S12",
              "wa_inner_version": "ZLT_S12_V2.0"
            }
        """.trimIndent()
        val map = ZltHttpCodec.parseJsonMap(raw)
        val st = ZltHttpCodec.mergeStatus(RouterStatus(), map)

        assertEquals("ZLT S12", st.model)
        assertEquals("ZLT_S12_V2.0", st.firmware)
        assertEquals(-94, st.snapshot?.signal?.rsrp)
        assertEquals(13.2, st.snapshot?.signal?.sinr)
        assertEquals(40, st.snapshot?.freq?.band)
        assertEquals(39150, st.snapshot?.freq?.dlEarfcn)
        assertEquals(114, st.snapshot?.cell?.pci)
        assertEquals(NetMode.LTE, st.cfg?.mode)
        assertEquals(BandMask.mask(listOf(1, 3, 40)), st.cfg?.lteMask)
        assertEquals(BandMask.mask(listOf(1, 3, 5, 8, 40)), st.supported?.lteMask)
    }

    @Test
    fun parsesBandSpecsAndResultPayloads() {
        assertEquals(BandMask.ALL, ZltHttpCodec.parseBandSpec("all"))
        assertEquals(BandMask.mask(listOf(3, 40)), ZltHttpCodec.parseBandSpec("B3+B40"))
        assertEquals(BandMask.mask(listOf(1, 3)), ZltHttpCodec.parseBandSpec("0x5"))
        assertEquals("1,3,40", ZltHttpCodec.formatBandList(BandMask.mask(listOf(1, 3, 40)), ZltHttpCodec.DEFAULT_BANDS))

        assertTrue(ZltHttpCodec.isSuccessResult("""{"result":"success"}"""))
        assertTrue(ZltHttpCodec.isSuccessResult("""{"result":"0"}"""))
        assertTrue(ZltHttpCodec.isSuccessResult("""{"result":"4"}"""))
        assertFalse(ZltHttpCodec.isSuccessResult("""{"result":"failure"}"""))
    }

    @Test
    fun parsesTozedS10SignalAndTzLockBandRoundTrip() {
        val statusMap = ZltHttpCodec.parseJsonMap(
            """
            {
              "rsrp": "-97",
              "rsrq": "-9",
              "sinr": "11",
              "rssi": "-68",
              "lte_band": "3",
              "phy_cell_id": "222",
              "cell_id": "552981",
              "nv_arfcn": "1300",
              "network_type": "LTE",
              "plmn": "41302",
              "net_select": "Only_LTE",
              "tz_real_version": "S10_p21k_V1.0",
              "hardware_version": "ZLT S10"
            }
            """.trimIndent(),
        )
        val tzLockMap = ZltHttpCodec.parseJsonMap(
            """
            {
              "band_state": "yes",
              "band1": "0",
              "band3": "1",
              "band5": "0",
              "band8": "2",
              "band40": "1",
              "band41": "3"
            }
            """.trimIndent(),
        )
        val st = ZltHttpCodec.mergeStatus(RouterStatus(), statusMap, tzLockMap)
        assertEquals("ZLT S10", st.model)
        assertEquals("S10_p21k_V1.0", st.firmware)
        assertEquals(-97, st.snapshot?.signal?.rsrp)
        assertEquals(3, st.snapshot?.freq?.band)
        assertEquals(222, st.snapshot?.cell?.pci)
        assertEquals(BandMask.mask(listOf(1, 3, 5, 40)), st.supported?.lteMask)
        assertEquals(BandMask.mask(listOf(3, 40)), st.cfg?.lteMask)

        val (csv, zeact) = ZltHttpCodec.formatTzBandList(
            BandMask.mask(listOf(3, 40)),
            BandMask.mask(listOf(1, 3, 5, 40)),
        )
        assertEquals("4,0,0,0,128,0,0,0", csv)
        assertEquals(2, zeact)
    }
}
