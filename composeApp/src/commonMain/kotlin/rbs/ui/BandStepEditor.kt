package rbs.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rbs.at.BandMask
import rbs.at.NrBandMask
import rbs.model.NetMode
import rbs.router.RouterOps
import rbs.router.UiState
import rbs.router.ZltHttpCodec
import rbs.schedule.BandStep

@Composable
fun BandStepEditor(state: UiState, step: BandStep, onChange: (BandStep) -> Unit, modifier: Modifier = Modifier) {
    val supMask = state.supportedMask.takeIf { it != 0uL } ?: ZltHttpCodec.DEFAULT_BANDS
    val lteBands = BandMask.bands(supMask)
    val selected = step.lte?.let { m -> if (BandMask.isAll(m, supMask)) lteBands.toSet() else BandMask.effective(m, supMask).toSet() }
    fun setLte(bands: Set<Int>?) {
        onChange(step.copy(lte = bands?.let { if (it.size == lteBands.size) BandMask.ALL else BandMask.mask(it) }))
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.settings.presets.isNotEmpty()) {
            Eyebrow("Presets")
            ChoiceRow(
                state.settings.presets,
                { RouterOps.presetLabel(it, supMask) },
                { step.lte != null && RouterOps.sameLock(step.lte, it, supMask) },
                { onChange(step.copy(lte = it)) },
                minWidth = 64.dp,
            )
        }
        Row {
            Eyebrow("LTE bands", Modifier.weight(1f))
            Eyebrow(
                when {
                    selected == null -> "keep current"
                    selected.isEmpty() -> "none"
                    else -> "${selected.size} selected"
                },
                color = if (selected?.isEmpty() == true) Palette.Alert else Palette.Ink3,
            )
        }
        ChoiceRow(
            lteBands,
            { "B$it" },
            { selected?.contains(it) == true },
            { b ->
                val cur = selected.orEmpty()
                setLte(if (b in cur) cur - b else cur + b)
            },
            minWidth = 48.dp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            QuietButton("All", { setLte(lteBands.toSet()) }, Modifier.weight(1f), compact = true)
            QuietButton("Clear", { setLte(emptySet()) }, Modifier.weight(1f), compact = true)
            QuietButton("Keep", { setLte(null) }, Modifier.weight(1f), selected = step.lte == null, compact = true)
        }

        if (state.capabilities.canLockNrBands) {
            val nrBands = state.supported?.nrBands?.takeIf { it.isNotEmpty() }?.sorted() ?: NrBandMask.COMMON_NR_BANDS.sorted()
            Row {
                Eyebrow("5G NR bands", Modifier.weight(1f))
                Eyebrow(step.nr?.takeIf { it.isNotEmpty() }?.let { "${it.size} selected" } ?: "keep current")
            }
            ChoiceRow(
                nrBands, { "n$it" }, { step.nr?.contains(it) == true },
                { b ->
                    val cur = step.nr.orEmpty()
                    onChange(step.copy(nr = (if (b in cur) cur - b else cur + b).takeIf { it.isNotEmpty() }))
                },
                minWidth = 48.dp,
            )
        }

        if (state.capabilities.canSetMode) {
            Eyebrow("Network mode")
            val modes = listOf<NetMode?>(null) + NetMode.entries.filter { m -> state.supported?.modes?.contains(m.code) ?: (m != NetMode.NR) }
            ChoiceRow(modes, { it?.label?.removeSuffix(" only") ?: "Keep" }, { step.mode == it }, { onChange(step.copy(mode = it)) }, minWidth = 56.dp)
        }
        if (step.isEmpty) Body("Choose bands or a mode for this step.", size = 12.sp, color = Palette.Alert)
    }
}
