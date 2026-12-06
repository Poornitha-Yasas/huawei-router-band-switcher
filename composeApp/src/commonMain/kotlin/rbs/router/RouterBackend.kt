package rbs.router

import rbs.model.NetMode
import rbs.model.ScanCell

enum class ConnectionMode(val label: String, val isBeta: Boolean = false) {
    AUTO("Auto"),
    HUAWEI_ADB("Huawei ADB"),
    HUAWEI_HTTP("Huawei Web", isBeta = true),
    ZLT_HTTP("ZLT Web", isBeta = true),
    HUAWEI_CPE_HTTP("Huawei B2368", isBeta = true),
    ZTE_HTTP("ZTE Web", isBeta = true),
}

data class RouterCapabilities(
    val canLockBands: Boolean = true,
    val canLockNrBands: Boolean = false,
    val canSetMode: Boolean = true,
    val canScanCells: Boolean = true,
    val isBeta: Boolean = false,
    val backendLabel: String = "",
    val detail: String = "",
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
    fun diagnostics(): String = capabilities.let { "${it.backendLabel} ${it.detail}".trim() }
    fun close()
}
