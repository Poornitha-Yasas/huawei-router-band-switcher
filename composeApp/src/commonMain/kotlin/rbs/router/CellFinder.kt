package rbs.router

import rbs.model.CellSource
import rbs.model.LteBands
import rbs.model.Rat
import rbs.model.ScanCell
import rbs.model.SeenCell
import kotlin.math.log10
import kotlin.math.pow

object CellFinder {
    const val MAX = 64

    fun serving(status: RouterStatus, now: Long): List<SeenCell> {
        val snap = status.snapshot ?: return emptyList()
        val out = mutableListOf<SeenCell>()
        val f = snap.freq
        val c = snap.cell
        val sig = snap.signal
        if (f != null && c != null && f.dlEarfcn > 0) {
            out += SeenCell(
                rat = Rat.LTE,
                arfcn = f.dlEarfcn,
                pci = c.pci,
                band = f.band.takeIf { it > 0 } ?: LteBands.fromEarfcn(f.dlEarfcn),
                ci = c.ci.takeIf { it > 0 },
                tac = c.tac.takeIf { it > 0 },
                plmn = c.plmn.ifBlank { null } ?: status.operator?.plmn,
                rsrp = sig?.rsrp,
                rsrq = sig?.rsrq,
                sinr = sig?.sinr,
                rssi = sig?.rssi,
                ta = sig?.ta,
                bwMhz = f.dlBwMhz.takeIf { it > 0 },
                lastSeen = now,
                source = CellSource.SERVING,
                serving = true,
            )
        }
        val nr = snap.nr
        if (nr?.arfcn != null && nr.pci != null) {
            out += SeenCell(
                rat = Rat.NR,
                arfcn = nr.arfcn,
                pci = nr.pci,
                band = nr.band,
                rsrp = nr.rsrp,
                rsrq = nr.rsrq,
                sinr = nr.sinr,
                ta = nr.ta,
                bwMhz = nr.dlBwMhz,
                lastSeen = now,
                source = CellSource.SERVING,
                serving = true,
            )
        }
        return out
    }

    fun fromScan(cells: List<ScanCell>, now: Long): List<SeenCell> = cells.mapNotNull { s ->
        val arfcn = s.earfcn ?: return@mapNotNull null
        val pci = s.pci ?: return@mapNotNull null
        SeenCell(
            rat = Rat.LTE,
            arfcn = arfcn,
            pci = pci,
            band = s.band,
            ci = s.cid?.let { it.toLongOrNull() ?: it.toLongOrNull(16) },
            tac = s.tac?.let { it.toIntOrNull() ?: it.toIntOrNull(16) },
            plmn = s.plmn,
            rsrp = s.rsrp,
            lastSeen = now,
            source = CellSource.SCAN,
        )
    }

    fun merge(prev: List<SeenCell>, incoming: List<SeenCell>): List<SeenCell> {
        val servingKeys = incoming.filter { it.serving }.map { it.key }.toSet()
        val byKey = LinkedHashMap<String, SeenCell>()
        prev.forEach { byKey[it.key] = if (servingKeys.isNotEmpty() && it.serving && it.key !in servingKeys) it.copy(serving = false) else it }
        incoming.forEach { n ->
            val old = byKey[n.key]
            byKey[n.key] = if (old == null) {
                n.copy(bestRsrp = n.rsrp)
            } else {
                n.copy(
                    band = n.band ?: old.band,
                    ci = n.ci ?: old.ci,
                    tac = n.tac ?: old.tac,
                    plmn = n.plmn ?: old.plmn,
                    rsrq = n.rsrq ?: old.rsrq,
                    sinr = n.sinr ?: old.sinr,
                    rssi = n.rssi ?: old.rssi,
                    ta = n.ta ?: old.ta,
                    bwMhz = n.bwMhz ?: old.bwMhz,
                    bestRsrp = listOfNotNull(old.bestRsrp, n.rsrp).maxOrNull(),
                    source = if (n.source == CellSource.NEIGHBOUR && old.source != CellSource.NEIGHBOUR) old.source else n.source,
                    serving = n.serving || (old.serving && n.key !in servingKeys && servingKeys.isEmpty()),
                )
            }
        }
        return byKey.values.sortedByDescending { it.lastSeen }.take(MAX)
    }

    fun observe(prev: List<SeenCell>, status: RouterStatus, now: Long): List<SeenCell> {
        val fresh = serving(status, now) + status.neighbours.map { it.copy(lastSeen = now) }
        if (fresh.isEmpty()) return prev
        return merge(prev, fresh)
    }

    fun score(c: SeenCell): Double {
        val rsrp = (c.rsrp ?: c.bestRsrp ?: -140).toDouble()
        val sinr = c.sinr ?: ((rsrp + 110) / 3.0).coerceIn(-5.0, 20.0)
        return (rsrp + 140) * 0.5 + sinr * 1.5
    }

    fun best(cells: List<SeenCell>, rat: Rat? = null): SeenCell? =
        cells.filter { rat == null || it.rat == rat }.maxByOrNull { score(it) }
}

object TowerDistance {
    private val centreMhz = mapOf(
        1 to 2140, 2 to 1960, 3 to 1842, 4 to 2132, 5 to 881, 7 to 2655, 8 to 942, 12 to 737, 13 to 751,
        17 to 740, 18 to 867, 19 to 882, 20 to 806, 25 to 1962, 26 to 876, 28 to 780, 32 to 1474,
        34 to 2017, 38 to 2595, 39 to 1900, 40 to 2350, 41 to 2593, 42 to 3500, 43 to 3700,
        77 to 3900, 78 to 3550, 79 to 4700,
    )

    fun fromTa(ta: Int?, rat: Rat): Double? {
        if (ta == null || ta < 0 || ta > 1282) return null
        if (rat != Rat.LTE) return null
        return ta * 78.12
    }

    fun estimate(rsrp: Int?, band: Int?): Double? {
        if (rsrp == null) return null
        val mhz = (band?.let { centreMhz[it] } ?: 1800).toDouble()
        val referencePower = 32.0
        val pathLoss = referencePower - rsrp
        val atOneKm = 128.0 + 33.9 * log10(mhz / 1800.0)
        val exponent = 3.5
        val km = 10.0.pow((pathLoss - atOneKm) / (10 * exponent))
        return (km * 1000).coerceIn(50.0, 30_000.0)
    }

    fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val p1 = lat1 * kotlin.math.PI / 180
        val p2 = lat2 * kotlin.math.PI / 180
        val dp = p2 - p1
        val dl = (lon2 - lon1) * kotlin.math.PI / 180
        val a = kotlin.math.sin(dp / 2).pow(2) + kotlin.math.cos(p1) * kotlin.math.cos(p2) * kotlin.math.sin(dl / 2).pow(2)
        return 2 * r * kotlin.math.asin(kotlin.math.sqrt(a))
    }

    fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = lat1 * kotlin.math.PI / 180
        val p2 = lat2 * kotlin.math.PI / 180
        val dl = (lon2 - lon1) * kotlin.math.PI / 180
        val y = kotlin.math.sin(dl) * kotlin.math.cos(p2)
        val x = kotlin.math.cos(p1) * kotlin.math.sin(p2) - kotlin.math.sin(p1) * kotlin.math.cos(p2) * kotlin.math.cos(dl)
        return (kotlin.math.atan2(y, x) * 180 / kotlin.math.PI + 360) % 360
    }

    fun label(meters: Double, rough: Boolean): String {
        val text = if (meters < 1000) "${(meters / 50).toInt() * 50 + 50} m" else {
            val tenths = (meters / 100).toInt()
            "${tenths / 10}.${tenths % 10} km"
        }
        return if (rough) "≈ $text" else text
    }
}

data class DistanceInfo(val meters: Double, val kind: Kind) {
    enum class Kind(val note: String) { TOWER_DB("from tower location"), TIMING("from timing advance"), ESTIMATE("rough estimate") }

    val text: String get() = TowerDistance.label(meters, kind == Kind.ESTIMATE)
}
