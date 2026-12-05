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
        assertFalse(ZltHttpCodec.isSuccessResult("""{"result":"failure"}"""))
    }
}
