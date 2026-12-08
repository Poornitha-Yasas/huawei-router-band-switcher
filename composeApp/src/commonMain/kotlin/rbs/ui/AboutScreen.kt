package rbs.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.sp
import rbs.router.UiState

@Composable
fun AboutScreen(state: UiState) {
    Screen {
        Eyebrow("About")
        Display("Router Band Switcher", 22.sp)
        Body("Watch your 4G/5G signal, choose bands, and lock to the tower that works best for you.", size = 14.sp)
        Section("Your router") {
            ListRow("Model", state.status.model ?: "--")
            ListRow("Firmware", state.status.firmware ?: "--")
            ListRow("Connection", state.capabilities.backendLabel.ifEmpty { "--" } + if (state.capabilities.isBeta) " (Beta)" else "")
            ListRow("Tower lock", when {
                state.capabilities.canLockCell -> "Supported"
                state.capabilities.canLockBands -> "By band only"
                else -> "Not supported"
            }, rule = false)
        }
        Section("How signal is rated") {
            Body(
                "The overall rating mixes strength (RSRP) and quality (SINR). Quality counts more because it decides speed. RSRP sits about 30 dB below RSSI on a wide channel, so a strong RSSI with a middling RSRP is normal.",
                size = 13.sp,
            )
            ListRow("Strength", "Excellent ≥ −85 · Good ≥ −95 · Fair ≥ −105 dBm")
            ListRow("Quality", "Excellent ≥ 15 · Good ≥ 8 · Fair ≥ 0 dB", rule = false)
        }
        Section("Tower locations") {
            Body(
                "Distances come from the router's timing advance when it reports one, otherwise from signal strength (shown with ≈). If you turn on tower lookup in Setup, cell IDs are sent to the service you pick. beaconDB data is public domain. OpenCellID data is CC BY-SA 4.0, © OpenCellID contributors.",
                size = 13.sp,
            )
        }
    }
}
