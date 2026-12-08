package rbs.router

import rbs.at.AtCommands
import rbs.at.AtParser
import rbs.at.AtReply
import rbs.at.BandMask
import rbs.model.NetMode
import rbs.model.Operator
import rbs.model.Snapshot
import rbs.model.SupportedCfg
import rbs.model.SysCfg

data class RouterStatus(
    val snapshot: Snapshot? = null,
    val operator: Operator? = null,
    val cfg: SysCfg? = null,
    val supported: SupportedCfg? = null,
    val lteCat: Int? = null,
    val model: String? = null,
    val firmware: String? = null,
    val neighbours: List<rbs.model.SeenCell> = emptyList(),
    val cellLock: rbs.model.CellTarget? = null,
)

data class ActionResult(val success: Boolean, val message: String)

object StatusReader {
    fun merge(prev: RouterStatus, r: Map<String, AtReply>): RouterStatus {
        fun line(cmd: String) = r[cmd]?.takeIf { it.ok }?.first
        var n = prev
        if (r.containsKey(AtCommands.POLL.first())) {
            n = n.copy(
                snapshot = Snapshot(
                    signal = line("AT^HCSQ?")?.let(AtParser::hcsq),
                    freq = line("AT^HFREQINFO?")?.let(AtParser::hfreqinfo),
                    cell = line("AT^CECELLID?")?.let(AtParser::cecellid),
                    sys = line("AT^SYSINFOEX")?.let(AtParser::sysinfoex),
                    ca = line("AT^LCACELL?")?.let(AtParser::lcacell).orEmpty(),
                    radio = line("AT^CERSSI?")?.let(AtParser::cerssi),
                ),
            )
        }
        line("AT+COPS?")?.let(AtParser::cops)?.let { n = n.copy(operator = it) }
        line(AtCommands.READ_CFG)?.let(AtParser::syscfgex)?.let { n = n.copy(cfg = it) }
        line("AT^SYSCFGEX=?")?.let(AtParser::syscfgexRange)?.let { n = n.copy(supported = it) }
        line("AT^LTECAT?")?.trim()?.toIntOrNull()?.let { n = n.copy(lteCat = it) }
        line("AT+CGMM")?.trim()?.takeIf { it.isNotEmpty() }?.let { n = n.copy(model = it) }
        line("AT+CGMR")?.trim()?.takeIf { it.isNotEmpty() }?.let { n = n.copy(firmware = it) }
        return n
    }
}

object RouterOps {
    suspend fun readAll(client: AtClient, prev: RouterStatus = RouterStatus()): RouterStatus =
        StatusReader.merge(prev, client.query(AtCommands.ONCE + AtCommands.POLL + AtCommands.SLOW))

    suspend fun write(client: AtClient, command: String, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        val r = client.query(listOf(command, AtCommands.READ_CFG), perCommandSec = 20, totalSec = 50)
        val status = StatusReader.merge(prev, r)
        val w = r[command]
        val result = when {
            w?.ok == true -> ActionResult(true, "Router accepted the change")
            w?.status != null -> ActionResult(false, "Router replied ${w.status}")
            else -> ActionResult(false, "No reply from router")
        }
        return result to status
    }

    fun sameLock(current: ULong?, mask: ULong, supported: ULong): Boolean {
        if (current == null) return false
        if (BandMask.isAll(current, supported) && BandMask.isAll(mask, supported)) return true
        val s = if (supported == 0uL) BandMask.ALL else supported
        return BandMask.effective(current, s) == BandMask.effective(mask, s)
    }

    fun presetLabel(mask: ULong, supported: ULong): String =
        if (BandMask.isAll(mask, supported)) "All" else BandMask.effective(mask, if (supported == 0uL) BandMask.ALL else supported).joinToString("+") { "B$it" }

    fun previewBandSwitch(mode: ConnectionMode, mask: ULong): String = when (mode) {
        ConnectionMode.HUAWEI_ADB, ConnectionMode.TELNET_AT -> AtCommands.setLteBands(mask)
        ConnectionMode.HUAWEI_HTTP -> "POST /api/net/net-mode (NetworkMode=03, LTEBand=${BandMask.hex(mask)})"
        ConnectionMode.ZLT_HTTP -> "POST /goform/goform_set_cmd_process (LTE bands ${ZltHttpCodec.formatBandList(mask, ZltHttpCodec.DEFAULT_BANDS)})"
        ConnectionMode.ZTE_HTTP -> "POST /goform/goform_set_cmd_process (BAND_SELECT lte_band_mask=${ZteHttpCodec.lteBandMaskParam(mask, ZteHttpCodec.DEFAULT_BANDS)})"
        ConnectionMode.HUAWEI_CPE_HTTP -> "POST /cgi-bin/sysconf.cgi (LTE bands ${BandMask.bands(mask).joinToString("+") { "B$it" }}, Beta)"
        ConnectionMode.AUTO -> "Apply LTE band lock 0x${BandMask.hex(mask)}"
    }

    fun previewModeSwitch(mode: ConnectionMode, netMode: NetMode): String = when (mode) {
        ConnectionMode.HUAWEI_ADB, ConnectionMode.TELNET_AT -> AtCommands.setMode(netMode)
        ConnectionMode.HUAWEI_HTTP -> "POST /api/net/net-mode (NetworkMode=${netMode.code})"
        ConnectionMode.ZLT_HTTP -> "POST /goform/goform_set_cmd_process (BearerPreference=${ZltHttpCodec.toBearerPreference(netMode)})"
        ConnectionMode.ZTE_HTTP -> "POST /goform/goform_set_cmd_process (SET_BEARER_PREFERENCE ${ZteHttpCodec.bearer(netMode)})"
        ConnectionMode.HUAWEI_CPE_HTTP -> "Not supported on Huawei eCPE Web"
        ConnectionMode.AUTO -> "Set network mode: ${netMode.label}"
    }

    fun previewScan(mode: ConnectionMode): String = when (mode) {
        ConnectionMode.HUAWEI_ADB, ConnectionMode.TELNET_AT, ConnectionMode.AUTO -> AtCommands.SCAN
        ConnectionMode.HUAWEI_HTTP, ConnectionMode.ZLT_HTTP, ConnectionMode.HUAWEI_CPE_HTTP, ConnectionMode.ZTE_HTTP -> "Not supported over Web HTTP"
    }
}
