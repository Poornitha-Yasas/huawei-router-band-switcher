package rbs.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rbs.at.BandMask
import rbs.at.NrBandMask
import rbs.model.LteBands
import rbs.model.NetMode
import rbs.model.NrBands
import rbs.router.RouterOps
import rbs.router.RouterRepository
import rbs.router.UiState

private fun maskFor(selected: Set<Int>, supported: List<Int>): ULong =
    if (supported.isNotEmpty() && selected == supported.toSet()) BandMask.ALL else BandMask.mask(selected)

private sealed interface Pending {
    data class Bands(val mask: ULong, val from: String, val to: String) : Pending
    data class NrBandsLock(val bands: Set<Int>, val from: String, val to: String) : Pending
    data class Mode(val mode: NetMode, val from: String) : Pending
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BandsScreen(state: UiState, repo: RouterRepository) {
    val supportedMask = state.supportedMask
    val supported = BandMask.bands(supportedMask)
    val currentMask = state.cfg?.lteMask
    val currentSet = currentMask?.let { m -> if (BandMask.isAll(m, supportedMask)) supported.toSet() else BandMask.effective(m, supportedMask).toSet() }.orEmpty()
    val currentMode = state.cfg?.mode
    val busy = state.busy != null

    var selected by remember(currentMask, supportedMask) { mutableStateOf(currentSet) }
    var mode by remember(currentMode) { mutableStateOf(currentMode) }
    var pending by remember { mutableStateOf<Pending?>(null) }
    val selMask = maskFor(selected, supported)
    val canApply = !busy && selected.isNotEmpty() && selected != currentSet && state.cfg != null

    Screen(
        bottom = if (supported.isEmpty()) null else ({
            Column(Modifier.weight(1f)) {
                Num("${selected.size} of ${supported.size}", 14.sp, medium = true)
                Eyebrow(if (selected == currentSet) "bands, unchanged" else "bands selected")
            }
            PrimaryButton(
                "Apply lock",
                { pending = Pending.Bands(selMask, BandMask.describe(currentMask, supportedMask), BandMask.describe(selMask, supportedMask)) },
                Modifier.widthIn(min = 112.dp, max = 160.dp),
                enabled = canApply,
            )
        }),
    ) {
        Eyebrow("Current lock")
        Display(BandMask.describe(currentMask, supportedMask), 28.sp, maxLines = 2)
        FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Num(currentMode?.label ?: state.cfg?.acqOrder ?: "--", 12.sp, color = Palette.Ink2)
            Num("Serving " + (state.snapshot?.freq?.let { "B${it.band}" } ?: "--"), 12.sp, color = Palette.Ink2)
            Num(currentMask?.let { "0x${BandMask.hex(it)}" } ?: "--", 12.sp, color = Palette.Ink3)
        }

        state.lastAction?.let { r ->
            Notice(
                r.message + if (r.success) ". Now ${BandMask.describe(currentMask, supportedMask)}." else "",
                r.success,
                Modifier.padding(top = 14.dp),
                repo::dismissAction,
            )
        }

        Section("LTE bands", trailing = "${selected.size} selected") {
            if (supported.isEmpty()) {
                Working()
                Eyebrow("Reading supported bands")
            } else {
                BoxWithConstraints {
                    val cols = if (maxWidth > 640.dp) 2 else 1
                    val per = (supported.size + cols - 1) / cols
                    Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                        supported.chunked(per).forEach { col ->
                            Column(Modifier.weight(1f)) {
                                col.forEachIndexed { i, b ->
                                    BandRow(
                                        band = b,
                                        selected = b in selected,
                                        serving = state.snapshot?.freq?.band == b,
                                        enabled = !busy,
                                        rule = i < col.size - 1,
                                        onClick = { selected = if (b in selected) selected - b else selected + b },
                                    )
                                }
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietButton("All", { selected = supported.toSet() }, Modifier.weight(1f), enabled = !busy)
                    QuietButton("None", { selected = emptySet() }, Modifier.weight(1f), enabled = !busy)
                    QuietButton("Undo", { selected = currentSet }, Modifier.weight(1f), enabled = !busy && selected != currentSet)
                }
                Body("Nothing changes on the router until you apply and confirm.", size = 13.sp, color = Palette.Ink3)
            }
        }

        Section("Quick presets", trailing = "${state.settings.presets.size} saved") {
            val presets = state.settings.presets
            Column {
                presets.forEach { m ->
                    ListRow(RouterOps.presetLabel(m, supportedMask), trailing = { TextAction("Remove", { repo.updatePresets(presets - m) }) })
                }
            }
            QuietButton(
                "Save selection as preset",
                { repo.updatePresets(presets + selMask) },
                Modifier.fillMaxWidth(),
                enabled = selected.isNotEmpty() && presets.none { RouterOps.sameLock(it, selMask, supportedMask) },
            )
            ListRow("Ask before switching", rule = false, trailing = { Toggle(state.settings.confirmQuick, repo::setConfirmQuick) })
            Body("Presets appear on the Signal tab, the Windows tray and widget, and the Android widget.", size = 13.sp, color = Palette.Ink3)
        }

        val nrSupported = state.supported?.nrBands.orEmpty().sorted()
        if (state.capabilities.canLockNrBands || nrSupported.isNotEmpty()) {
            val availNr = if (nrSupported.isNotEmpty()) nrSupported else NrBandMask.COMMON_NR_BANDS.sorted()
            val availNrSet = availNr.toSet()
            val curNr = state.cfg?.nrMask
            val curNrSet = curNr?.let { if (NrBandMask.isAll(it, availNrSet)) availNrSet else it.intersect(availNrSet) }.orEmpty()
            var selectedNr by remember(curNr, availNrSet) { mutableStateOf(curNrSet) }
            Section("5G NR bands · Beta", trailing = "${selectedNr.size} selected") {
                BoxWithConstraints {
                    val cols = if (maxWidth > 640.dp) 2 else 1
                    val per = (availNr.size + cols - 1) / cols
                    Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                        availNr.chunked(per).forEach { col ->
                            Column(Modifier.weight(1f)) {
                                col.forEachIndexed { i, b ->
                                    val info = NrBands.of(b)
                                    Column {
                                        Row(
                                            Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(enabled = !busy) {
                                                selectedNr = if (b in selectedNr) selectedNr - b else selectedNr + b
                                            },
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Num("n$b", 15.sp, Modifier.width(52.dp), medium = true)
                                            Column(Modifier.weight(1f)) {
                                                Body(listOf(info.label, info.duplex).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "5G NR" }, size = 13.sp, color = Palette.Ink2, maxLines = 1)
                                                if (state.snapshot?.nr?.band == b) Eyebrow("Serving now", color = Palette.Accent)
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            Checkbox(
                                                checked = b in selectedNr,
                                                onCheckedChange = { selectedNr = if (b in selectedNr) selectedNr - b else selectedNr + b },
                                                enabled = !busy,
                                                colors = CheckboxDefaults.colors(
                                                    checkedColor = Palette.Accent,
                                                    uncheckedColor = Palette.Ink3,
                                                    checkmarkColor = Palette.OnAccent,
                                                ),
                                            )
                                        }
                                        if (i < col.size - 1) Hairline()
                                    }
                                }
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietButton("All", { selectedNr = availNrSet }, Modifier.weight(1f), enabled = !busy)
                    QuietButton("None", { selectedNr = emptySet() }, Modifier.weight(1f), enabled = !busy)
                    QuietButton("Undo", { selectedNr = curNrSet }, Modifier.weight(1f), enabled = !busy && selectedNr != curNrSet)
                }
                QuietButton(
                    "Apply 5G NR lock",
                    {
                        val toBands = if (selectedNr == availNrSet) availNrSet else selectedNr
                        pending = Pending.NrBandsLock(
                            toBands,
                            NrBandMask.describe(curNr, availNrSet),
                            NrBandMask.describe(toBands, availNrSet),
                        )
                    },
                    Modifier.fillMaxWidth(),
                    enabled = !busy && selectedNr.isNotEmpty() && selectedNr != curNrSet,
                )
            }
        }

        Section("Network mode", trailing = currentMode?.label) {
            val modes = NetMode.entries.filter { m -> state.supported?.modes?.contains(m.code) ?: (m != NetMode.NR) }
            ChoiceRow(modes, { it.label.removeSuffix(" only") }, { mode == it }, { mode = it }, enabled = !busy && state.capabilities.canSetMode)
            QuietButton(
                "Apply mode",
                { mode?.let { pending = Pending.Mode(it, currentMode?.label ?: "?") } },
                Modifier.fillMaxWidth(),
                enabled = !busy && state.capabilities.canSetMode && mode != null && mode != currentMode && state.cfg != null,
            )
            if (!state.capabilities.canSetMode) {
                Body("Network mode switching is not supported by this router backend.", size = 12.sp, color = Palette.Ink3)
            }
        }

        CellScanSection(state, repo)
    }

    when (val p = pending) {
        is Pending.Bands -> ConfirmSheet(
            title = "Switch LTE bands?",
            body = "${p.from} to ${p.to}. The router drops the mobile connection for a few seconds while it re-registers. " +
                "If the new bands have no coverage, the internet stays down until you change it back. The app keeps working over LAN.",
            command = repo.previewBandSwitch(p.mask),
            confirm = "Switch",
            onConfirm = {
                pending = null
                repo.applyBands(p.mask)
            },
            onDismiss = { pending = null },
        )
        is Pending.NrBandsLock -> ConfirmSheet(
            title = "Switch 5G NR bands? (Beta)",
            body = "${p.from} to ${p.to}. Experimental 5G NR band locking may vary by E6888/CPE firmware.",
            command = repo.previewNrBandSwitch(p.bands),
            confirm = "Switch",
            onConfirm = {
                pending = null
                repo.applyNrBands(p.bands)
            },
            onDismiss = { pending = null },
        )
        is Pending.Mode -> ConfirmSheet(
            title = "Change network mode?",
            body = "${p.from} to ${p.mode.label}. The router drops the mobile connection for a few seconds while it re-registers.",
            command = repo.previewModeSwitch(p.mode),
            confirm = "Change",
            onConfirm = {
                pending = null
                repo.applyMode(p.mode)
            },
            onDismiss = { pending = null },
        )
        null -> {}
    }
}

@Composable
private fun BandRow(band: Int, selected: Boolean, serving: Boolean, enabled: Boolean, rule: Boolean, onClick: () -> Unit) {
    val info = LteBands.of(band)
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(enabled = enabled, onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Num("B$band", 15.sp, Modifier.width(52.dp), medium = true)
            Column(Modifier.weight(1f)) {
                Body(listOf(info.label, info.duplex).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "LTE" }, size = 13.sp, color = Palette.Ink2, maxLines = 1)
                if (serving) Eyebrow("Serving now", color = Palette.Accent)
            }
            Spacer(Modifier.width(8.dp))
            Checkbox(
                checked = selected,
                onCheckedChange = { onClick() },
                enabled = enabled,
                colors = CheckboxDefaults.colors(
                    checkedColor = Palette.Accent,
                    uncheckedColor = Palette.Ink3,
                    checkmarkColor = Palette.OnAccent,
                ),
            )
        }
        if (rule) Hairline()
    }
}
