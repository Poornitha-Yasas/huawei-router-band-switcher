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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rbs.router.RouterRepository
import rbs.router.UiState

@Composable
fun AimScreen(state: UiState, repo: RouterRepository) {
    DisposableEffect(Unit) {
        repo.setFast(true)
        onDispose { repo.setFast(false) }
    }
    val sig = state.snapshot?.signal
    val rsrp = sig?.rsrp
    val sinr = sig?.sinr
    val band = state.snapshot?.freq?.band
    var best by remember(band) { mutableStateOf<Int?>(null) }
    var bestSinr by remember(band) { mutableStateOf<Double?>(null) }
    LaunchedEffect(rsrp, sinr) {
        if (rsrp != null && (best == null || rsrp > best!!)) {
            best = rsrp
            bestSinr = sinr
        }
    }
    val delta = if (rsrp != null && best != null) rsrp - best!! else null

    Screen(
        bottom = {
            Column(Modifier.weight(1f)) {
                Eyebrow("Best this session")
                Num(
                    best?.let { b -> "$b dBm" + (bestSinr?.let { "  ·  SINR ${it.f1()} dB" } ?: "") } ?: "--",
                    14.sp,
                    medium = true,
                )
            }
            QuietButton("Reset", { best = null; bestSinr = null }, Modifier.widthIn(min = 88.dp), enabled = best != null)
        },
    ) {
        Eyebrow(band?.let { "Band $it  ·  refreshing about every 0.7 s" } ?: "Waiting for signal")
        BoxWithConstraints(Modifier.padding(top = 8.dp)) {
        val hero = (maxWidth.value * 0.25f).coerceAtMost(104f).sp
        Row(verticalAlignment = Alignment.Bottom) {
            Display(rsrp?.toString() ?: "--", hero, color = if (rsrp == null) Palette.Ink3 else Palette.Ink)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f, fill = false).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Num("dBm RSRP", 13.sp, color = Palette.Ink3)
                Display(
                    when {
                        delta == null -> "--"
                        delta >= 0 -> "At best"
                        else -> "$delta from best"
                    },
                    17.sp,
                    color = if (delta != null && delta >= 0) Palette.Accent else Palette.Ink,
                )
            }
        }
        }
        Meter(rsrp?.let(Quality::rsrpFraction) ?: 0f, height = 8.dp)
        Scale(
            rsrp?.toDouble(), -130.0, -60.0,
            listOf(-130.0, -120.0, -110.0, -100.0, -90.0, -80.0, -70.0, -60.0),
            Modifier.padding(top = 6.dp),
            best = best?.toDouble(),
        )

        Row(Modifier.fillMaxWidth().padding(top = 18.dp).height(IntrinsicSize.Min)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Eyebrow("SINR dB", color = Palette.Ink2)
                Num(sinr?.f1() ?: "--", 28.sp, color = if (sinr == null) Palette.Ink3 else Palette.Ink)
                Eyebrow(sinr?.let { Quality.sinr(it).label } ?: "--")
            }
            VHairline()
            Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Eyebrow("RSRQ dB", color = Palette.Ink2)
                Num(sig?.rsrq?.f1() ?: "--", 28.sp, color = if (sig?.rsrq == null) Palette.Ink3 else Palette.Ink)
                Eyebrow(sig?.rsrq?.let { Quality.rsrq(it).label } ?: "--")
            }
        }

        Section("Trend", trailing = "${state.history.size} readings") {
            Sparkline(state.history.map { it.rsrp?.toDouble() }, -125.0, -65.0, listOf(-80.0, -100.0, -120.0))
        }

        Section("How to aim") {
            Body("Turn or move the router a little at a time and hold each position for a few seconds. The green line on the scale marks your best reading. SINR matters as much as RSRP: a slightly weaker but cleaner signal is often faster.")
        }
    }
}
