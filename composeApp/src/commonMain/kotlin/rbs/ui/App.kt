package rbs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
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

enum class NavGroup(val label: String) { MONITOR("Monitor"), CONTROL("Control"), APP("App") }

enum class Destination(val label: String, val icon: ImageVector, val group: NavGroup) {
    SIGNAL("Signal", AppIcons.Signal, NavGroup.MONITOR),
    AIM("Aim", AppIcons.Aim, NavGroup.MONITOR),
    BANDS("Bands", AppIcons.Bands, NavGroup.CONTROL),
    TOWERS("Towers", AppIcons.Towers, NavGroup.CONTROL),
    FAILOVER("Failover", AppIcons.Shield, NavGroup.CONTROL),
    SCHEDULE("Schedule", AppIcons.Schedule, NavGroup.CONTROL),
    SETUP("Setup", AppIcons.Settings, NavGroup.APP),
    ABOUT("About", AppIcons.Info, NavGroup.APP),
}

class NavState {
    var current by mutableStateOf(Destination.SIGNAL)
        private set
    private val stack = ArrayDeque<Destination>()
    var canGoBack by mutableStateOf(false)
        private set

    fun go(d: Destination) {
        if (d == current) return
        stack.remove(d)
        stack.addLast(current)
        if (stack.size > 12) stack.removeFirst()
        current = d
        canGoBack = true
    }

    fun back(): Boolean {
        val prev = stack.removeLastOrNull() ?: return false
        current = prev
        canGoBack = stack.isNotEmpty()
        return true
    }
}

@Composable
fun App(
    repo: RouterRepository,
    schedules: ScheduleController? = null,
    platformControls: (@Composable () -> Unit)? = null,
    nav: NavState = remember { NavState() },
    compact: Boolean = false,
) {
    val state by repo.state.collectAsState()
    AppTheme(state.settings.theme, compact) {
        Box(Modifier.fillMaxSize().background(Palette.Paper)) {
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                if (maxWidth >= 720.dp) {
                    var collapsed by remember { mutableStateOf(false) }
                    Row(Modifier.fillMaxSize()) {
                        SideNav(nav.current, collapsed, { collapsed = !collapsed }, Modifier.width(if (collapsed) 60.dp else 176.dp).fillMaxHeight()) { nav.go(it) }
                        VHairline()
                        Main(state, repo, nav, schedules, platformControls, null, Modifier.weight(1f))
                    }
                } else {
                    val drawer = rememberDrawerState(DrawerValue.Closed)
                    val scope = rememberCoroutineScope()
                    ModalNavigationDrawer(
                        drawerState = drawer,
                        scrimColor = Palette.Scrim,
                        drawerContent = {
                            Column(
                                Modifier.fillMaxHeight().width(264.dp).background(Palette.Paper)
                                    .windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()),
                            ) {
                                Display("Band Switcher", 18.sp, Modifier.padding(start = 20.dp, top = 20.dp, bottom = 8.dp))
                                NavList(nav.current, collapsed = false) { d ->
                                    nav.go(d)
                                    scope.launch { drawer.close() }
                                }
                            }
                        },
                    ) {
                        Main(state, repo, nav, schedules, platformControls, { scope.launch { drawer.open() } }, Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}

@Composable
private fun SideNav(current: Destination, collapsed: Boolean, onToggle: () -> Unit, modifier: Modifier, onSelect: (Destination) -> Unit) {
    Column(modifier.verticalScroll(rememberScrollState())) {
        Box(Modifier.fillMaxWidth().height(44.dp).clickable(onClick = onToggle).padding(horizontal = 18.dp), contentAlignment = Alignment.CenterStart) {
            Icon(if (collapsed) AppIcons.Expand else AppIcons.Collapse, contentDescription = if (collapsed) "Expand menu" else "Collapse menu", tint = Palette.Ink3, modifier = Modifier.size(20.dp))
        }
        NavList(current, collapsed, onSelect)
    }
}

@Composable
private fun NavList(current: Destination, collapsed: Boolean, onSelect: (Destination) -> Unit) {
    NavGroup.entries.forEach { g ->
        if (collapsed) {
            Hairline(Modifier.padding(vertical = 6.dp))
        } else {
            Eyebrow(g.label.uppercase(), color = Palette.Ink3, size = 11.sp, modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp))
        }
        Destination.entries.filter { it.group == g }.forEach { d -> NavItem(d, d == current, collapsed) { onSelect(d) } }
    }
}

@Composable
private fun NavItem(d: Destination, selected: Boolean, collapsed: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 8.dp).clip(RoundedCornerShape(8.dp))
            .background(if (selected) Palette.Accent.copy(alpha = 0.12f) else Palette.Paper)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(d.icon, contentDescription = if (collapsed) d.label else null, tint = if (selected) Palette.Accent else Palette.Ink3, modifier = Modifier.size(20.dp))
        if (!collapsed) {
            Spacer(Modifier.width(12.dp))
            Eyebrow(d.label, color = if (selected) Palette.Ink else Palette.Ink2, size = 14.sp)
        }
    }
}

@Composable
private fun Main(
    state: UiState,
    repo: RouterRepository,
    nav: NavState,
    schedules: ScheduleController?,
    platformControls: (@Composable () -> Unit)?,
    onMenu: (() -> Unit)?,
    modifier: Modifier,
) {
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
        Header(state, nav.current.label, onMenu)
        if (state.busy != null) Working() else Hairline()
        CellLockBanner(state, repo)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (nav.current) {
                Destination.SIGNAL -> {
                    val serving = state.cells.firstOrNull { it.serving && it.rat == rbs.model.Rat.LTE } ?: state.cells.firstOrNull { it.serving }
                    val line = serving?.let { c -> listOfNotNull(towerName(c), repo.distanceTo(c)?.text).joinToString(" · ") }
                    SignalScreen(state, onQuick, repo::dismissAction, line)
                }
                Destination.AIM -> AimScreen(state, repo)
                Destination.BANDS -> BandsScreen(state, repo)
                Destination.TOWERS -> TowersScreen(state, repo)
                Destination.FAILOVER -> FailoverScreen(state, repo) { nav.go(Destination.TOWERS) }
                Destination.SCHEDULE -> ScheduleScreen(state, schedules)
                Destination.SETUP -> SettingsScreen(state, repo, platformControls)
                Destination.ABOUT -> AboutScreen(state)
            }
        }
    }
}

@Composable
private fun Header(state: UiState, title: String, onMenu: (() -> Unit)?) {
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
        Modifier.fillMaxWidth().height(48.dp).padding(start = if (onMenu != null) 4.dp else 16.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onMenu != null) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).clickable(onClick = onMenu), contentAlignment = Alignment.Center) {
                Icon(AppIcons.Menu, contentDescription = "Open menu", tint = Palette.Ink, modifier = Modifier.size(22.dp))
            }
            Display(title, 17.sp)
            Spacer(Modifier.width(12.dp))
        }
        StatusDot(if (state.busy != null) Status.WORKING else status)
        Spacer(Modifier.width(10.dp))
        Eyebrow(label, color = Palette.Ink, size = 13.sp)
        Spacer(Modifier.width(10.dp))
        Num(detail, 12.sp, Modifier.weight(1f), color = Palette.Ink3)
        Spacer(Modifier.width(10.dp))
        if (onMenu == null) Num(state.status.model ?: "--", 12.sp, Modifier.widthIn(max = 120.dp), color = Palette.Ink2)
    }
}
