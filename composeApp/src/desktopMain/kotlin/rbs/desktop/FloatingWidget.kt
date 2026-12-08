package rbs.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rbs.model.LteBands
import rbs.router.Busy
import rbs.router.Conn
import rbs.router.RouterOps
import rbs.router.UiState
import rbs.ui.Display
import rbs.ui.Eyebrow
import rbs.ui.Meter
import rbs.ui.Num
import rbs.ui.Palette
import rbs.ui.Quality
import rbs.ui.Status
import rbs.ui.StatusDot
import rbs.ui.VHairline
import rbs.ui.f1
import rbs.ui.quickEnabled

@Composable
fun FloatingWidgetContent(
    state: UiState,
    onPreset: (ULong) -> Unit,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    dragArea: @Composable (@Composable () -> Unit) -> Unit = { it() },
) {
    val snap = state.snapshot
    val sig = snap?.signal
    val freq = snap?.freq
    val cell = snap?.cell
    val radio = snap?.radio
    val sup = state.supportedMask
    val status = when {
        state.busy == Busy.APPLYING -> Status.WORKING
        state.conn is Conn.Failed -> Status.OFFLINE
        snap?.sys?.hasService == false -> Status.ALERT
        state.conn == Conn.Online -> Status.LIVE
        else -> Status.WORKING
    }

    Column(
        Modifier.fillMaxSize().background(Palette.Paper).border(1.dp, Palette.Hairline).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        dragArea {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                StatusDot(status)
                Spacer(Modifier.width(8.dp))
                val title = freq?.let { f ->
                    val b = LteBands.of(f.band)
                    "Band ${f.band}" + if (b.label.isNotEmpty()) "  ${b.label.substringBefore(' ')}" else ""
                } ?: if (state.conn is Conn.Failed) "Offline" else "Connecting"
                Display(title, 15.sp, Modifier.weight(1f))
                if (state.busy == Busy.APPLYING) Eyebrow("Switching", color = Palette.Accent, size = 11.sp)
                WidgetAction("Open", onOpen)
                WidgetAction("Hide", onClose)
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Display(sig?.rsrp?.toString() ?: "--", 40.sp)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.padding(bottom = 6.dp)) {
                Num("dBm", 11.sp, color = Palette.Ink3)
                Eyebrow(Quality.overall(sig, state.snapshot?.nr)?.level?.label ?: "--", color = Palette.Ink, size = 12.sp)
            }
        }
        Meter(sig?.rsrp?.let(Quality::rsrpFraction) ?: 0f, height = 3.dp)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Mini("SINR", sig?.sinr?.f1(), Modifier.weight(1f))
            VHairline()
            Mini("RSRQ", sig?.rsrq?.f1(), Modifier.weight(1f).padding(start = 10.dp))
            VHairline()
            Mini("RSSI", sig?.rssi?.toString(), Modifier.weight(1f).padding(start = 10.dp))
        }
        Num(
            listOfNotNull(
                freq?.let { "EARFCN ${it.dlEarfcn}" },
                cell?.let { "PCI ${it.pci}" },
                radio?.let { r -> listOfNotNull(r.cqi0, r.cqi1).takeIf { it.isNotEmpty() }?.let { "CQI ${it.joinToString("/")}" } },
                radio?.rank?.let { "RI $it" },
            ).joinToString(" · ").ifEmpty { "--" },
            10.sp,
            color = Palette.Ink3,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            state.settings.presets.forEach { m ->
                val active = RouterOps.sameLock(state.cfg?.lteMask, m, sup)
                val enabled = quickEnabled(state) && !active
                val shape = RoundedCornerShape(4.dp)
                Box(
                    Modifier.weight(1f).height(30.dp)
                        .border(1.dp, if (active) Palette.Accent else if (enabled) Palette.Ink3.copy(alpha = 0.5f) else Palette.Hairline, shape)
                        .clickable(enabled = enabled) { onPreset(m) },
                    contentAlignment = Alignment.Center,
                ) {
                    Eyebrow(RouterOps.presetLabel(m, sup), color = if (active) Palette.Accent else if (enabled) Palette.Ink else Palette.Disabled, size = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun Mini(label: String, value: String?, modifier: Modifier) {
    Column(modifier.padding(end = 10.dp)) {
        Eyebrow(label, size = 10.sp)
        Num(value ?: "--", 14.sp, color = if (value == null) Palette.Ink3 else Palette.Ink)
    }
}

@Composable
private fun WidgetAction(text: String, onClick: () -> Unit) {
    Box(Modifier.clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 4.dp)) {
        Eyebrow(text, color = Palette.Ink2, size = 11.sp)
    }
}
