package rbs.router

import rbs.at.BandMask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ZteHttpCodecTest {
    @Test fun detectsZteButNotTozed() {
        assertTrue(ZteHttpCodec.isZte(mapOf("wa_inner_version" to "BD_MF920V1.0", "cr_version" to "x")))
        assertFalse(ZteHttpCodec.isZte(mapOf("wa_inner_version" to "x", "tz_change_theme" to "1")))
        assertFalse(ZteHttpCodec.isZte(emptyMap()))
    }

    @Test fun bandMaskAndStatus() {
        assertEquals("0x5", ZteHttpCodec.lteBandMaskParam(BandMask.mask(listOf(1, 3)), ZteHttpCodec.DEFAULT_BANDS))
        val raw = """{"lte_rsrp":"-95","lte_snr":"12.5","lte_rsrq":"-11","lte_pci":"201","wan_active_band":"LTE BAND 3","network_type":"LTE","network_provider":"Dialog"}"""
        val st = ZteHttpCodec.mergeStatus(RouterStatus(), ZltHttpCodec.parseJsonMap(raw), null)
        assertEquals(-95, st.snapshot?.signal?.rsrp)
        assertEquals(12.5, st.snapshot?.signal?.sinr)
        assertEquals(3, st.snapshot?.freq?.band)
        assertEquals(201, st.snapshot?.cell?.pci)
    }

    @Test fun loginAndAdHashing() {
        val fakeMd5 = { s: String -> "m($s)" }
        assertEquals("m(m(ab)rd)", ZteHttpCodec.ad("a", "b", "rd", fakeMd5))
        val fakeSha = { s: String -> "s($s)" }
        assertEquals("S(S(PW)LD)", ZteHttpCodec.passwordSha256Ld("pw", "LD", fakeSha))
        assertEquals("YWRtaW4=", ZteHttpCodec.base64("admin"))
    }
}
