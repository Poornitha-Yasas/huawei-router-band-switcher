package rbs.schedule

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import rbs.AndroidSettings
import rbs.MainActivity
import rbs.RepoHolder
import rbs.router.BackendSession
import rbs.router.FreshSession
import rbs.router.RouterBackendFactory

object ScheduleAndroid {
    private const val PREFS = "rbs_schedule"
    private const val CHANNEL = "schedule"
    private const val WORK = "rbs-schedule-run"

    fun store(context: Context): ScheduleStore {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return KeyValueScheduleStore({ prefs.getString(it, null) }, { k, v -> prefs.edit().putString(k, v).apply() })
    }

    fun session(context: Context): BackendSession =
        RepoHolder.peek()?.takeIf { it.hasOwners() }
            ?: FreshSession { RouterBackendFactory.create(AndroidSettings(context.applicationContext).load()) }

    @Volatile
    private var controller: ScheduleController? = null

    fun controller(context: Context): ScheduleController = controller ?: synchronized(this) {
        val app = context.applicationContext
        controller ?: ScheduleController(
            store = store(app),
            describeNext = { ScheduleEngine.describeNext(it, System.currentTimeMillis()) },
            applyNow = { step -> ScheduleEngine.apply(session(app), step).let { it.ok to it.message } },
            onChanged = { rearm(app) },
            now = System::currentTimeMillis,
            formatStamp = { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM HH:mm")) },
            backgroundNote = "Runs in the background while this phone is on the router's network, even when the app is closed. " +
                if (canExact(app)) "Exact timing is on." else "Android may delay runs by a few minutes; allow Alarms & reminders for exact timing.",
        ).also { controller = it }
    }

    fun canExact(context: Context): Boolean {
        val am = context.getSystemService(AlarmManager::class.java) ?: return false
        return Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 41, Intent(context, ScheduleReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun rearm(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = alarmIntent(context)
        val at = ScheduleEngine.nextWake(store(context).load(), System.currentTimeMillis())
        if (at == null) {
            am.cancel(pi)
            return
        }
        if (canExact(context)) {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    fun enqueueRun(context: Context) {
        val req = OneTimeWorkRequestBuilder<ScheduleWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, req)
    }

    fun notify(context: Context, text: String) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Band schedule", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(context, 42, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = android.app.Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("Scheduled band switch")
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(4100, n)
    }
}

class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ->
                ScheduleAndroid.rearm(context)
            else -> ScheduleAndroid.enqueueRun(context)
        }
    }
}

class ScheduleWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        try {
            val status = ScheduleEngine.runDue(ScheduleAndroid.store(ctx), AndroidSettings(ctx).load(), session = ScheduleAndroid.session(ctx))
            if (status != null) {
                ScheduleAndroid.notify(ctx, status)
                RepoHolder.peek()?.refreshConfig()
            }
            ScheduleAndroid.controller(ctx).reload()
        } finally {
            ScheduleAndroid.rearm(ctx)
        }
        return Result.success()
    }
}
