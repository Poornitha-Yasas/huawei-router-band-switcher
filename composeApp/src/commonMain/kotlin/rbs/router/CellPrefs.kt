package rbs.router

import rbs.at.BandMask
import rbs.model.CellTarget

enum class LookupMode(val label: String) { OFF("Off"), BEACONDB("beaconDB"), OPENCELLID("OpenCellID") }

data class TowerFix(val lat: Double, val lon: Double, val accuracy: Int?)

data class CellPrefs(
    val lock: CellTarget? = null,
    val lockSoft: Boolean = false,
    val restoreMask: ULong? = null,
    val guardOn: Boolean = false,
    val primary: CellTarget? = null,
    val backups: List<CellTarget> = emptyList(),
    val bestFallback: Boolean = true,
    val checkInternet: Boolean = true,
    val lookup: LookupMode = LookupMode.OFF,
    val openCellIdKey: String = "",
    val homeLat: Double? = null,
    val homeLon: Double? = null,
    val towers: Map<String, TowerFix> = emptyMap(),
) {
    fun encode(): String {
        val m = linkedMapOf(
            "lock" to (lock?.encode() ?: ""),
            "soft" to lockSoft.toString(),
            "restore" to (restoreMask?.let { BandMask.hex(it) } ?: ""),
            "guard" to guardOn.toString(),
            "primary" to (primary?.encode() ?: ""),
            "backups" to backups.joinToString(";") { it.encode() },
            "best" to bestFallback.toString(),
            "net" to checkInternet.toString(),
            "lookup" to lookup.name,
            "ocid" to openCellIdKey,
            "home" to if (homeLat != null && homeLon != null) "$homeLat;$homeLon" else "",
            "towers" to towers.entries.take(MAX_TOWERS).joinToString(";") { (k, v) -> "$k=${v.lat}/${v.lon}/${v.accuracy ?: ""}" },
        )
        return m.entries.joinToString("\n") { (k, v) -> "$k\t" + v.replace("\n", " ").replace("\t", " ") }
    }

    companion object {
        const val KEY = "cell_v1"
        const val MAX_TOWERS = 120

        fun decode(s: String?): CellPrefs {
            if (s.isNullOrBlank()) return CellPrefs()
            val m = s.lines().mapNotNull { l -> l.split('\t', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            fun bool(k: String, d: Boolean) = m[k]?.toBooleanStrictOrNull() ?: d
            val home = m["home"]?.split(';')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 }
            return CellPrefs(
                lock = CellTarget.decode(m["lock"]),
                lockSoft = bool("soft", false),
                restoreMask = m["restore"]?.let { BandMask.parse(it) },
                guardOn = bool("guard", false),
                primary = CellTarget.decode(m["primary"]),
                backups = m["backups"].orEmpty().split(';').mapNotNull { CellTarget.decode(it) }.take(3),
                bestFallback = bool("best", true),
                checkInternet = bool("net", true),
                lookup = LookupMode.entries.firstOrNull { it.name == m["lookup"] } ?: LookupMode.OFF,
                openCellIdKey = m["ocid"].orEmpty(),
                homeLat = home?.get(0),
                homeLon = home?.get(1),
                towers = m["towers"].orEmpty().split(';').mapNotNull { e ->
                    val (k, v) = e.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
                    val p = v.split('/')
                    val lat = p.getOrNull(0)?.toDoubleOrNull() ?: return@mapNotNull null
                    val lon = p.getOrNull(1)?.toDoubleOrNull() ?: return@mapNotNull null
                    k to TowerFix(lat, lon, p.getOrNull(2)?.toIntOrNull())
                }.toMap(),
            )
        }
    }
}
