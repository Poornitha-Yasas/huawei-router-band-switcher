package rbs.router

import rbs.at.AtParser
import rbs.at.BandMask
import rbs.model.CellSource
import rbs.model.CellTarget
import rbs.model.Cell
import rbs.model.Freq
import rbs.model.LteBands
import rbs.model.NetMode
import rbs.model.NrSignal
import rbs.model.Rat
import rbs.model.ScanCell
import rbs.model.SeenCell
import rbs.model.Signal
import rbs.model.Snapshot
import rbs.model.SupportedCfg
import rbs.model.SysCfg
import rbs.model.SysInfo

object QuectelCodec {
    const val SERVING = "AT+QENG=\"servingcell\""
    const val NEIGHBOURS = "AT+QENG=\"neighbourcell\""
    const val LTE_BANDS = "AT+QNWPREFCFG=\"lte_band\""
    const val NR_BANDS = "AT+QNWPREFCFG=\"nr5g_band\""
    const val MODE = "AT+QNWPREFCFG=\"mode_pref\""
    const val POLICY = "AT+QNWPREFCFG=\"policy_band\""
    const val LOCK_PROBE = "AT+QNWLOCK=?"
    val POLL = listOf(SERVING, NEIGHBOURS)
    val SLOW = listOf(LTE_BANDS, NR_BANDS, MODE, "AT+COPS?")
    val ONCE = listOf("AT+CGMI", "AT+CGMM", "AT+CGMR", POLICY, LOCK_PROBE)

    private val bwMhz = mapOf(0 to 1.4, 1 to 3.0, 2 to 5.0, 3 to 10.0, 4 to 15.0, 5 to 20.0)

    fun isQuectel(maker: String?, model: String?): Boolean {
        val m = (maker.orEmpty() + " " + model.orEmpty()).uppercase()
        return "QUECTEL" in m || Regex("\\b(RM5\\d\\d|RG5\\d\\d|EM\\d\\d|EG\\d\\d|EC2\\d|EP06)").containsMatchIn(m)
    }

    private fun fields(line: String): List<String> {
        val f = AtParser.csv(line).map { it.trim().trim('"') }.toMutableList()
        if (f.firstOrNull() == "servingcell") f.removeAt(0)
        return f
    }

    private fun sinrDb(raw: Double?): Double? = raw?.let { if (it > 40) it / 5 - 20 else it }

    fun serving(lines: List<String>, prevSys: SysInfo?): Snapshot? {
        var signal: Signal? = null
        var freq: Freq? = null
        var cell: Cell? = null
        var nr: NrSignal? = null
        var state: String? = null
        for (l in lines) {
            val f = fields(l)
            if (f.size == 1) {
                state = f[0]
                continue
            }
            val start = if (f.getOrNull(0) in setOf("SEARCH", "LIMSRV", "NOCONN", "CONNECT")) {
                state = f[0]
                1
            } else 0
            val g = f.drop(start)
            when (g.getOrNull(0)) {
                "LTE" -> {
                    val earfcn = g.getOrNull(6)?.toIntOrNull() ?: continue
                    val band = g.getOrNull(7)?.toIntOrNull() ?: LteBands.fromEarfcn(earfcn) ?: 0
                    val bw = g.getOrNull(9)?.toIntOrNull()?.let { bwMhz[it] } ?: 0.0
                    freq = Freq(6, band, earfcn, 0.0, bw, 0, 0.0, 0.0)
                    cell = Cell(
                        plmn = (g.getOrNull(2).orEmpty() + g.getOrNull(3).orEmpty().padStart(2, '0')),
                        ci = g.getOrNull(4)?.toLongOrNull(16) ?: 0L,
                        pci = g.getOrNull(5)?.toIntOrNull() ?: -1,
                        tac = g.getOrNull(10)?.toIntOrNull(16) ?: 0,
                    )
                    signal = Signal(
                        rat = "LTE",
                        rsrp = g.getOrNull(11)?.toIntOrNull(),
                        rsrq = g.getOrNull(12)?.toDoubleOrNull(),
                        rssi = g.getOrNull(13)?.toIntOrNull(),
                        sinr = sinrDb(g.getOrNull(14)?.toDoubleOrNull()),
                    )
                }
                "NR5G-NSA" -> nr = NrSignal(
                    pci = g.getOrNull(3)?.toIntOrNull(),
                    rsrp = g.getOrNull(4)?.toIntOrNull(),
                    sinr = g.getOrNull(5)?.toDoubleOrNull(),
                    rsrq = g.getOrNull(6)?.toDoubleOrNull(),
                    arfcn = g.getOrNull(7)?.toIntOrNull(),
                    band = g.getOrNull(8)?.toIntOrNull(),
                )
                "NR5G-SA" -> nr = NrSignal(
                    pci = g.getOrNull(5)?.toIntOrNull(),
                    arfcn = g.getOrNull(7)?.toIntOrNull(),
                    band = g.getOrNull(8)?.toIntOrNull(),
                    rsrp = g.getOrNull(10)?.toIntOrNull(),
                    rsrq = g.getOrNull(11)?.toDoubleOrNull(),
                    sinr = g.getOrNull(12)?.toDoubleOrNull(),
                )
            }
        }
        if (signal == null && nr == null && state == null) return null
        val registered = state != "SEARCH" && state != "LIMSRV" && (signal != null || nr != null)
        val sys = SysInfo(
            srvStatus = if (registered) 2 else 0,
            srvDomain = 3,
            roam = prevSys?.roam ?: 0,
            simState = 1,
            sysMode = if (nr != null && signal == null) 7 else 6,
            sysModeName = if (nr != null && signal == null) "NR" else "LTE",
            subMode = 0,
            subModeName = if (nr != null && signal != null) "LTE + NR" else "",
        )
        return Snapshot(signal = signal, freq = freq, cell = cell, sys = sys, ca = emptyList(), nr = nr)
    }

    fun neighbours(lines: List<String>): List<SeenCell> = lines.mapNotNull { l ->
        val f = AtParser.csv(l).map { it.trim().trim('"') }
        if (f.getOrNull(0)?.startsWith("neighbourcell") != true) return@mapNotNull null
        when (f.getOrNull(1)) {
            "LTE" -> {
                val earfcn = f.getOrNull(2)?.toIntOrNull() ?: return@mapNotNull null
                SeenCell(
                    rat = Rat.LTE,
                    arfcn = earfcn,
                    pci = f.getOrNull(3)?.toIntOrNull() ?: return@mapNotNull null,
                    band = LteBands.fromEarfcn(earfcn),
                    rsrq = f.getOrNull(4)?.toDoubleOrNull(),
                    rsrp = f.getOrNull(5)?.toIntOrNull(),
                    rssi = f.getOrNull(6)?.toIntOrNull(),
                    sinr = sinrDb(f.getOrNull(7)?.toDoubleOrNull()),
                    source = CellSource.NEIGHBOUR,
                )
            }
            else -> null
        }
    }

    fun bandList(line: String?): Set<Int>? {
        val f = line?.let { AtParser.csv(it).map { s -> s.trim().trim('"') } } ?: return null
        return f.getOrNull(1)?.split(':')?.mapNotNull { it.trim().toIntOrNull() }?.toSet()
    }

    fun policy(lines: List<String>): Pair<Set<Int>, Set<Int>> {
        var lte = emptySet<Int>()
        var nr = emptySet<Int>()
        lines.forEach { l ->
            val f = AtParser.csv(l).map { it.trim().trim('"') }
            val set = f.getOrNull(1)?.split(':')?.mapNotNull { it.trim().toIntOrNull() }?.toSet().orEmpty()
            when (f.getOrNull(0)) {
                "lte_band" -> lte = set
                "nr5g_band", "nsa_nr5g_band" -> nr = nr + set
            }
        }
        return lte to nr
    }

    fun modeCode(line: String?): String? {
        val v = line?.let { AtParser.csv(it).getOrNull(1)?.trim()?.trim('"')?.uppercase() } ?: return null
        return when (v) {
            "AUTO" -> NetMode.AUTO.code
            "LTE" -> NetMode.LTE.code
            "NR5G" -> NetMode.NR.code
            "WCDMA" -> NetMode.WCDMA.code
            else -> NetMode.AUTO.code
        }
    }

    fun setLte(mask: ULong): String = "$LTE_BANDS,${BandMask.bands(mask).joinToString(":")}"

    fun setNr(bands: Set<Int>): String = "$NR_BANDS,${bands.sorted().joinToString(":")}"

    fun setMode(mode: NetMode): String = "$MODE," + when (mode) {
        NetMode.AUTO -> "AUTO"
        NetMode.LTE -> "LTE"
        NetMode.NR -> "NR5G"
        NetMode.WCDMA -> "WCDMA"
        NetMode.GSM -> "AUTO"
    }

    fun lock(t: CellTarget, legacy: Boolean): String = when (t.rat) {
        Rat.LTE -> "AT+QNWLOCK=\"${if (legacy) "common/lte" else "common/4g"}\",1,${t.arfcn},${t.pci}"
        Rat.NR -> "AT+QNWLOCK=\"common/5g\",${t.pci},${t.arfcn},${t.scs ?: 30},${t.band ?: 0}"
    }

    fun unlock(rat: Rat, legacy: Boolean): String = when (rat) {
        Rat.LTE -> "AT+QNWLOCK=\"${if (legacy) "common/lte" else "common/4g"}\",0"
        Rat.NR -> "AT+QNWLOCK=\"common/5g\",0"
    }
}

class QuectelAtBackend(
    private val client: AtClient,
    private val transportLabel: String,
) : RouterBackend {
    private var canLock = false
    private var legacyLock = false
    private var model: String? = null

    override val capabilities: RouterCapabilities
        get() = RouterCapabilities(
            canLockBands = true,
            canLockNrBands = true,
            canSetMode = true,
            canScanCells = false,
            canScanNeighbours = true,
            canLockCell = canLock,
            canLockNrCell = canLock,
            isBeta = true,
            backendLabel = "Quectel ($transportLabel)",
            detail = model.orEmpty(),
        )

    override suspend fun readOnce(prev: RouterStatus): RouterStatus {
        val r = client.query(QuectelCodec.ONCE + QuectelCodec.SLOW)
        val probe = r[QuectelCodec.LOCK_PROBE]
        canLock = probe?.ok == true
        legacyLock = probe?.lines?.any { "common/lte" in it } == true && probe.lines.none { "common/4g" in it }
        model = r["AT+CGMM"]?.first?.trim() ?: model
        val (lte, nr) = QuectelCodec.policy(r[QuectelCodec.POLICY]?.lines.orEmpty())
        val supported = SupportedCfg(listOf("00", "03", "08"), BandMask.mask(lte.ifEmpty { listOf(1, 3, 5, 7, 8, 20, 28, 38, 40, 41) }), nr)
        return merge(prev.copy(supported = supported, model = model, firmware = r["AT+CGMR"]?.first?.trim() ?: prev.firmware), r)
    }

    override suspend fun poll(prev: RouterStatus, includeSlow: Boolean): RouterStatus =
        merge(prev, client.query(if (includeSlow) QuectelCodec.POLL + QuectelCodec.SLOW else QuectelCodec.POLL))

    private fun merge(prev: RouterStatus, r: Map<String, rbs.at.AtReply>): RouterStatus {
        var st = prev
        r[QuectelCodec.SERVING]?.takeIf { it.ok }?.let { rep ->
            QuectelCodec.serving(rep.lines, prev.snapshot?.sys)?.let { st = st.copy(snapshot = it) }
        }
        r[QuectelCodec.NEIGHBOURS]?.takeIf { it.ok }?.let { st = st.copy(neighbours = QuectelCodec.neighbours(it.lines)) }
        r["AT+COPS?"]?.first?.let(AtParser::cops)?.let { st = st.copy(operator = it) }
        val lte = QuectelCodec.bandList(r[QuectelCodec.LTE_BANDS]?.first)
        val nr = QuectelCodec.bandList(r[QuectelCodec.NR_BANDS]?.first)
        val mode = QuectelCodec.modeCode(r[QuectelCodec.MODE]?.first)
        if (lte != null || mode != null) {
            val old = st.cfg
            st = st.copy(
                cfg = SysCfg(
                    acqOrder = mode ?: old?.acqOrder ?: NetMode.AUTO.code,
                    band = old?.band ?: "",
                    roam = old?.roam ?: 0,
                    srvDomain = old?.srvDomain ?: 0,
                    lteMask = lte?.let { BandMask.mask(it) } ?: old?.lteMask,
                    nrMask = nr ?: old?.nrMask,
                ),
            )
        }
        return st
    }

    private suspend fun write(cmd: String, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        val r = client.query(listOf(cmd) + QuectelCodec.SLOW, perCommandSec = 10, totalSec = 40)
        val w = r[cmd]
        val res = when {
            w?.ok == true -> ActionResult(true, "Router accepted the change")
            w?.status != null -> ActionResult(false, "Router replied ${w.status}")
            else -> ActionResult(false, "No reply from router")
        }
        return res to merge(prev, r)
    }

    override suspend fun setLteBands(mask: ULong, prev: RouterStatus) = write(QuectelCodec.setLte(mask), prev)

    override suspend fun setNrBands(bands: Set<Int>, prev: RouterStatus) = write(QuectelCodec.setNr(bands), prev)

    override suspend fun setMode(mode: NetMode, prev: RouterStatus) = write(QuectelCodec.setMode(mode), prev)

    override suspend fun lockCell(target: CellTarget, prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        if (target.rat == Rat.NR && prev.snapshot?.signal != null) {
            return ActionResult(false, "5G tower lock only works in 5G standalone mode") to prev
        }
        return write(QuectelCodec.lock(target, legacyLock), prev)
    }

    override suspend fun unlockCell(prev: RouterStatus): Pair<ActionResult, RouterStatus> {
        val cmds = listOf(QuectelCodec.unlock(Rat.LTE, legacyLock), QuectelCodec.unlock(Rat.NR, legacyLock))
        val r = client.query(cmds, perCommandSec = 10, totalSec = 30)
        val ok = r[cmds[0]]?.ok == true
        return ActionResult(ok, if (ok) "Tower lock removed" else "Router replied ${r[cmds[0]]?.status ?: "nothing"}") to prev
    }

    override fun previewCellLock(target: CellTarget): String = QuectelCodec.lock(target, legacyLock)

    override suspend fun scanCells(): Pair<List<ScanCell>, String> = emptyList<ScanCell>() to "Neighbour cells appear automatically"

    override fun previewBandSwitch(mask: ULong): String = QuectelCodec.setLte(mask)

    override fun previewNrBandSwitch(bands: Set<Int>): String = QuectelCodec.setNr(bands)

    override fun previewModeSwitch(mode: NetMode): String = QuectelCodec.setMode(mode)

    override fun previewScan(): String = QuectelCodec.NEIGHBOURS

    override fun diagnostics(): String = "Backend: Quectel AT over $transportLabel\nModel: ${model ?: "--"}\nTower lock: $canLock (legacy=$legacyLock)"

    override fun close() = client.close()
}
