package rbs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberDialogState
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import rbs.at.BandMask
import rbs.schedule.KeyValueScheduleStore
import rbs.schedule.ScheduleController
import rbs.schedule.ScheduleEngine
import rbs.desktop.BarsPainter
import rbs.desktop.DesktopPrefs
import rbs.desktop.FloatingWidgetContent
import rbs.router.RouterBackendFactory
import rbs.router.NetServices
import rbs.router.RouterDiscovery
import rbs.router.RouterOps
import rbs.router.RouterRepository
import rbs.router.UiState
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import rbs.ui.App
import rbs.ui.Destination
import rbs.ui.NavState
import rbs.ui.AppTheme
import rbs.ui.Body
import rbs.ui.ConfirmPanel
import rbs.ui.ListRow
import rbs.ui.Palette
import rbs.ui.Section
import rbs.ui.Toggle
import rbs.ui.f1
import rbs.ui.quickEnabled

private fun tooltip(state: UiState): String {
    val s = state.snapshot?.signal
    val f = state.snapshot?.freq
    if (s?.rsrp == null || f == null) return "Router Band Switcher"
    return "B${f.band} · RSRP ${s.rsrp} · SINR ${s.sinr?.f1() ?: "--"} · RSRQ ${s.rsrq?.f1() ?: "--"}"
}

fun main(args: Array<String>) {
    val repo = RouterRepository(
        store = DesktopPrefs,
        backendFactory = RouterBackendFactory::create,
        routerDetector = { adbPort, httpPort ->
            RouterDiscovery.detectOnLan(adbPort, httpPort)?.let { it.host to it.mode }
        },
        services = NetServices.services(),
    )
    repo.start()
    val scheduleStore = KeyValueScheduleStore(DesktopPrefs::getString, DesktopPrefs::putString)
    val schedules = ScheduleController(
        store = scheduleStore,
        describeNext = { ScheduleEngine.describeNext(it, System.currentTimeMillis()) },
        applyNow = { step -> ScheduleEngine.apply(repo, step).let { it.ok to it.message } },
        onChanged = {},
        now = System::currentTimeMillis,
        formatStamp = { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM HH:mm")) },
        backgroundNote = "Runs while Band Switcher is open or minimized to the tray.",
    )
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    appScope.launch {
        while (isActive) {
            runCatching {
                if (ScheduleEngine.runDue(scheduleStore, DesktopPrefs.load(), session = repo) != null) {
                    schedules.reload()
                    repo.refreshConfig()
                }
            }
            delay(20_000)
        }
    }
    val startInWidget = "--widget" in args
    application {
        val state by repo.state.collectAsState()
        var mainVisible by remember { mutableStateOf(!startInWidget) }
        var widgetVisible by remember { mutableStateOf(startInWidget || DesktopPrefs.widgetVisible) }
        var pending by remember { mutableStateOf<ULong?>(null) }
        val nav = remember { NavState() }
        val savedMain = remember { DesktopPrefs.mainBounds }
        val mainWindow = rememberWindowState(
            width = (savedMain?.get(2) ?: 1000f).dp,
            height = (savedMain?.get(3) ?: 760f).dp,
            position = savedMain?.let { WindowPosition(it[0].dp, it[1].dp) } ?: WindowPosition.PlatformDefault,
        )
        LaunchedEffect(mainWindow) {
            snapshotFlow { mainWindow.position to mainWindow.size }.collect { (p, sz) ->
                if (p is WindowPosition.Absolute) DesktopPrefs.mainBounds = listOf(p.x.value, p.y.value, sz.width.value, sz.height.value)
            }
        }
        val trayState = rememberTrayState()
        val (bars, barColor) = BarsPainter.spec(state)
        val icon = remember(bars, barColor) { BarsPainter(bars, barColor) }
        val request: (ULong) -> Unit = { m -> if (state.settings.confirmQuick) pending = m else repo.applyBands(m) }
        val setWidget: (Boolean) -> Unit = { v ->
            widgetVisible = v
            DesktopPrefs.widgetVisible = v
        }
        val quit = {
            appScope.cancel()
            repo.stop()
            exitApplication()
        }

        Tray(
            icon = icon,
            state = trayState,
            tooltip = tooltip(state),
            onAction = { mainVisible = true },
            menu = {
                Item("Open Router Band Switcher", onClick = { mainVisible = true })
                CheckboxItem("Floating widget", checked = widgetVisible, onCheckedChange = setWidget)
                Separator()
                state.settings.presets.forEach { m ->
                    val active = RouterOps.sameLock(state.cfg?.lteMask, m, state.supportedMask)
                    Item(
                        (if (active) "● " else "    ") + "Switch to " + RouterOps.presetLabel(m, state.supportedMask),
                        enabled = quickEnabled(state) && !active,
                        onClick = { request(m) },
                    )
                }
                Separator()
                Item("Exit", onClick = quit)
            },
        )

        Window(
            visible = mainVisible,
            onCloseRequest = {
                mainVisible = false
                if (!DesktopPrefs.trayHintShown) {
                    DesktopPrefs.trayHintShown = true
                    trayState.sendNotification(Notification("Router Band Switcher", "Still running in the tray. Right-click the tray icon to exit."))
                }
            },
            title = "Router Band Switcher",
            icon = icon,
            state = mainWindow,
            onPreviewKeyEvent = { e ->
                if (e.type != KeyEventType.KeyDown) return@Window false
                val n = (e.key.keyCode - Key.One.keyCode).toInt()
                when {
                    e.isCtrlPressed && n in 0 until Destination.entries.size -> { nav.go(Destination.entries[n]); true }
                    e.key == Key.F5 -> { repo.refreshConfig(); true }
                    e.isAltPressed && e.key == Key.DirectionLeft -> nav.back()
                    else -> false
                }
            },
        ) {
            App(repo, schedules, platformControls = {
                Section("Windows widget") {
                    ListRow("Floating widget", rule = false, trailing = { Toggle(widgetVisible, setWidget) })
                    Body("A small always-on-top window with signal and quick switch. The tray icon has the same presets.", size = 13.sp, color = Palette.Ink3)
                }
            }, nav = nav, compact = true)
        }

        if (widgetVisible) {
            val saved = remember { DesktopPrefs.widgetPos }
            val wState = rememberWindowState(
                size = DpSize(330.dp, 236.dp),
                position = saved?.let { WindowPosition(it.first.dp, it.second.dp) } ?: WindowPosition(Alignment.BottomEnd),
            )
            LaunchedEffect(wState) {
                snapshotFlow { wState.position }.collect { p ->
                    if (p is WindowPosition.Absolute) DesktopPrefs.widgetPos = p.x.value to p.y.value
                }
            }
            Window(
                onCloseRequest = { setWidget(false) },
                state = wState,
                title = "Band widget",
                icon = icon,
                undecorated = true,
                resizable = false,
                alwaysOnTop = true,
            ) {
                AppTheme(state.settings.theme) {
                    FloatingWidgetContent(
                        state = state,
                        onPreset = request,
                        onOpen = { mainVisible = true },
                        onClose = { setWidget(false) },
                        dragArea = { content -> WindowDraggableArea { content() } },
                    )
                }
            }
        }

        pending?.let { m ->
            DialogWindow(
                onCloseRequest = { pending = null },
                state = rememberDialogState(size = DpSize(500.dp, 340.dp)),
                title = "Confirm band switch",
                icon = icon,
                alwaysOnTop = true,
                resizable = false,
            ) {
                AppTheme(state.settings.theme) {
                    Box(Modifier.fillMaxSize().background(Palette.Paper), contentAlignment = Alignment.Center) {
                        ConfirmPanel(
                            title = "Lock to ${RouterOps.presetLabel(m, state.supportedMask)}",
                            body = "${BandMask.describe(state.cfg?.lteMask, state.supportedMask)} to ${BandMask.describe(m, state.supportedMask)}. " +
                                "The router drops the mobile connection for a few seconds while it re-registers.",
                            command = repo.previewBandSwitch(m),
                            confirm = "Switch",
                            onConfirm = {
                                pending = null
                                repo.applyBands(m)
                            },
                            onDismiss = { pending = null },
                        )
                    }
                }
            }
        }
    }
}
