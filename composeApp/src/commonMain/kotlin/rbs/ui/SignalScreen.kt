package rbs.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rbs.model.LteBands
import rbs.model.NrBands
import rbs.router.RouterOps
import rbs.router.UiState

@Composable
fun SignalScreen(state: UiState, onQuick: (ULong) -> Unit, onDismissAction: () -> Unit, towerLine: String? = null) {
    if (state.settings.simpleView) {
        SimpleSignalScreen(state, onQuick, onDismissAction, towerLine)
        return
    }
    val snap = state.snapshot
    val sig = snap?.signal
    val freq = snap?.freq
    val cell = snap?.cell
    val sys = snap?.sys
    val radio = snap?.radio

    Screen(bottom = if (state.settings.presets.isEmpty()) null else ({ QuickSwitchBar(state, onQuick) })) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Eyebrow(
                    listOfNotNull(
                        sys?.subModeName?.takeIf { it.isNotEmpty() } ?: sig?.rat,
                        state.operator?.plmn,
                        state.lteCat?.let { "Cat $it" },
                    ).joinToString(" · ").ifEmpty { "Reading the modem" },
                )
                towerLine?.let { Num(it, 12.sp, color = Palette.Ink2) }
                Display(
                    when {
                        freq != null && snap.nr?.band != null -> {
                            val b = LteBands.of(freq.band)
                            "B${freq.band} + n${snap.nr.band}" + if (b.label.isNotEmpty()) "  ${b.label}" else ""
                        }
                        freq != null -> {
                            val b = LteBands.of(freq.band)
                            "Band ${freq.band}" + if (b.label.isNotEmpty()) "  ${b.label}" else ""
                        }
                        snap?.nr?.band != null -> {
                            val n = NrBands.of(snap.nr.band)
                            "5G n${snap.nr.band}" + if (n.label.isNotEmpty()) "  ${n.label}" else ""
                        }
                        else -> "No band yet"
                    },
                    19.sp,
                    maxLines = 2,
                )
            }
            Column(Modifier.padding(start = 8.dp).widthIn(max = 140.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                state.cfg?.lteMask?.let { Chip("Lock " + RouterOps.presetLabel(it, state.supportedMask)) }
                if (sys != null && !sys.hasService) Chip("No service", accent = true)
            }
        }

        BoxWithConstraints(Modifier.padding(top = 12.dp)) {
        val hero = (maxWidth.value * 0.22f).coerceAtMost(84f).sp
        Row(verticalAlignment = Alignment.Bottom) {
            Display(sig?.rsrp?.toString() ?: "--", hero, color = if (sig?.rsrp == null) Palette.Ink3 else Palette.Ink)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f, fill = false).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val rating = Quality.overall(sig, state.snapshot?.nr)
                Num("Signal · dBm", 12.sp, color = Palette.Ink3)
                Display(rating?.level?.label ?: "Waiting", 17.sp)
                rating?.breakdown?.takeIf { it.isNotEmpty() }?.let { Num(it, 11.sp, color = Palette.Ink3) }
            }
        }
        }
        Meter(sig?.rsrp?.let(Quality::rsrpFraction) ?: 0f, Modifier.padding(top = 4.dp))
        Scale(
            sig?.rsrp?.toDouble(), -130.0, -60.0,
            listOf(-130.0, -120.0, -110.0, -100.0, -90.0, -80.0, -70.0, -60.0),
            Modifier.padding(top = 6.dp),
        )

        Row(Modifier.fillMaxWidth().padding(top = 16.dp).height(IntrinsicSize.Min)) {
            Metric("SINR", "dB", sig?.sinr?.f1(), sig?.sinr?.let(Quality::sinr), sig?.sinr?.let(Quality::sinrFraction) ?: 0f, Modifier.weight(1f))
            VHairline()
            Metric("RSRQ", "dB", sig?.rsrq?.f1(), sig?.rsrq?.let(Quality::rsrq), sig?.rsrq?.let(Quality::rsrqFraction) ?: 0f, Modifier.weight(1f).padding(start = 10.dp))
            VHairline()
            Metric("RSSI", "dBm", sig?.rssi?.toString(), sig?.rssi?.let(Quality::rssi), sig?.rssi?.let(Quality::rssiFraction) ?: 0f, Modifier.weight(1f).padding(start = 10.dp))
        }

        state.lastAction?.let { r ->
            Notice(r.message, r.success, Modifier.padding(top = 16.dp), onDismissAction)
        }

        BoxWithConstraints {
            val wide = maxWidth > 700.dp
            val rsrp = @Composable { m: Modifier ->
                Section("RSRP, last 5 min", m, sig?.rsrp?.let { "$it dBm" }) {
                    Sparkline(state.history.map { it.rsrp?.toDouble() }, -125.0, -65.0, listOf(-80.0, -100.0, -120.0))
                }
            }
            val sinr = @Composable { m: Modifier ->
                Section("SINR, last 5 min", m, sig?.sinr?.let { "${it.f1()} dB" }) {
                    Sparkline(state.history.map { it.sinr }, -5.0, 30.0, listOf(0.0, 13.0, 20.0))
                }
            }
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                    rsrp(Modifier.weight(1f))
                    sinr(Modifier.weight(1f))
                }
            } else {
                Column {
                    rsrp(Modifier)
                    sinr(Modifier)
                }
            }
        }

        Section("Radio", trailing = radio?.rank?.let { if (it > 1) "MIMO ${it}x$it" else "SISO" }) {
            val rx = { list: List<Int> -> list.mapIndexed { i, v -> "R$i $v" }.joinToString("  ").ifEmpty { "--" } }
            Rows(
                listOf(
                    "MIMO rank (RI)" to (radio?.rank?.let { if (it > 1) "$it layers" else "1 layer" } ?: "--"),
                    "CQI" to (listOfNotNull(radio?.cqi0, radio?.cqi1).joinToString(" / ").ifEmpty { "--" }),
                    "Rx antennas" to (radio?.antennas?.toString() ?: "--"),
                    "RSRP per antenna" to rx(radio?.rsrpRx.orEmpty()),
                    "SINR per antenna" to rx(radio?.sinrRx.orEmpty()),
                    "Service" to (sys?.let { if (it.hasService) "In service" else "No service" } ?: "--"),
                    "Roaming" to (sys?.let { if (it.roam == 1) "Yes" else "No" } ?: "--"),
                    "LTE category" to (state.lteCat?.let { "Cat $it" } ?: "--"),
                ),
            )
        }

        snap?.nr?.let { nr ->
            Section("5G NR · Beta", trailing = nr.band?.let { "n$it" }) {
                Rows(
                    listOf(
                        "NR RSRP" to (nr.rsrp?.let { "$it dBm" } ?: "--"),
                        "NR SINR" to (nr.sinr?.let { "${it.f1()} dB" } ?: "--"),
                        "NR RSRQ" to (nr.rsrq?.let { "${it.f1()} dB" } ?: "--"),
                        "NR ARFCN" to (nr.arfcn?.toString() ?: "--"),
                        "NR bandwidth" to (nr.dlBwMhz?.let { "${it.compact()} MHz" } ?: "--"),
                        "NR PCI" to (nr.pci?.toString() ?: "--"),
                    ),
                )
            }
        }

        Section("Cell", trailing = cell?.pci?.let { "PCI $it" }) {
            Rows(
                listOf(
                    "DL EARFCN" to (freq?.dlEarfcn?.toString() ?: "--"),
                    "UL EARFCN" to (freq?.ulEarfcn?.toString() ?: "--"),
                    "DL frequency" to (freq?.let { "${it.dlMhz.f1()} MHz" } ?: "--"),
                    "UL frequency" to (freq?.let { "${it.ulMhz.f1()} MHz" } ?: "--"),
                    "Bandwidth" to (freq?.let { "${it.dlBwMhz.compact()}/${it.ulBwMhz.compact()} MHz" } ?: "--"),
                    "Physical cell ID" to (cell?.pci?.toString() ?: "--"),
                    "eNB / cell" to (cell?.let { "${it.enb} / ${it.sector}" } ?: "--"),
                    "Cell identity" to (cell?.ci?.toString() ?: "--"),
                    "Tracking area" to (cell?.tac?.toString() ?: "--"),
                    "PLMN" to (cell?.plmn ?: state.operator?.plmn ?: "--"),
                    "Carrier aggregation" to caText(state),
                ),
            )
        }
    }
}

@Composable
private fun SimpleSignalScreen(state: UiState, onQuick: (ULong) -> Unit, onDismissAction: () -> Unit, towerLine: String?) {
    val snap = state.snapshot
    val sig = snap?.signal
    val freq = snap?.freq
    val service = snap?.sys?.hasService
    Screen(bottom = if (state.settings.presets.isEmpty()) null else ({ QuickSwitchBar(state, onQuick) })) {
        Eyebrow(if (service == false) "Mobile service unavailable" else "Your mobile connection")
        towerLine?.let { Num(it, 12.sp, color = Palette.Ink2) }
        Display(
            freq?.let { f -> "Band ${f.band}" + LteBands.of(f.band).label.takeIf { it.isNotEmpty() }?.let { " · $it MHz" }.orEmpty() } ?: "Finding a band…",
            22.sp,
            maxLines = 2,
        )
        val rating = Quality.overall(sig, snap?.nr)
        Section("Overall") {
            Display(rating?.level?.label ?: "Waiting", 30.sp)
            Body("Based on both strength and quality below. Quality counts more because it decides your speed.", size = 13.sp, color = Palette.Ink3)
        }
        Section("Signal strength", trailing = sig?.rsrp?.let { "$it dBm" }) {
            Display(sig?.rsrp?.let { Quality.strength(it).label } ?: "Waiting", 26.sp)
            Meter(sig?.rsrp?.let(Quality::rsrpFraction) ?: 0f, Modifier.padding(top = 8.dp))
            Body("How strong the signal is. Less negative is better: −80 is stronger than −110.", size = 13.sp, color = Palette.Ink3)
        }
        Section("Connection quality", trailing = sig?.sinr?.let { "${it.f1()} dB" }) {
            Display(sig?.sinr?.let(Quality::clarity)?.label ?: "Waiting", 26.sp)
            Meter(sig?.sinr?.let(Quality::sinrFraction) ?: 0f, Modifier.padding(top = 8.dp))
            Body("How clean the signal is. Higher is better and usually means a faster, steadier connection.", size = 13.sp, color = Palette.Ink3)
        }
        Section("What to do") {
            Body("If either result is Poor, try a different saved band below or move the router a little, then wait a few seconds for the readings to settle.")
            Body("A band is simply a radio channel. Different bands can be faster or less busy at different times.", size = 13.sp, color = Palette.Ink3)
        }
        state.lastAction?.let { r -> Notice(r.message, r.success, Modifier.padding(top = 16.dp), onDismissAction) }
    }
}

@Composable
fun Rows(items: List<Pair<String, String>>) {
    BoxWithConstraints {
        if (maxWidth > 640.dp) {
            val half = (items.size + 1) / 2
            Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                listOf(items.take(half), items.drop(half)).forEach { col ->
                    Column(Modifier.weight(1f)) {
                        col.forEachIndexed { i, (k, v) -> ListRow(k, v, rule = i < col.size - 1) }
                    }
                }
            }
        } else {
            Column { items.forEachIndexed { i, (k, v) -> ListRow(k, v, rule = i < items.size - 1) } }
        }
    }
}

@Composable
private fun Metric(label: String, unit: String, value: String?, level: Level?, fraction: Float, modifier: Modifier) {
    Column(modifier.padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Eyebrow(label, Modifier.weight(1f, fill = false), color = Palette.Ink2)
            Spacer(Modifier.width(4.dp))
            Num(unit, 11.sp, color = Palette.Ink3)
        }
        Num(value ?: "--", 21.sp, color = if (value == null) Palette.Ink3 else Palette.Ink)
        Meter(fraction, height = 2.dp)
        Eyebrow(level?.label ?: "--", color = if (level == Level.POOR) Palette.Alert else Palette.Ink3)
    }
}

private fun caText(state: UiState): String {
    val ca = state.snapshot?.ca ?: return "--"
    val active = ca.filter { it.index > 0 && it.dl == 1 && it.active == 1 }
    return if (active.isEmpty()) "Off" else "${active.size} SCell"
}
