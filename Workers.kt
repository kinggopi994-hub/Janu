package ai.janu.app.engine

import ai.janu.app.services
import ai.janu.core.schedule.TaskSubmitter
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * Drains the task queue. Runs as a foreground (dataSync) worker so long tasks are not killed after ~10 minutes
 * and the user can see and stop it. If the system stops it, running tasks go back to PENDING and resume later.
 */
class AgentWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val stop = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val n = Notifier.workerNotification(applicationContext, id, stop)
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(Notifier.ID_WORK, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(Notifier.ID_WORK, n)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val s = applicationContext.services
        s.store.recoverInterrupted(System.currentTimeMillis())
        // Android 12+ refuses to start a foreground service from the background in some cases. Then we still run, unpinned.
        runCatching { setForeground(getForegroundInfo()) }
        val finished = s.dispatcher.runPending(maxConcurrent = 2) { isStopped }
        finished.forEach { Notifier.taskUpdate(applicationContext, it) }
        if (isStopped) Result.retry() else Result.success()
    }
}

/** Checks scheduled jobs. WorkManager's minimum period is 15 minutes and Doze may delay it, so schedules are "around" a time, not exact. */
class ScheduleTickWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val s = applicationContext.services
        s.scheduler.tick(System.currentTimeMillis(), TaskSubmitter { title, goal, key ->
            runBlocking { s.engine.submit(goal, title = title, dedupeKey = key, recordFailure = true) } is SubmitOutcome.Submitted
        })
        Result.success()
    }
}
