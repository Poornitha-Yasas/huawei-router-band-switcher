package rbs

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import rbs.router.Conn
import rbs.router.RouterBackendFactory
import rbs.router.NetServices
import rbs.router.RouterDiscovery
import rbs.widget.Guard
import rbs.widget.GuardNotify
import rbs.router.RouterRepository
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import rbs.schedule.ScheduleAndroid
import androidx.activity.compose.BackHandler
import rbs.ui.App
import rbs.ui.NavState
import rbs.ui.themeColors
import rbs.ui.Body
import rbs.ui.Palette
import rbs.ui.ListRow
import rbs.ui.Section
import rbs.ui.Toggle
import rbs.widget.LiveWidget
import rbs.widget.LiveWidgetService
import rbs.widget.RbsWidget
import rbs.widget.WidgetCache

object NavHolder {
    val nav = NavState()
}

object RepoHolder {
    @Volatile
    private var repo: RouterRepository? = null

    fun peek(): RouterRepository? = repo

    fun get(context: Context): RouterRepository = repo ?: synchronized(this) {
        repo ?: RouterRepository(
            store = AndroidSettings(context),
            backendFactory = RouterBackendFactory::create,
            routerDetector = { adbPort, httpPort ->
                RouterDiscovery.detectOnLan(adbPort, httpPort)?.let { it.host to it.mode }
            },
            services = NetServices.services(onGuardEvent = { e -> GuardNotify.post(context.applicationContext, e.text) }),
        ).also { repo = it }
    }
}

class MainActivity : ComponentActivity() {
    private val extraSettings: @Composable () -> Unit = { LiveWidgetControls() }

    private val repo by lazy { RepoHolder.get(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT), SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        setContent {
            val themeFlow = remember { repo.state.map { it.settings.theme }.distinctUntilChanged() }
            val theme = themeFlow.collectAsState(repo.state.value.settings.theme).value
            val dark = themeColors(theme).dark
            LaunchedEffect(dark) {
                val t = android.graphics.Color.TRANSPARENT
                val bar = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t)
                enableEdgeToEdge(bar, bar)
            }
            val schedules = remember { ScheduleAndroid.controller(applicationContext) }
            BackHandler(enabled = NavHolder.nav.canGoBack) { NavHolder.nav.back() }
            App(repo, schedules, extraSettings, NavHolder.nav)
        }
        lifecycleScope.launch {
            repo.state.map { it.settings.cell.guardOn }.distinctUntilChanged().collect { on ->
                if (on) askNotifications()
                Guard.sync(applicationContext, on)
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                var last = 0L
                var lastKey: Any? = null
                repo.state.collect { s ->
                    if (LiveWidgetService.running || !LiveWidget.hasWidget(applicationContext)) return@collect
                    if (s.conn != Conn.Online || s.snapshot == null) return@collect
                    val key = listOf(s.cfg?.lteMask, s.snapshot?.freq?.band, s.settings.presets, s.settings.confirmQuick, s.busy)
                    val now = System.currentTimeMillis()
                    if (key != lastKey || now - last > 10_000) {
                        last = now
                        lastKey = key
                        WidgetCache.save(applicationContext, s.status)
                        RbsWidget().updateAll(applicationContext)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        repo.start(OWNER)
        ScheduleAndroid.controller(this).reload()
        ScheduleAndroid.rearm(this)
        if (LiveWidget.isEnabled(this) && LiveWidget.hasWidget(this)) {
            askNotifications()
            LiveWidget.start(this)
        }
    }

    override fun onStop() {
        repo.setFast(false)
        repo.stop(OWNER)
        super.onStop()
    }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        }
    }

    companion object {
        const val OWNER = "ui"
    }
}

@Composable
private fun LiveWidgetControls() {
    val context = LocalContext.current
    var on by remember { mutableStateOf(LiveWidget.isEnabled(context)) }
    val placed = remember { LiveWidget.hasWidget(context) }
    Section("Android widget", trailing = if (!placed) "Not placed" else if (on) "Live" else "15 min") {
        ListRow("Live widget", rule = false, trailing = {
            Toggle(on, {
                on = it
                LiveWidget.setEnabled(context, it)
            })
        })
        Body(
            if (placed) {
                "Updates the home-screen widget every 3 seconds while the screen is on and pauses when it turns off. Android shows a quiet notification while it runs."
            } else {
                "Add the Band Switcher widget to your home screen first. Long-press the home screen, then Widgets."
            },
            size = 13.sp,
            color = Palette.Ink3,
        )
    }
}
