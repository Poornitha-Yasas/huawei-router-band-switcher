package rbs.widget

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import rbs.AndroidSettings
import rbs.RepoHolder
import rbs.at.AtCommands
import rbs.at.BandMask
import rbs.router.AdbTransport
import rbs.router.AtClient
import rbs.router.RouterOps
import rbs.router.RouterStatus
import java.util.concurrent.TimeUnit

class WidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val mask = inputData.getString(KEY_MASK)?.let { BandMask.parse(it) }
        WidgetCache.setBusy(ctx, if (mask != null) "Switching…" else "Refreshing…")
        RbsWidget().updateAll(ctx)
        val settings = AndroidSettings(ctx).load()
        val client = AtClient(AdbTransport(settings.host, settings.port))
        try {
            var status = RouterStatus()
            var note: String? = null
            if (mask != null) {
                val (res, st) = RouterOps.write(client, AtCommands.setLteBands(mask), status)
                status = st
                if (!res.success) note = res.message
            }
            status = RouterOps.readAll(client, status)
            WidgetCache.save(ctx, status)
            if (note != null) WidgetCache.setError(ctx, note)
        } catch (e: Throwable) {
            WidgetCache.setError(ctx, e.message ?: e.toString())
        } finally {
            client.close()
        }
        RbsWidget().updateAll(ctx)
        return Result.success()
    }

    companion object {
        const val KEY_MASK = "mask"
    }
}

object WidgetWork {
    private const val REFRESH = "rbs-widget-refresh"
    private const val SWITCH = "rbs-widget-switch"
    private const val PERIODIC = "rbs-widget-periodic"

    fun refresh(context: Context) {
        LiveWidget.start(context)
        if (LiveWidgetService.running) return
        WorkManager.getInstance(context).enqueueUniqueWork(
            REFRESH, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<WidgetWorker>().build(),
        )
    }

    fun switch(context: Context, mask: ULong) {
        if (LiveWidgetService.running) {
            RepoHolder.get(context).applyBands(mask)
            return
        }
        WorkManager.getInstance(context).enqueueUniqueWork(
            SWITCH,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<WidgetWorker>().setInputData(workDataOf(WidgetWorker.KEY_MASK to BandMask.hex(mask))).build(),
        )
    }

    fun schedulePeriodic(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<WidgetWorker>(15, TimeUnit.MINUTES).build(),
        )
    }

    fun cancelPeriodic(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
    }
}
