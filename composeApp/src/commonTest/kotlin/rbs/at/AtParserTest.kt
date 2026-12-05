package rbs.at

import rbs.model.NetMode
import rbs.router.AtScript
import rbs.router.ShellProfile
import rbs.router.TimeoutStyle
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AtParserTest {
    private val batch = listOf(
        "@@CMD AT^HCSQ?\r\r\n\r\r\r\n^HCSQ:\"LTE\",38,30,151,26\r\r\r\n\r\r\r\nOK\r\r\r\n",
        "@@CMD AT^HFREQINFO?\r\r\n^HFREQINFO:0,6,1,75,21175,15000,18075,19275,15000\r\r\nOK\r\r\n",
        "@@CMD AT^CECELLID?\r\r\n^RSSI: 15\r\r\n^CECELLID: 41301,552981,222,43780\r\r\nOK\r\r\n",
        "@@CMD AT^SYSINFOEX\r\r\n^SYSINFOEX:2,3,1,1,0,6,\"LTE\",101,\"LTE\"\r\r\nOK\r\r\n",
        "@@CMD AT^LCACELL?\r\r\n^LCACELLURC: \"0 0 0 0\",\"1 0 0 0\"\r\r\n",
        "^LCACELL: \"0 0 0 0\",\"1 0 0 0\",\"2 0 0 0\",\"3 0 0 0\",\"4 0 0 0\",\"5 0 0 0\",\"6 0 0 0\",\"7 0 0 0\"\r\r\nOK\r\r\n",
        "@@CMD AT+COPS?\r\r\n+COPS: 0,2,\"41301\",7\r\r\nOK\r\r\n",
        "@@CMD AT^SYSCFGEX?\r\r\n^SYSCFGEX: \"03\",0,1,2,1\r\r\nOK\r\r\n",
        "@@CMD AT^LCELLINFO?\r\r\nERROR\r\r\n",
        "@@END\r\r\n",
    ).joinToString("")

    private val range = "(\"00\",\"01\",\"02\",\"03\",\"99\"),((1002000008400380,\"GSM900/GSM1800/WCDMA BCVI/WCDMA BCVIII/WCDMA BCI/WCDMA BCXIX\"),(4a80000,\"GSM850/GSM1900/WCDMA BCV/WCDMA BCII\"),(3fffffff,\"All bands\")),(0-2),(0-4),((1a08a0c00df,\"LTE BC1/LTE BC2/LTE BC3/LTE BC4/LTE BC5/LTE BC7/LTE BC8/LTE BC19/LTE BC20/LTE BC26/LTE BC28/LTE BC32/LTE BC38/LTE BC40/LTE BC41\"),(7fffffffffffffff,\"All bands\"))"

    private fun near(a: Double?, b: Double) = assertTrue(a != null && abs(a - b) < 1e-6, "$a != $b")

    @Test
    fun splitsBatch() {
        val r = AtParser.splitBatch(batch)
        assertEquals(8, r.size)
        assertEquals(listOf("\"LTE\",38,30,151,26"), r["AT^HCSQ?"]!!.lines)
        assertTrue(r["AT^HCSQ?"]!!.ok)
        assertEquals(listOf("41301,552981,222,43780"), r["AT^CECELLID?"]!!.lines)
        assertEquals(1, r["AT^LCACELL?"]!!.lines.size)
        assertEquals("ERROR", r["AT^LCELLINFO?"]!!.status)
    }

    @Test
    fun parsesSignal() {
        val s = AtParser.hcsq("\"LTE\",38,30,151,26")!!
        assertEquals(-82, s.rssi)
        assertEquals(-110, s.rsrp)
        near(s.sinr, 10.2)
        near(s.rsrq, -6.5)
        assertNull(AtParser.hcsq("\"LTE\",255,255,255,255")!!.rsrp)
        assertEquals("NOSERVICE", AtParser.hcsq("\"NOSERVICE\"")!!.rat)
    }

    @Test
    fun parsesFreqCellSys() {
        val f = AtParser.hfreqinfo("0,6,1,75,21175,15000,18075,19275,15000")!!
        assertEquals(1, f.band)
        assertEquals(75, f.dlEarfcn)
        near(f.dlMhz, 2117.5)
        near(f.dlBwMhz, 15.0)
        near(f.ulMhz, 1927.5)
        val c = AtParser.cecellid("41301,552981,222,43780")!!
        assertEquals(2160L, c.enb)
        assertEquals(21L, c.sector)
        assertEquals(222, c.pci)
        assertEquals(43780, c.tac)
        val s = AtParser.sysinfoex("2,3,1,1,0,6,\"LTE\",101,\"LTE\"")!!
        assertTrue(s.hasService)
        assertEquals("LTE", s.subModeName)
        assertEquals("41301", AtParser.cops("0,2,\"41301\",7")!!.plmn)
        val ca = AtParser.lcacell("\"0 0 0 0\",\"1 0 0 0\",\"2 1 1 1\"")
        assertEquals(3, ca.size)
        assertEquals(1, ca[2].active)
    }

    @Test
    fun parsesConfig() {
        val cfg = AtParser.syscfgex("\"03\",0,1,2,1")!!
        assertEquals(NetMode.LTE, cfg.mode)
        assertEquals(1uL, cfg.lteMask)
        val sup = AtParser.syscfgexRange(range)!!
        assertEquals(listOf("00", "01", "02", "03", "99"), sup.modes)
        assertEquals(listOf(1, 2, 3, 4, 5, 7, 8, 19, 20, 26, 28, 32, 38, 40, 41), BandMask.bands(sup.lteMask))
        assertEquals("B1", BandMask.describe(cfg.lteMask, sup.lteMask))
        assertEquals("All bands", BandMask.describe(BandMask.ALL, sup.lteMask))
        assertEquals("All bands", BandMask.describe(sup.lteMask, sup.lteMask))
    }

    @Test
    fun buildsCommands() {
        assertEquals("AT^SYSCFGEX=\"99\",40000000,2,4,5,,", AtCommands.setLteBands(BandMask.mask(listOf(1, 3))))
        assertEquals("AT^SYSCFGEX=\"99\",40000000,2,4,7FFFFFFFFFFFFFFF,,", AtCommands.setLteBands(BandMask.ALL))
        assertEquals("AT^SYSCFGEX=\"03\",40000000,2,4,40000000,,", AtCommands.setMode(NetMode.LTE))
        assertEquals(0x80000000uL, BandMask.mask(listOf(32)))
        assertEquals(0x10000000000uL, BandMask.mask(listOf(41)))
    }

    @Test
    fun parsesBareModel() {
        val raw = "@@CMD AT+CGMM\r\r\n^RSSI: 15\r\r\nB525s-65a\r\r\nOK\r\r\n@@CMD AT+CGMR\r\r\n11.191.61.00.74\r\r\nOK\r\r\n@@END\r\r\n"
        val r = AtParser.splitBatch(raw)
        assertEquals(listOf("B525s-65a"), r["AT+CGMM"]!!.lines)
        val st = rbs.router.StatusReader.merge(rbs.router.RouterStatus(), r)
        assertEquals("B525s-65a", st.model)
        assertEquals("11.191.61.00.74", st.firmware)
    }

    @Test
    fun parsesRadioDetail() {
        val q = AtParser.cerssi("1,10,0,0,255,-110,-8,8,2,11,11,2,-111,-113,99,99,9,8,99,99")!!
        assertEquals(2, q.rank)
        assertEquals(11, q.cqi0)
        assertEquals(2, q.antennas)
        assertEquals(listOf(-111, -113), q.rsrpRx)
        assertEquals(listOf(9, 8), q.sinrRx)
        val u = AtParser.cerssi("0,0,255,-111,-7,10,2,10,11,2,-114,-111,99,99,9,12,99,99,")!!
        assertEquals(10, u.cqi0)
        assertEquals(listOf(-114, -111), u.rsrpRx)
        assertEquals(listOf(9, 12), u.sinrRx)
    }

    @Test
    fun presets() {
        val sup = BandMask.parse("1a08a0c00df")!!
        assertEquals("All", rbs.router.RouterOps.presetLabel(BandMask.ALL, sup))
        assertEquals("B1+B3", rbs.router.RouterOps.presetLabel(5uL, sup))
        assertTrue(rbs.router.RouterOps.sameLock(sup, BandMask.ALL, sup))
        assertTrue(rbs.router.RouterOps.sameLock(1uL, 1uL, sup))
        val enc = rbs.router.Settings.encodePresets(rbs.router.Settings.DEFAULT_PRESETS)
        assertEquals(rbs.router.Settings.DEFAULT_PRESETS, rbs.router.Settings.decodePresets(enc))
    }

    @Test
    fun parsesScan() {
        val c = AtParser.netscan("1300,,,AB04,413,01,0,-95,87015,4,,222")
        assertEquals(1300, c.earfcn)
        assertEquals(3, c.band)
        assertEquals(-95, c.rsrp)
        assertEquals(222, c.pci)
        assertEquals("41301", c.plmn)
        assertNotNull(c.raw)
    }

    @Test
    fun quotesScript() {
        val s = AtScript.build(listOf("AT^HCSQ?", "AT^SYSCFGEX=\"99\",40000000,2,4,5,,"), 3, 20)
        assertTrue(s.contains(" rbs 3 'AT^HCSQ?' 'AT^SYSCFGEX=\"99\",40000000,2,4,5,,'"))
        assertTrue(s.startsWith("busybox-armv7l timeout 30 busybox-armv7l flock /dev/rbs.lock"))
        assertEquals("'a'\\''b'", AtScript.quote("a'b"))
    }

    @Test
    fun buildsBusyboxxFlagTScriptAndDrainVariants() {
        val flagT = AtScript.build(
            listOf("AT^HCSQ?"),
            perCommandSec = 3,
            totalSec = 20,
            profile = ShellProfile("busyboxx", TimeoutStyle.FLAG_T, "0.2"),
        )
        assertTrue(flagT.startsWith("busyboxx timeout -t 30 busyboxx flock /dev/rbs.lock busyboxx timeout -t 20 busyboxx sh -c"))
        assertTrue(flagT.contains("while read -t 0.2 -r l <&3"))

        val intDrain = AtScript.build(
            listOf("AT^HCSQ?"),
            perCommandSec = 3,
            totalSec = 20,
            profile = ShellProfile("/system/bin/busyboxx", TimeoutStyle.FLAG_T, "1"),
        )
        assertTrue(intDrain.startsWith("/system/bin/busyboxx timeout -t 30 /system/bin/busyboxx flock /dev/rbs.lock"))
        assertTrue(intDrain.contains("while read -t 1 -r l <&3"))

        val noDrain = AtScript.build(
            listOf("AT^HCSQ?"),
            perCommandSec = 3,
            totalSec = 20,
            profile = ShellProfile("busybox", TimeoutStyle.STANDARD, null),
        )
        assertFalse(noDrain.contains("read -t 0.2"))
        assertTrue(noDrain.contains("while read -t \$P -r l <&3"))
    }

    @Test
    fun parsesProbeResponsesAndRejectsInvalidOutputs() {
        assertEquals(
            ShellProfile("busybox-armv7l", TimeoutStyle.STANDARD, "0.2"),
            AtScript.parseProbe("@@PROBE_OK busybox-armv7l std 0.2\r\n"),
        )
        assertEquals(
            ShellProfile("busyboxx", TimeoutStyle.FLAG_T, "0.2"),
            AtScript.parseProbe("@@PROBE_OK busyboxx t 0.2\n"),
        )
        assertEquals(
            ShellProfile("/system/bin/busyboxx", TimeoutStyle.FLAG_T, "1"),
            AtScript.parseProbe("@@PROBE_OK /system/bin/busyboxx t 1\n"),
        )
        assertEquals(
            ShellProfile("busybox", TimeoutStyle.STANDARD, null),
            AtScript.parseProbe("@@PROBE_OK busybox std none\n"),
        )

        val noPort = assertFailsWith<IllegalStateException> {
            AtScript.parseProbe("@@PROBE_ERR no_port\n")
        }
        assertTrue(noPort.message!!.contains(AtScript.PORT))

        val noBusybox = assertFailsWith<IllegalStateException> {
            AtScript.parseProbe("@@PROBE_ERR no_busybox\n")
        }
        assertTrue(noBusybox.message!!.contains("busybox"))

        assertFailsWith<IllegalStateException> {
            AtScript.parseProbe("@@PROBE_OK busyboxx;id t 0.2\n")
        }
        assertFailsWith<IllegalStateException> {
            AtScript.parseProbe("/system/bin/sh: unexpected error\n")
        }
    }

    @Test
    fun buildsExpandedPortAndNoFlockShellScripts() {
        val ttyProfile = AtScript.parseProbe("@@PROBE_OK toybox std 0.2 /dev/ttyUSB2 0\n")
        assertEquals("/dev/ttyUSB2", ttyProfile.atPort)
        assertFalse(ttyProfile.hasFlock)
        val toyboxScript = AtScript.build(listOf("AT^HCSQ?"), 3, 20, ttyProfile)
        assertTrue(toyboxScript.startsWith("toybox timeout 30 toybox timeout 20 sh -c "))
        assertTrue(toyboxScript.contains("exec 3<>/dev/ttyUSB2"))
        assertFalse(toyboxScript.contains("flock"))

        val shProfile = AtScript.parseProbe("@@PROBE_OK sh none 1 /dev/appvcom 0\n")
        val shScript = AtScript.build(listOf("AT^HCSQ?"), 3, 20, shProfile)
        assertTrue(shScript.startsWith("sh -c "))
        assertTrue(shScript.contains("exec 3<>/dev/appvcom"))
        assertFalse(shScript.contains("timeout"))
    }
}
