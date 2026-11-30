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
}
