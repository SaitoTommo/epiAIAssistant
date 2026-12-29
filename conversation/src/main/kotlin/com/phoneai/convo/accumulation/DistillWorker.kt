package com.phoneai.convo.accumulation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.phoneai.convo.llm.AppSettings
import java.util.concurrent.TimeUnit

/** Persistent shared queue: full reviews take priority over recent refreshes. */
class DistillWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val settings = AppSettings(applicationContext)
        var foreground = false
        repeat(3) {
            val request = DistillRequests.peek(applicationContext) ?: return Result.success()
            if (!request.manual && (!settings.accumulationEnabled || settings.accumulationMode == "manual")) {
                DistillRequests.complete(applicationContext, request)
                return@repeat
            }
            if (!request.manual && DistillProgressStore.pending(applicationContext, request.recentOnly).isEmpty()) {
                DistillRequests.complete(applicationContext, request)
                return@repeat
            }
            if (!foreground) { setForeground(foregroundInfo()); foreground = true }
            val run = AccumulationManager.runOnce(applicationContext, request.manual, request.recentOnly) ?: return Result.retry()
            setProgress(workDataOf("run_id" to run.id, "state" to run.status.name,
                "prompt_tokens" to run.promptTokens, "completion_tokens" to run.completionTokens))
            if (run.status == DistillRunStatus.FAILED) return if (runAttemptCount < 2) Result.retry() else Result.failure()
            if (DistillProgressStore.pending(applicationContext, request.recentOnly).isEmpty())
                DistillRequests.complete(applicationContext, request)
        }
        return if (DistillRequests.peek(applicationContext) == null) Result.success() else Result.retry()
    }

    private fun foregroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel("accumulation_running", "自动记忆整理", NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(applicationContext, "accumulation_running")
            .setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("Epi AI 自动记忆整理")
            .setContentText("正在关联历史证据并更新记忆，可在设置中查看过程")
            .setOngoing(true).setOnlyAlertOnce(true).build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ForegroundInfo(0x5052, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(0x5052, notification)
    }

    companion object {
        fun enqueue(context: Context, manual: Boolean = false, recentOnly: Boolean = false) {
            DistillRequests.request(context, recentOnly, manual)
            resume(context)
        }
        fun resume(context: Context) {
            val request = OneTimeWorkRequestBuilder<DistillWorker>()
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniqueWork("memory-distill-run", ExistingWorkPolicy.KEEP, request)
        }
    }
}

/** Recovery tick tolerates missed alarms, reboot and process death. */
class DistillCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        DailyDistillScheduler.checkDue(applicationContext)
        return Result.success()
    }
}
