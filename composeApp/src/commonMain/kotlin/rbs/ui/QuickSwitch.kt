package rbs.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import rbs.at.BandMask
import rbs.router.Conn
import rbs.router.RouterOps
import rbs.router.UiState

fun quickEnabled(state: UiState): Boolean = state.busy == null && state.cfg != null && state.conn == Conn.Online

@Composable
private fun PresetButton(state: UiState, mask: ULong, onPick: (ULong) -> Unit, modifier: Modifier) {
    val active = RouterOps.sameLock(state.cfg?.lteMask, mask, state.supportedMask)
    QuietButton(
        RouterOps.presetLabel(mask, state.supportedMask),
        { if (!active) onPick(mask) },
        modifier,
        enabled = active || quickEnabled(state),
        selected = active,
        compact = true,
    )
}

@Composable
fun RowScope.QuickSwitchBar(state: UiState, onPick: (ULong) -> Unit) {
    val presets = state.settings.presets
    if (presets.size <= 6) {
        presets.forEach { m -> PresetButton(state, m, onPick, Modifier.weight(1f)) }
    } else {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            presets.forEach { m -> PresetButton(state, m, onPick, Modifier.widthIn(min = 56.dp)) }
        }
    }
}

@Composable
fun QuickConfirmDialog(
    state: UiState,
    mask: ULong,
    command: String = RouterOps.previewBandSwitch(state.settings.mode, mask),
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sup = state.supportedMask
    ConfirmSheet(
        title = "Lock to ${RouterOps.presetLabel(mask, sup)}?",
        body = "${BandMask.describe(state.cfg?.lteMask, sup)} to ${BandMask.describe(mask, sup)}. " +
            "The router drops the mobile connection for a few seconds while it re-registers.",
        command = command,
        confirm = "Switch",
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
