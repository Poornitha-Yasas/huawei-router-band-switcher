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
import kotlinx.coroutines.CancellationException
import rbs.RepoHolder
import rbs.at.BandMask
import rbs.router.RouterStatus
import rbs.schedule.ScheduleAndroid
import java.util.concurrent.TimeUnit

class WidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val mask = inputData.getString(KEY_MASK)?.let { BandMask.parse(it) }
        WidgetCache.setBusy(ctx, if (mask != null) "Switching…" else "Refreshing…")
        RbsWidget().updateAll(ctx)
        try {
            ScheduleAndroid.session(ctx).use { backend ->
                var status = backend.readOnce(RouterStatus())
                var note: String? = null
                if (mask != null) {
                    val (res, st) = backend.setLteBands(mask, status)
                    status = st
                    if (!res.success) note = res.message
                }
                status = backend.poll(status, includeSlow = true)
                WidgetCache.save(ctx, status)
                if (note != null) WidgetCache.setError(ctx, note)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            WidgetCache.setError(ctx, e.message ?: e.toString())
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
