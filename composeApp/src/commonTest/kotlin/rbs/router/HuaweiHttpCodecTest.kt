package rbs.router

import rbs.at.BandMask
import rbs.at.NrBandMask
import rbs.model.NetMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HuaweiHttpCodecTest {
    @Test
    fun parsesSesTokAndLoginStateAndErrors() {
        val sesTok = HuaweiHttpCodec.parseSesTok(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <response>
                <SesInfo>SessionID=abc123</SesInfo>
                <TokInfo>tok999</TokInfo>
            </response>
            """.trimIndent(),
        )
        assertNotNull(sesTok)
        assertEquals("SessionID=abc123", sesTok.sessionCookie)
        assertEquals("tok999", sesTok.token)

        val state = HuaweiHttpCodec.parseLoginState("<response><State>-1</State><password_type>4</password_type></response>")
        assertFalse(state.loggedIn)
        assertEquals(4, state.passwordType)

        val err = HuaweiHttpCodec.parseError("<error><code>108006</code><message/></error>")
        assertNotNull(err)
        assertEquals(108006, err.code)
    }

    @Test
    fun buildsType4LoginAndMergesSignalAndNetMode() {
        val loginXml = HuaweiHttpCodec.buildLoginXml(
            username = "admin",
            password = "secret",
            token = "tok1",
            passwordType = 4,
            sha256Hex = { "h($it)" },
            base64 = { "b64($it)" },
        )
        assertTrue(loginXml.contains("<Username>admin</Username>"))
        assertTrue(loginXml.contains("<Password>b64(h(adminb64(h(secret))tok1))</Password>"))
        assertTrue(loginXml.contains("<password_type>4</password_type>"))

        var st = RouterStatus()
        st = HuaweiHttpCodec.mergeSignal(
            st,
            """
            <response>
                <pci>222</pci>
                <cell_id>552981</cell_id>
                <rsrq>-7.5dB</rsrq>
                <rsrp>-98dBm</rsrp>
                <rssi>-69dBm</rssi>
                <sinr>14dB</sinr>
                <band>3</band>
                <earfcn>DL:1300 UL:19300</earfcn>
                <dlbandwidth>20MHz</dlbandwidth>
                <plmn>41301</plmn>
            </response>
            """.trimIndent(),
        )
        assertEquals(-98, st.snapshot?.signal?.rsrp)
        assertEquals(14.0, st.snapshot?.signal?.sinr)
        assertEquals(3, st.snapshot?.freq?.band)
        assertEquals(1300, st.snapshot?.freq?.dlEarfcn)
        assertEquals(222, st.snapshot?.cell?.pci)

        st = HuaweiHttpCodec.mergeNetMode(
            st,
            "<response><NetworkMode>03</NetworkMode><NetworkBand>3FFFFFFF</NetworkBand><LTEBand>5</LTEBand></response>",
        )
        assertEquals(NetMode.LTE, st.cfg?.mode)
        assertEquals(5uL, st.cfg?.lteMask)

        st = HuaweiHttpCodec.mergeNetModeList(
            st,
            "<response><AccessList><Access>00</Access><Access>03</Access></AccessList><LTEBandList><LTEBand><Value>1a08a0c00df</Value></LTEBand><LTEBand><Value>7FFFFFFFFFFFFFFF</Value></LTEBand></LTEBandList></response>",
        )
        assertEquals(listOf("00", "03"), st.supported?.modes)
        assertEquals(BandMask.parse("1a08a0c00df"), st.supported?.lteMask)
    }

    @Test
    fun parsesE6888ScramChallengeAnd5gNrTelemetry() {
        val state = HuaweiHttpCodec.parseLoginState(
            "<response><State>-1</State><password_type>4</password_type><extern_password_type>1</extern_password_type></response>",
        )
        assertEquals(1, state.externPasswordType)

        val challenge = HuaweiHttpCodec.parseChallengeResponse(
            """
            <response>
                <salt>0011223344556677</salt>
                <servernonce>srvnonce123</servernonce>
                <iterations>100</iterations>
                <modeselected>1</modeselected>
                <newType>0</newType>
            </response>
            """.trimIndent(),
        )
        assertNotNull(challenge)
        assertEquals(100, challenge.iterations)

        val proof = HuaweiHttpCodec.computeScramClientProof(
            password = "secret",
            firstNonce = "clinonce123",
            challenge = challenge,
            pbkdf2HmacSha256 = { _, salt, _ -> ByteArray(32) { i -> (salt[i % salt.size].toInt() + i).toByte() } },
            hmacSha256 = { key, data -> ByteArray(32) { i -> (key[i % key.size].toInt() xor data[i % data.size].toInt()).toByte() } },
            sha256 = { data -> ByteArray(32) { i -> (data[i % data.size].toInt() + 1).toByte() } },
        )
        assertEquals(64, proof.length)
        assertTrue(HuaweiHttpCodec.buildAuthLoginXml(proof, challenge.serverNonce).contains("<finalnonce>srvnonce123</finalnonce>"))

        // 5G SA signal (NR only, no LTE rsrp)
        val sa = HuaweiHttpCodec.mergeSignal(
            RouterStatus(),
            """
            <response>
                <nrrsrp>-89dBm</nrrsrp>
                <nrsinr>18.5dB</nrsinr>
                <nrrsrq>-9.0dB</nrrsrq>
                <nrband>n78</nrband>
                <nrarfcn>632544</nrarfcn>
                <nrdlbandwidth>100MHz</nrdlbandwidth>
                <nrpci>401</nrpci>
            </response>
            """.trimIndent(),
        )
        assertEquals("5G NR", sa.snapshot?.signal?.rat)
        assertEquals(-89, sa.snapshot?.signal?.rsrp)
        assertEquals(18.5, sa.snapshot?.signal?.sinr)
        assertEquals(78, sa.snapshot?.nr?.band)
        assertEquals(632544, sa.snapshot?.nr?.arfcn)
        assertEquals(100.0, sa.snapshot?.nr?.dlBwMhz)
        assertEquals(401, sa.snapshot?.nr?.pci)

        // 5G NR band mask round-trip (>64-bit bands like n78)
        val nrHex = NrBandMask.hex(setOf(41, 78))
        assertEquals(setOf(41, 78), NrBandMask.parse(nrHex))
        assertEquals("n41 + n78", NrBandMask.describe(setOf(41, 78), NrBandMask.COMMON_NR_BANDS))

        val listStatus = HuaweiHttpCodec.mergeNetModeList(
            sa,
            "<response><AccessList><Access>00</Access><Access>03</Access><Access>08</Access></AccessList></response>",
        )
        assertTrue("08" in listStatus.supported!!.modes)
        assertTrue(78 in listStatus.supported!!.nrBands)

        val b535Info = HuaweiHttpCodec.mergeInfo(
            RouterStatus(),
            "<response><DeviceName>B535-836</DeviceName><SoftwareVersion>2.1.0.3&#40;H326SP4C233&#41;</SoftwareVersion></response>",
        )
        assertEquals("B535-836", b535Info.model)
        assertEquals("2.1.0.3(H326SP4C233)", b535Info.firmware)
    }
}
