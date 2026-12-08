package rbs.ui

import kotlin.math.abs
import kotlin.math.roundToInt

fun Double.f1(): String {
    val r = (abs(this) * 10).roundToInt()
    val s = "${r / 10}.${r % 10}"
    return if (this < 0 && r != 0) "-$s" else s
}

fun Double.compact(): String = if (this % 1.0 == 0.0) toInt().toString() else f1()

enum class Level(val label: String, val bars: Int) {
    EXCELLENT("Excellent", 4),
    GOOD("Good", 3),
    FAIR("Fair", 2),
    POOR("Poor", 1),
}

data class Rating(val level: Level, val strength: Level?, val quality: Level?) {
    val breakdown: String
        get() = listOfNotNull(strength?.let { "Strength ${it.label}" }, quality?.let { "Quality ${it.label}" }).joinToString(" · ")
}

object Quality {
    fun strength(rsrp: Int) = when {
        rsrp >= -85 -> Level.EXCELLENT
        rsrp >= -95 -> Level.GOOD
        rsrp >= -105 -> Level.FAIR
        else -> Level.POOR
    }

    fun clarity(sinr: Double) = when {
        sinr >= 15 -> Level.EXCELLENT
        sinr >= 8 -> Level.GOOD
        sinr >= 0 -> Level.FAIR
        else -> Level.POOR
    }

    private fun score(rsrp: Int?, sinr: Double?): Rating? {
        val st = rsrp?.let { strength(it) }
        val q = sinr?.let { clarity(it) }
        val level = when {
            st != null && q != null -> {
                val weighted = (st.bars * 0.4 + q.bars * 0.6)
                val n = kotlin.math.round(weighted).toInt().coerceAtMost(st.bars + 1).coerceIn(1, 4)
                Level.entries.first { it.bars == n }
            }
            st != null -> st
            q != null -> q
            else -> return null
        }
        return Rating(level, st, q)
    }

    fun overall(signal: rbs.model.Signal?, nr: rbs.model.NrSignal? = null): Rating? {
        val lte = score(signal?.rsrp, signal?.sinr)
        val five = nr?.let { score(it.rsrp, it.sinr) }
        return listOfNotNull(lte, five).maxByOrNull { it.level.bars }
    }

    fun rsrp(v: Int) = when {
        v >= -80 -> Level.EXCELLENT
        v >= -90 -> Level.GOOD
        v >= -100 -> Level.FAIR
        else -> Level.POOR
    }

    fun sinr(v: Double) = when {
        v >= 20 -> Level.EXCELLENT
        v >= 13 -> Level.GOOD
        v >= 0 -> Level.FAIR
        else -> Level.POOR
    }

    fun rsrq(v: Double) = when {
        v >= -10 -> Level.EXCELLENT
        v >= -15 -> Level.GOOD
        v >= -20 -> Level.FAIR
        else -> Level.POOR
    }

    fun rssi(v: Int) = when {
        v >= -65 -> Level.EXCELLENT
        v >= -75 -> Level.GOOD
        v >= -85 -> Level.FAIR
        else -> Level.POOR
    }

    fun fraction(v: Double, min: Double, max: Double): Float = ((v - min) / (max - min)).coerceIn(0.0, 1.0).toFloat()

    fun rsrpFraction(v: Int) = fraction(v.toDouble(), -125.0, -70.0)
    fun sinrFraction(v: Double) = fraction(v, -5.0, 30.0)
    fun rsrqFraction(v: Double) = fraction(v, -20.0, -3.0)
    fun rssiFraction(v: Int) = fraction(v.toDouble(), -100.0, -50.0)
}
