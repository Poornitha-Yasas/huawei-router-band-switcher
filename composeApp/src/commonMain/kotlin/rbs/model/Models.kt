package rbs.model

data class Signal(
    val rat: String,
    val rssi: Int? = null,
    val rsrp: Int? = null,
    val sinr: Double? = null,
    val rsrq: Double? = null,
    val rscp: Int? = null,
    val ecio: Double? = null,
    val ta: Int? = null,
)

data class Freq(
    val sysMode: Int,
    val band: Int,
    val dlEarfcn: Int,
    val dlMhz: Double,
    val dlBwMhz: Double,
    val ulEarfcn: Int,
    val ulMhz: Double,
    val ulBwMhz: Double,
)

data class Cell(val plmn: String, val ci: Long, val pci: Int, val tac: Int) {
    val enb: Long get() = ci / 256
    val sector: Long get() = ci % 256
}

data class SysInfo(
    val srvStatus: Int,
    val srvDomain: Int,
    val roam: Int,
    val simState: Int,
    val sysMode: Int,
    val sysModeName: String,
    val subMode: Int,
    val subModeName: String,
) {
    val hasService: Boolean get() = srvStatus == 2
}

data class Operator(val mode: Int, val plmn: String, val act: Int)

data class CaEntry(val index: Int, val ul: Int, val dl: Int, val active: Int)

data class SysCfg(
    val acqOrder: String,
    val band: String,
    val roam: Int,
    val srvDomain: Int,
    val lteMask: ULong?,
    val nrMask: Set<Int>? = null,
    val nrRaw: String? = null,
) {
    val mode: NetMode? get() = NetMode.fromCode(acqOrder)
}

data class SupportedCfg(
    val modes: List<String>,
    val lteMask: ULong,
    val nrBands: Set<Int> = emptySet(),
)

data class ScanCell(
    val earfcn: Int?,
    val band: Int?,
    val tac: String?,
    val plmn: String?,
    val rsrp: Int?,
    val cid: String?,
    val pci: Int?,
    val raw: String,
)

data class RadioDetail(
    val rank: Int?,
    val cqi0: Int?,
    val cqi1: Int?,
    val antennas: Int?,
    val rsrpRx: List<Int>,
    val sinrRx: List<Int>,
)

data class NrSignal(
    val rsrp: Int? = null,
    val rsrq: Double? = null,
    val sinr: Double? = null,
    val band: Int? = null,
    val arfcn: Int? = null,
    val pci: Int? = null,
    val dlBwMhz: Double? = null,
    val ta: Int? = null,
)

data class Snapshot(
    val signal: Signal?,
    val freq: Freq?,
    val cell: Cell?,
    val sys: SysInfo?,
    val ca: List<CaEntry>,
    val radio: RadioDetail? = null,
    val nr: NrSignal? = null,
)

data class HistoryPoint(val rsrp: Int?, val sinr: Double?, val rsrq: Double?)

enum class NetMode(val code: String, val label: String) {
    AUTO("00", "Auto"),
    NR("08", "5G only"),
    LTE("03", "4G only"),
    WCDMA("02", "3G only"),
    GSM("01", "2G only");

    companion object {
        fun fromCode(code: String): NetMode? = entries.firstOrNull { it.code == code }
    }
}

data class LteBand(val number: Int, val label: String, val duplex: String)

object LteBands {
    private val known = listOf(
        LteBand(1, "2100", "FDD"),
        LteBand(2, "1900 PCS", "FDD"),
        LteBand(3, "1800", "FDD"),
        LteBand(4, "1700/2100 AWS", "FDD"),
        LteBand(5, "850", "FDD"),
        LteBand(7, "2600", "FDD"),
        LteBand(8, "900", "FDD"),
        LteBand(12, "700 a", "FDD"),
        LteBand(13, "700 c", "FDD"),
        LteBand(17, "700 b", "FDD"),
        LteBand(18, "800 Lower", "FDD"),
        LteBand(19, "800 Upper", "FDD"),
        LteBand(20, "800 DD", "FDD"),
        LteBand(25, "1900+", "FDD"),
        LteBand(26, "850+", "FDD"),
        LteBand(28, "700 APT", "FDD"),
        LteBand(32, "1500 L", "SDL"),
        LteBand(34, "2000", "TDD"),
        LteBand(38, "2600", "TDD"),
        LteBand(39, "1900", "TDD"),
        LteBand(40, "2300", "TDD"),
        LteBand(41, "2500", "TDD"),
        LteBand(42, "3500", "TDD"),
        LteBand(43, "3700", "TDD"),
    ).associateBy { it.number }

    fun of(n: Int): LteBand = known[n] ?: LteBand(n, "", "")

    private val earfcnRanges = listOf(
        0..599 to 1, 600..1199 to 2, 1200..1949 to 3, 1950..2399 to 4, 2400..2649 to 5,
        2750..3449 to 7, 3450..3799 to 8, 5010..5179 to 12, 5180..5279 to 13, 5730..5849 to 17,
        5850..5999 to 18, 6000..6149 to 19, 6150..6449 to 20, 8040..8689 to 25, 8690..9039 to 26,
        9210..9659 to 28, 9920..10359 to 32, 36200..36349 to 34, 37750..38249 to 38,
        38250..38649 to 39, 38650..39649 to 40, 39650..41589 to 41, 41590..43589 to 42, 43590..45589 to 43,
    )

    fun fromEarfcn(earfcn: Int): Int? = earfcnRanges.firstOrNull { earfcn in it.first }?.second
}

object NrBands {
    private val known = listOf(
        LteBand(1, "2100", "FDD"),
        LteBand(3, "1800", "FDD"),
        LteBand(5, "850", "FDD"),
        LteBand(7, "2600", "FDD"),
        LteBand(8, "900", "FDD"),
        LteBand(20, "800 DD", "FDD"),
        LteBand(28, "700 APT", "FDD"),
        LteBand(38, "2600", "TDD"),
        LteBand(40, "2300", "TDD"),
        LteBand(41, "2500", "TDD"),
        LteBand(77, "3700 C-band", "TDD"),
        LteBand(78, "3500 C-band", "TDD"),
        LteBand(79, "4700", "TDD"),
    ).associateBy { it.number }

    fun of(n: Int): LteBand = known[n] ?: LteBand(n, "", "")
}

enum class Rat { LTE, NR }

data class CellTarget(val rat: Rat, val arfcn: Int, val pci: Int, val band: Int? = null, val scs: Int? = null) {
    val key: String get() = "${rat.name}:$arfcn:$pci"

    fun encode(): String = listOf(rat.name, arfcn, pci, band ?: "", scs ?: "").joinToString(",")

    companion object {
        fun decode(s: String?): CellTarget? {
            val f = s?.split(',') ?: return null
            if (f.size < 3) return null
            val rat = runCatching { Rat.valueOf(f[0]) }.getOrNull() ?: return null
            return CellTarget(rat, f[1].toIntOrNull() ?: return null, f[2].toIntOrNull() ?: return null, f.getOrNull(3)?.toIntOrNull(), f.getOrNull(4)?.toIntOrNull())
        }
    }
}

enum class CellSource(val label: String) {
    SERVING("Connected now"),
    CA("Extra carrier"),
    NEIGHBOUR("Router neighbour list"),
    SWEEP("Band check"),
    SCAN("Deep scan"),
}

data class SeenCell(
    val rat: Rat,
    val arfcn: Int,
    val pci: Int,
    val band: Int? = null,
    val ci: Long? = null,
    val tac: Int? = null,
    val plmn: String? = null,
    val rsrp: Int? = null,
    val rsrq: Double? = null,
    val sinr: Double? = null,
    val rssi: Int? = null,
    val bestRsrp: Int? = null,
    val ta: Int? = null,
    val bwMhz: Double? = null,
    val lastSeen: Long = 0L,
    val source: CellSource = CellSource.SERVING,
    val serving: Boolean = false,
) {
    val key: String get() = "${rat.name}:$arfcn:$pci"
    val target: CellTarget get() = CellTarget(rat, arfcn, pci, band)
    val enb: Long? get() = ci?.let { if (rat == Rat.NR) it / 4096 else it / 256 }
    val sector: Long? get() = ci?.let { if (rat == Rat.NR) it % 4096 else it % 256 }
}
