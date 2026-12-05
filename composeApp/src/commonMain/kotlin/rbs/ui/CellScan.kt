package rbs.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rbs.model.ScanCell
import rbs.router.Busy
import rbs.router.Conn
import rbs.router.RouterRepository
import rbs.router.UiState

@Composable
fun CellScanSection(state: UiState, repo: RouterRepository) {
    var confirm by remember { mutableStateOf(false) }
    val scanning = state.busy == Busy.SCANNING
    val cells = state.scan

    val canScan = state.capabilities.canScanCells
    Section("Nearby cells", trailing = if (scanning) "scanning" else cells?.let { "${it.size} found" } ?: state.scanStatus) {
        Body(
            if (canScan) {
                "Lists every LTE cell the modem can hear. While the scan runs, up to about 90 seconds, the data link can stall or drop."
            } else {
                "Nearby cell scan is only supported on Huawei ADB routers and is unavailable on ${state.capabilities.backendLabel.ifEmpty { "this backend" }}."
            },
            size = 13.sp,
            color = Palette.Ink3,
        )
        if (scanning) Working()
        QuietButton(
            if (scanning) "Scanning, up to 90 s" else "Scan for cells",
            { confirm = true },
            Modifier.fillMaxWidth(),
            enabled = canScan && state.busy == null && state.conn == Conn.Online,
        )
        if (!cells.isNullOrEmpty()) {
            Column {
                ScanRow(listOf("Band", "EARFCN", "PCI", "RSRP", "PLMN", "TAC"), header = true)
                Hairline()
                cells.sortedByDescending { it.rsrp ?: -200 }.forEach { c ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        ScanRow(cellColumns(c))
                        Num(c.raw, 11.sp, color = Palette.Ink3, maxLines = 2)
                    }
                    Hairline()
                }
            }
        }
    }

    if (confirm) {
        ConfirmSheet(
            title = "Start a cell scan?",
            body = "The internet connection may stall for up to about 90 seconds while the modem scans.",
            command = repo.previewScan(),
            confirm = "Scan",
            onConfirm = {
                confirm = false
                repo.scan()
            },
            onDismiss = { confirm = false },
        )
    }
}

private fun cellColumns(c: ScanCell) = listOf(
    c.band?.let { "B$it" } ?: "?",
    c.earfcn?.toString() ?: "?",
    c.pci?.toString() ?: "?",
    c.rsrp?.toString() ?: "?",
    c.plmn ?: "?",
    c.tac ?: "?",
)

@Composable
private fun ScanRow(cols: List<String>, header: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = if (header) 8.dp else 0.dp)) {
        cols.forEachIndexed { i, s ->
            val m = Modifier.weight(1f)
            if (header) Eyebrow(s, m) else Num(s, 13.sp, m, medium = i == 0)
        }
    }
}
