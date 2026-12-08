package rbs.router

import rbs.model.CellTarget
import rbs.model.NetMode
import rbs.model.ScanCell

enum class ConnectionMode(val label: String, val isBeta: Boolean = false) {
    AUTO("Auto"),
    HUAWEI_ADB("ADB (AT)"),
    TELNET_AT("Telnet (AT)", isBeta = true),
    HUAWEI_HTTP("Huawei Web", isBeta = true),
    ZLT_HTTP("ZLT Web", isBeta = true),
    HUAWEI_CPE_HTTP("Huawei B2368", isBeta = true),
    ZTE_HTTP("ZTE Web", isBeta = true),
}

data class AccessResult(val opened: Boolean, val message: String, val via: String? = null)

data class RouterCapabilities(
    val canLockBands: Boolean = true,
    val canLockNrBands: Boolean = false,
    val canSetMode: Boolean = true,
    val canScanCells: Boolean = true,
    val canScanNeighbours: Boolean = false,
    val canLockCell: Boolean = false,
    val canLockNrCell: Boolean = false,
    val lockNeedsReboot: Boolean = false,
    val isBeta: Boolean = false,
    val backendLabel: String = "",
    val detail: String = "",
    val canEnableAccess: Boolean = false,
)

interface RouterBackend {
    val capabilities: RouterCapabilities
    suspend fun readOnce(prev: RouterStatus): RouterStatus
    suspend fun poll(prev: RouterStatus, includeSlow: Boolean): RouterStatus
    suspend fun setLteBands(mask: ULong, prev: RouterStatus): Pair<ActionResult, RouterStatus>
    suspend fun setNrBands(bands: Set<Int>, prev: RouterStatus): Pair<ActionResult, RouterStatus> =
        ActionResult(false, "5G NR band locking is not supported on this router") to prev
    suspend fun setMode(mode: NetMode, prev: RouterStatus): Pair<ActionResult, RouterStatus>
    suspend fun scanCells(): Pair<List<ScanCell>, String>
    fun previewBandSwitch(mask: ULong): String
    fun previewNrBandSwitch(bands: Set<Int>): String = "Set 5G NR bands (${bands.sorted().joinToString("+") { "n$it" }})"
    fun previewModeSwitch(mode: NetMode): String
    fun previewScan(): String
    suspend fun lockCell(target: CellTarget, prev: RouterStatus): Pair<ActionResult, RouterStatus> =
        ActionResult(false, "This router can't lock to a single tower") to prev
    suspend fun unlockCell(prev: RouterStatus): Pair<ActionResult, RouterStatus> =
        ActionResult(false, "This router can't lock to a single tower") to prev
    fun previewCellLock(target: CellTarget): String =
        "Lock to ${if (target.rat == rbs.model.Rat.NR) "5G" else "4G"} cell PCI ${target.pci} on channel ${target.arfcn}"
    suspend fun enableAdvancedAccess(prev: RouterStatus, onStep: (String) -> Unit): AccessResult =
        AccessResult(false, "Not available for this model")
    suspend fun disableAdvancedAccess(): ActionResult = ActionResult(false, "Not available for this model")
    fun diagnostics(): String = capabilities.let { "${it.backendLabel} ${it.detail}".trim() }
    fun close()
}
