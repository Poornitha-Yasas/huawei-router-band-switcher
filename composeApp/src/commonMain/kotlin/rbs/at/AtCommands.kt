package rbs.at

import rbs.model.NetMode

object AtCommands {
    val POLL = listOf("AT^HCSQ?", "AT^HFREQINFO?", "AT^CECELLID?", "AT^SYSINFOEX", "AT^LCACELL?", "AT^CERSSI?")
    val SLOW = listOf("AT+COPS?", "AT^SYSCFGEX?")
    val ONCE = listOf("AT^SYSCFGEX=?", "AT^LTECAT?", "AT+CGMM", "AT+CGMR")
    const val READ_CFG = "AT^SYSCFGEX?"
    const val SCAN = "AT^NETSCAN=20,-110,2"

    fun setLteBands(mask: ULong): String = "AT^SYSCFGEX=\"99\",40000000,2,4,${BandMask.hex(mask)},,"

    fun setMode(mode: NetMode): String = "AT^SYSCFGEX=\"${mode.code}\",40000000,2,4,40000000,,"

    const val NEIGHBOURS = "AT^MONNC"
    const val DETACH = "AT+COPS=2"
    const val ATTACH = "AT+COPS=0"

    enum class LockStyle(val probe: String) {
        LTE_FREQLOCK("AT^LTEFREQLOCK=?"),
        CELLLOCK("AT^CELLLOCK=?"),
        FREQLOCK("AT^FREQLOCK=?"),
    }

    const val NR_LOCK_PROBE = "AT^NRFREQLOCK=?"

    val LOCK_PROBES: List<String> = LockStyle.entries.map { it.probe } + NR_LOCK_PROBE + NEIGHBOURS

    fun lockLte(style: LockStyle, band: Int?, earfcn: Int, pci: Int): String = when (style) {
        LockStyle.LTE_FREQLOCK -> "AT^LTEFREQLOCK=2,${band ?: 0},$earfcn,$pci"
        LockStyle.CELLLOCK -> "AT^CELLLOCK=1,\"03\",1,\"$earfcn\",\"$pci\""
        LockStyle.FREQLOCK -> "AT^FREQLOCK=1,\"03\",\"$earfcn\""
    }

    fun unlockLte(style: LockStyle): String = when (style) {
        LockStyle.LTE_FREQLOCK -> "AT^LTEFREQLOCK=0"
        LockStyle.CELLLOCK -> "AT^CELLLOCK=0"
        LockStyle.FREQLOCK -> "AT^FREQLOCK=0"
    }

    fun lockNr(band: Int?, arfcn: Int, scs: Int?, pci: Int): String =
        "AT^NRFREQLOCK=2,${band ?: 0},$arfcn,${scsCode(scs)},$pci"

    const val UNLOCK_NR = "AT^NRFREQLOCK=0"

    private fun scsCode(scs: Int?): Int = when (scs) {
        15 -> 0
        60 -> 2
        120 -> 3
        else -> 1
    }
}
