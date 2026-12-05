package rbs.at

object BandMask {
    const val ALL: ULong = 0x7FFFFFFFFFFFFFFFuL

    fun bands(mask: ULong): List<Int> = (1..64).filter { mask and (1uL shl (it - 1)) != 0uL }

    fun mask(bands: Collection<Int>): ULong = bands.fold(0uL) { acc, b -> acc or (1uL shl (b - 1)) }

    fun hex(mask: ULong): String = mask.toString(16).uppercase()

    fun parse(hex: String): ULong? = hex.trim().trim('"').takeIf { it.isNotEmpty() }?.toULongOrNull(16)

    fun effective(mask: ULong, supported: ULong): List<Int> = bands(mask and supported)

    fun isAll(mask: ULong, supported: ULong): Boolean = mask == ALL || (supported != 0uL && mask and supported == supported)

    fun describe(mask: ULong?, supported: ULong): String = when {
        mask == null -> "?"
        isAll(mask, supported) -> "All bands"
        else -> effective(mask, if (supported == 0uL) ALL else supported).joinToString(" + ") { "B$it" }.ifEmpty { "none" }
    }
}

object NrBandMask {
    const val ALL_HEX = "7FFFFFFFFFFFFFFFFFFFFFFF"
    val COMMON_NR_BANDS = setOf(1, 3, 5, 7, 8, 20, 28, 38, 40, 41, 77, 78, 79)

    fun parse(hex: String): Set<Int>? {
        val t = hex.trim().trim('"').removePrefix("0x").removePrefix("0X").takeIf { it.isNotEmpty() } ?: return null
        if (!t.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        val out = LinkedHashSet<Int>()
        for (i in t.indices) {
            val nibble = t[t.length - 1 - i].digitToInt(16)
            for (bit in 0..3) {
                if ((nibble and (1 shl bit)) != 0) {
                    val band = i * 4 + bit + 1
                    if (band in 1..256) out += band
                }
            }
        }
        return out
    }

    fun hex(bands: Collection<Int>): String {
        val valid = bands.filter { it in 1..256 }
        if (valid.isEmpty()) return "0"
        val maxBit = valid.max() - 1
        val nibbles = IntArray(maxBit / 4 + 1)
        for (b in valid) {
            val bit = b - 1
            nibbles[bit / 4] = nibbles[bit / 4] or (1 shl (bit % 4))
        }
        return buildString(nibbles.size) {
            for (i in nibbles.indices.reversed()) {
                append(nibbles[i].toString(16).uppercase())
            }
        }.trimStart('0').ifEmpty { "0" }
    }

    fun isAll(bands: Set<Int>?, supported: Set<Int>): Boolean {
        if (bands == null) return false
        if (supported.isNotEmpty() && bands.containsAll(supported)) return true
        return bands.size >= 32
    }

    fun describe(bands: Set<Int>?, supported: Set<Int>): String = when {
        bands == null -> "?"
        isAll(bands, supported) -> "All 5G bands"
        else -> {
            val shown = if (supported.isNotEmpty()) bands.intersect(supported) else bands
            shown.sorted().joinToString(" + ") { "n$it" }.ifEmpty { "none" }
        }
    }
}
