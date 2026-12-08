package rbs.widget

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rbs.MainActivity
import rbs.RepoHolder
import rbs.app.R
import rbs.router.Busy
import rbs.router.Conn
import rbs.router.UiState
import rbs.ui.f1

object LiveWidget {
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("rbs_live", Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean("enabled", true)

    fun setEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("enabled", value).apply()
        if (value) start(context) else stop(context)
    }

    fun hasWidget(context: Context): Boolean =
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, RbsWidgetReceiver::class.java)).isNotEmpty()

    fun start(context: Context): Boolean {
        if (!isEnabled(context) || !hasWidget(context)) return false
        return try {
            context.startForegroundService(Intent(context, LiveWidgetService::class.java))
            true
        } catch (e: Exception) {
            false
        }
    }

    fun stop(context: Context) {
        context.stopService(Intent(context, LiveWidgetService::class.java))
    }
}

class LiveWidgetService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repo by lazy { RepoHolder.get(this) }
    private var loop: Job? = null
    private var last: Any? = null
    private var lastAt = 0L

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> resume()
                Intent.ACTION_SCREEN_OFF -> pause()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Live widget", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                description = "Keeps the home-screen widget updating while the screen is on"
            },
        )
        val n = notification("Live widget", "Connecting to router")
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(NOTIFICATION_ID, n)
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        })
        if (getSystemService(PowerManager::class.java).isInteractive) resume()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            LiveWidget.setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun resume() {
        repo.start(OWNER)
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (isActive) {
                publish(repo.state.value)
                delay(INTERVAL_MS)
            }
        }
    }

    private fun pause() {
        repo.stop(OWNER)
        loop?.cancel()
        loop = null
    }

    private suspend fun publish(s: UiState) {
        val busy = if (s.busy == Busy.APPLYING) "Switching" else null
        val failed = s.conn as? Conn.Failed
        val key = listOf(s.status, busy, failed?.message, s.settings.presets, s.settings.confirmQuick, s.lastAction)
        val now = SystemClock.elapsedRealtime()
        if (key == last && now - lastAt < FORCE_MS) return
        last = key
        lastAt = now
        val ctx = applicationContext
        withContext(Dispatchers.IO) {
            if (s.snapshot != null) WidgetCache.save(ctx, s.status, busy)
            if (failed != null) WidgetCache.setError(ctx, failed.message)
            s.lastAction?.takeIf { !it.success }?.let { WidgetCache.setError(ctx, it.message) }
        }
        RbsWidget().updateAll(ctx)
        val sig = s.snapshot?.signal
        val freq = s.snapshot?.freq
        val title = if (failed != null) "Router offline" else listOfNotNull(freq?.let { "B${it.band}" }, sig?.rsrp?.let { "RSRP $it dBm" }).joinToString(" · ").ifEmpty { "Live widget" }
        val text = listOfNotNull(
            sig?.sinr?.let { "SINR ${it.f1()}" },
            sig?.rsrq?.let { "RSRQ ${it.f1()}" },
            s.snapshot?.cell?.let { "PCI ${it.pci}" },
            busy,
        ).joinToString(" · ").ifEmpty { failed?.message ?: "Waiting for data" }
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(title, text))
    }

    private fun notification(title: String, text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, LiveWidgetService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_fg)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop live", stop).build())
            .build()
    }

    override fun onDestroy() {
        running = false
        pause()
        runCatching { unregisterReceiver(screen) }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL = "live"
        const val NOTIFICATION_ID = 41
        const val ACTION_STOP = "rbs.widget.STOP_LIVE"
        const val OWNER = "live"
        const val INTERVAL_MS = 3_000L
        const val FORCE_MS = 20_000L

        @Volatile
        var running = false
            private set
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            LiveWidget.start(context)
            Guard.syncFromSettings(context)
        }
    }
}
