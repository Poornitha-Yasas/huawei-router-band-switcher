package rbs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import rbs.router.Busy
import rbs.router.Conn
import rbs.router.RouterRepository
import rbs.router.UiState
import rbs.schedule.ScheduleController

enum class Tab(val label: String, val icon: ImageVector) {
    SIGNAL("Signal", AppIcons.Signal),
    BANDS("Bands", AppIcons.Bands),
    AIM("Aim", AppIcons.Aim),
    SCHEDULE("Schedule", AppIcons.Schedule),
    SETTINGS("Setup", AppIcons.Settings),
}

@Composable
fun App(repo: RouterRepository, schedules: ScheduleController? = null, platformControls: (@Composable () -> Unit)? = null) {
    val state by repo.state.collectAsState()
    var tab by remember { mutableStateOf(Tab.SIGNAL) }
    AppTheme(state.settings.theme) {
        Box(Modifier.fillMaxSize().background(Palette.Paper)) {
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                if (maxWidth >= 720.dp) {
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.width(148.dp).fillMaxHeight().padding(top = 56.dp)) {
                            Tab.entries.forEach { t -> RailTab(t, tab == t) { tab = t } }
                        }
                        VHairline()
                        Main(state, repo, tab, schedules, platformControls, Modifier.weight(1f))
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Main(state, repo, tab, schedules, platformControls, Modifier.weight(1f))
                        Hairline()
                        Row(Modifier.fillMaxWidth().height(56.dp)) {
                            Tab.entries.forEach { t -> BarTab(t, tab == t, Modifier.weight(1f)) { tab = t } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BarTab(t: Tab, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.fillMaxHeight().selectable(selected = selected, role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val tint = if (selected) Palette.Accent else Palette.Ink3
        Box(Modifier.size(40.dp, 26.dp).clip(RoundedCornerShape(13.dp)).background(if (selected) Palette.Accent.copy(alpha = 0.14f) else Palette.Paper), contentAlignment = Alignment.Center) {
            Icon(t.icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(2.dp))
        Eyebrow(t.label, color = if (selected) Palette.Ink else Palette.Ink3, size = 11.sp)
    }
}

@Composable
private fun RailTab(t: Tab, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(44.dp).selectable(selected = selected, role = Role.Tab, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(2.dp, 20.dp).background(if (selected) Palette.Accent else Palette.Paper))
        Spacer(Modifier.width(14.dp))
        Icon(t.icon, contentDescription = null, tint = if (selected) Palette.Accent else Palette.Ink3, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Eyebrow(t.label, color = if (selected) Palette.Ink else Palette.Ink3, size = 14.sp)
    }
}

@Composable
private fun Main(state: UiState, repo: RouterRepository, tab: Tab, schedules: ScheduleController?, platformControls: (@Composable () -> Unit)?, modifier: Modifier) {
    var quick by remember { mutableStateOf<ULong?>(null) }
    val onQuick: (ULong) -> Unit = { m -> if (state.settings.confirmQuick) quick = m else repo.applyBands(m) }
    quick?.let { m ->
        QuickConfirmDialog(
            state, m,
            command = repo.previewBandSwitch(m),
            onConfirm = {
                quick = null
                repo.applyBands(m)
            },
            onDismiss = { quick = null },
        )
    }
    Column(modifier.fillMaxSize()) {
        Header(state)
        if (state.busy != null) Working() else Hairline()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                Tab.SIGNAL -> SignalScreen(state, onQuick, repo::dismissAction)
                Tab.BANDS -> BandsScreen(state, repo)
                Tab.AIM -> AimScreen(state, repo)
                Tab.SCHEDULE -> ScheduleScreen(state, schedules)
                Tab.SETTINGS -> SettingsScreen(state, repo, platformControls)
            }
        }
    }
}

@Composable
private fun Header(state: UiState) {
    val (status, word, detail) = when (val c = state.conn) {
        Conn.Connecting -> Triple(Status.WORKING, "Connecting", "${state.settings.host}:${state.settings.port}")
        Conn.Online -> Triple(if (state.snapshot?.sys?.hasService == false) Status.ALERT else Status.LIVE, "Online", state.settings.host)
        is Conn.Failed -> Triple(Status.OFFLINE, "Offline", c.message)
    }
    val label = when (state.busy) {
        Busy.APPLYING -> "Switching"
        Busy.SCANNING -> "Scanning"
        null -> word
    }
    Row(
        Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(if (state.busy != null) Status.WORKING else status)
        Spacer(Modifier.width(10.dp))
        Eyebrow(label, color = Palette.Ink, size = 13.sp)
        Spacer(Modifier.width(10.dp))
        Num(detail, 12.sp, Modifier.weight(1f), color = Palette.Ink3)
        Spacer(Modifier.width(10.dp))
        Num(state.status.model ?: "--", 12.sp, Modifier.widthIn(max = 120.dp), color = Palette.Ink2)
    }
}
