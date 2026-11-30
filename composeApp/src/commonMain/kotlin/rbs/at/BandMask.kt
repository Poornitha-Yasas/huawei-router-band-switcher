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
