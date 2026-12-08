package rbs.at

import rbs.model.CellSource
import rbs.model.Rat
import rbs.model.SeenCell
import rbs.model.CaEntry
import rbs.model.Cell
import rbs.model.Freq
import rbs.model.LteBands
import rbs.model.Operator
import rbs.model.RadioDetail
import rbs.model.ScanCell
import rbs.model.Signal
import rbs.model.SupportedCfg
import rbs.model.SysCfg
import rbs.model.SysInfo

data class AtReply(val command: String, val lines: List<String>, val status: String?) {
    val ok: Boolean get() = status == "OK"
    val first: String? get() = lines.firstOrNull()
}

object AtParser {
    const val CMD_MARK = "@@CMD "
    const val END_MARK = "@@END"
    private val BARE = setOf("AT+CGMM", "AT+CGMR", "AT+CGMI")

    private fun isStatus(line: String): Boolean =
        line == "OK" || line == "ERROR" || line.startsWith("+CME ERROR") || line.startsWith("+CMS ERROR") ||
            line.startsWith("COMMAND NOT SUPPORT")

    fun responsePrefix(cmd: String): String {
        val body = cmd.trim().drop(2)
        val end = body.indexOfFirst { it == '?' || it == '=' }
        return if (end < 0) body else body.substring(0, end)
    }

    fun splitBatch(raw: String): Map<String, AtReply> {
        val result = LinkedHashMap<String, AtReply>()
        var cmd: String? = null
        val buf = mutableListOf<String>()
        var status: String? = null
        fun flush() {
            val c = cmd ?: return
            result[c] = AtReply(c, buf.toList(), status)
            buf.clear()
            status = null
        }
        for (rawLine in raw.split('\n')) {
            val line = rawLine.replace("\r", "").trim()
            if (line.isEmpty()) continue
            if (line.startsWith(CMD_MARK)) {
                flush()
                cmd = line.removePrefix(CMD_MARK).trim()
                continue
            }
            if (line == END_MARK) {
                flush()
                cmd = null
                continue
            }
            val current = cmd ?: continue
            if (isStatus(line)) {
                if (status == null) status = line
                continue
            }
            val prefix = responsePrefix(current) + ":"
            if (line.startsWith(prefix)) {
                buf += line.removePrefix(prefix).trim()
            } else if (current.uppercase() in BARE && !line.startsWith("^") && !line.startsWith("+") && !line.equals(current, ignoreCase = true)) {
                buf += line
            }
        }
        flush()
        return result
    }

    fun csv(s: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var depth = 0
        var quoted = false
        for (ch in s) {
            when {
                ch == '"' -> quoted = !quoted
                !quoted && ch == '(' -> { depth++; sb.append(ch) }
                !quoted && ch == ')' -> { depth--; sb.append(ch) }
                !quoted && depth == 0 && ch == ',' -> { out += sb.toString().trim(); sb.clear() }
                else -> sb.append(ch)
            }
        }
        out += sb.toString().trim()
        return out
    }

    private fun List<String>.int(i: Int): Int? = getOrNull(i)?.trim()?.toIntOrNull()

    private fun valid(v: Int?): Int? = v?.takeIf { it != 255 && it >= 0 }

    fun hcsq(v: String): Signal? {
        val f = csv(v)
        val rat = f.getOrNull(0)?.uppercase() ?: return null
        return when (rat) {
            "LTE" -> Signal(
                rat = rat,
                rssi = valid(f.int(1))?.let { -120 + it },
                rsrp = valid(f.int(2))?.let { -140 + it },
                sinr = valid(f.int(3))?.let { -20.0 + it * 0.2 },
                rsrq = valid(f.int(4))?.let { -19.5 + it * 0.5 },
            )
            "WCDMA", "TD-SCDMA" -> Signal(
                rat = rat,
                rssi = valid(f.int(1))?.let { -120 + it },
                rscp = valid(f.int(2))?.let { -120 + it },
                ecio = valid(f.int(3))?.let { -32.0 + it * 0.5 },
            )
            "GSM" -> Signal(rat = rat, rssi = valid(f.int(1))?.let { -120 + it })
            else -> Signal(rat = rat)
        }
    }

    fun hfreqinfo(v: String): Freq? {
        val f = csv(v)
        if (f.size < 9) return null
        return Freq(
            sysMode = f.int(1) ?: return null,
            band = f.int(2) ?: return null,
            dlEarfcn = f.int(3) ?: return null,
            dlMhz = (f.int(4) ?: 0) / 10.0,
            dlBwMhz = (f.int(5) ?: 0) / 1000.0,
            ulEarfcn = f.int(6) ?: 0,
            ulMhz = (f.int(7) ?: 0) / 10.0,
            ulBwMhz = (f.int(8) ?: 0) / 1000.0,
        )
    }

    fun cecellid(v: String): Cell? {
        val f = csv(v)
        if (f.size < 4) return null
        val ci = f[1].toLongOrNull() ?: return null
        if (ci < 0) return null
        return Cell(plmn = f[0], ci = ci, pci = f.int(2) ?: -1, tac = f.int(3) ?: -1)
    }

    fun sysinfoex(v: String): SysInfo? {
        val f = csv(v)
        if (f.size < 9) return null
        return SysInfo(
            srvStatus = f.int(0) ?: 0,
            srvDomain = f.int(1) ?: 0,
            roam = f.int(2) ?: 0,
            simState = f.int(3) ?: 0,
            sysMode = f.int(5) ?: 0,
            sysModeName = f[6],
            subMode = f.int(7) ?: 0,
            subModeName = f[8],
        )
    }

    fun cerssi(v: String): RadioDetail? {
        val all = csv(v).dropLastWhile { it.isEmpty() }
        if (all.size < 18) return null
        val f = all.takeLast(18)
        fun at(i: Int) = f[i].toIntOrNull()
        val ant = at(9)?.takeIf { it in 1..4 }
        val n = ant ?: 4
        return RadioDetail(
            rank = at(6)?.takeIf { it in 1..8 },
            cqi0 = at(7)?.takeIf { it in 0..15 },
            cqi1 = at(8)?.takeIf { it in 0..15 },
            antennas = ant,
            rsrpRx = (10 until 10 + n).mapNotNull { i -> at(i)?.takeIf { it in -160..-20 } },
            sinrRx = (14 until 14 + n).mapNotNull { i -> at(i)?.takeIf { it != 99 && it in -30..60 } },
        )
    }

    fun cops(v: String): Operator? {
        val f = csv(v)
        if (f.size < 3) return null
        return Operator(mode = f.int(0) ?: 0, plmn = f[2], act = f.int(3) ?: -1)
    }

    fun lcacell(v: String): List<CaEntry> = csv(v).mapNotNull { e ->
        val p = e.trim().split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
        if (p.size < 4) null else CaEntry(p[0], p[1], p[2], p[3])
    }

    fun syscfgex(v: String): SysCfg? {
        val f = csv(v)
        if (f.size < 4) return null
        return SysCfg(
            acqOrder = f[0],
            band = f[1],
            roam = f.int(2) ?: 0,
            srvDomain = f.int(3) ?: 0,
            lteMask = f.getOrNull(4)?.let { BandMask.parse(it) },
        )
    }

    private val pairRegex = Regex("\\(\\s*([0-9a-fA-F]+)\\s*,\\s*\"([^\"]*)\"\\s*\\)")

    fun syscfgexRange(v: String): SupportedCfg? {
        val modesGroup = Regex("^\\s*\\(([^)]*)\\)").find(v)?.groupValues?.get(1) ?: return null
        val modes = modesGroup.split(',').map { it.trim().trim('"') }.filter { it.isNotEmpty() }
        val lte = pairRegex.findAll(v).map { it.groupValues[1] to it.groupValues[2] }
            .firstOrNull { it.second.trim().startsWith("LTE") }
            ?.first?.let { BandMask.parse(it) } ?: return null
        return SupportedCfg(modes, lte)
    }

    fun netscan(v: String): ScanCell {
        val f = csv(v)
        val earfcn = f.int(0)
        val bandFromHex = f.getOrNull(9)?.let { BandMask.parse(it) }?.let { BandMask.bands(it).firstOrNull() }
        val mcc = f.getOrNull(4).orEmpty()
        val mnc = f.getOrNull(5).orEmpty()
        return ScanCell(
            earfcn = earfcn,
            band = earfcn?.let { LteBands.fromEarfcn(it) } ?: bandFromHex,
            tac = f.getOrNull(3)?.takeIf { it.isNotEmpty() },
            plmn = (mcc + mnc).takeIf { it.isNotEmpty() },
            rsrp = f.int(7),
            cid = f.getOrNull(8)?.takeIf { it.isNotEmpty() },
            pci = f.int(11),
            raw = v,
        )
    }

    fun monnc(lines: List<String>, now: Long): List<SeenCell> = lines.mapNotNull { l ->
        val f = csv(l).map { it.trim().trim('"') }
        val rat = when (f.getOrNull(0)?.uppercase()) {
            "LTE" -> Rat.LTE
            "NR" -> Rat.NR
            else -> return@mapNotNull null
        }
        val arfcn = f.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
        val pci = f.getOrNull(2)?.let { it.toIntOrNull() ?: it.removePrefix("0x").removePrefix("0X").toIntOrNull(16) } ?: return@mapNotNull null
        val rsrp = f.getOrNull(3)?.toIntOrNull()?.takeIf { it in -160..-20 }
        val rsrq = f.getOrNull(4)?.toDoubleOrNull()?.takeIf { it in -40.0..0.0 }
        val sinr = if (rat == Rat.NR) f.getOrNull(5)?.toDoubleOrNull()?.takeIf { it in -30.0..50.0 } else null
        SeenCell(
            rat = rat,
            arfcn = arfcn,
            pci = pci,
            band = if (rat == Rat.LTE) LteBands.fromEarfcn(arfcn) else null,
            rsrp = rsrp,
            rsrq = rsrq,
            sinr = sinr,
            lastSeen = now,
            source = CellSource.NEIGHBOUR,
        )
    }
}
