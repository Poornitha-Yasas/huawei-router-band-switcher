package rbs.router

import rbs.at.BandMask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HuaweiCpeCodecTest {
    private val status = """{"modem_info":{"connection_status":"connected","op_name":"Vodafone","plmn":"23003","band":1,"bw_mhz":15,
        "earfcn":473,"rat":7,"pci":315,"cell_id":"12345","rssi":-54,"sinr":20,"rsrp":-77,"rsrq":-4,"imei":"x"},
        "traffic":{"data_tx":1,"data_rx":2}}"""

    @Test fun parsesNestedModemInfo() {
        val info = HuaweiCpeCodec.parseModemInfo(status)
        assertEquals("-77", info["rsrp"])
        assertEquals("1", info["band"])
        assertNull(info["data_tx"])
        val st = HuaweiCpeCodec.mergeStatus(RouterStatus(), info, null)
        assertEquals(-77, st.snapshot?.signal?.rsrp)
        assertEquals(20.0, st.snapshot?.signal?.sinr)
        assertEquals(1, st.snapshot?.freq?.band)
        assertEquals(315, st.snapshot?.cell?.pci)
        assertEquals(HuaweiCpeCodec.DEFAULT_BANDS, st.supported?.lteMask)
        assertEquals(BandMask.ALL, st.cfg?.lteMask)
    }

    @Test fun parsesLoginPieces() {
        assertEquals("KEY" to "abcd1234", HuaweiCpeCodec.parsePubKey("""{"pubkey":"KEY","otp":"abcd1234"}"""))
        assertNull(HuaweiCpeCodec.parsePubKey("<html>"))
        assertEquals("a".repeat(64), HuaweiCpeCodec.parseToken("a".repeat(64) + "\n"))
        assertNull(HuaweiCpeCodec.parseToken("<script>var x</script>"))
        assertTrue(HuaweiCpeCodec.isLoggedIn("""{"session":"pass"}"""))
        assertFalse(HuaweiCpeCodec.isLoggedIn("garbage"))
        assertTrue(HuaweiCpeCodec.isSuccess("""{"result":"ok"}"""))
        assertFalse(HuaweiCpeCodec.isSuccess("""{"result":"fail"}"""))
    }
}
