package com.phoneai.convo.store

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException

/** Persistent, unique background rebuild for the conversation vector index.
 * WorkManager keeps state across settings navigation and can restart the work
 * if Android recreates the application process. */
class ShortTermMemoryIndexWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    private var lastPublishedAt = 0L
    private var lastPublishedStage = ""

    override suspend fun doWork(): Result {
        return try {
            val mode = inputData.getString(INPUT_MODE) ?: MODE_INCREMENTAL
            publishProgress(STAGE_CHECKING, 0, 0, mode)
            val operation = if (mode == MODE_REBUILD) {
                ShortTermMemoryStore::rebuild
            } else {
                ShortTermMemoryStore::syncMissing
            }
            val count = operation(applicationContext) { completed, total ->
                publishProgress(STAGE_INDEXING, completed, total)
            }
            publishProgress(STAGE_COMPLETE, count, count, mode)
            Result.success(workDataOf(OUTPUT_INDEXED_COUNT to count, OUTPUT_MODE to mode))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Result.failure(workDataOf(OUTPUT_ERROR to (error.message ?: error.javaClass.simpleName)))
        }
    }

    private suspend fun publishProgress(
        stage: String,
        completed: Int,
        total: Int,
        mode: String = inputData.getString(INPUT_MODE) ?: MODE_INCREMENTAL,
    ) {
        val now = SystemClock.elapsedRealtime()
        val terminalProgress = total > 0 && completed >= total
        val stageChanged = stage != lastPublishedStage
        if (!stageChanged && !terminalProgress && now - lastPublishedAt < PROGRESS_UPDATE_INTERVAL_MS) return
        lastPublishedAt = now
        lastPublishedStage = stage
        setProgress(
            workDataOf(
                PROGRESS_STAGE to stage,
                PROGRESS_COMPLETED to completed,
                PROGRESS_TOTAL to total,
                PROGRESS_MODE to mode,
            ),
        )
        setForeground(createForegroundInfo(stage, completed, total))
    }

    private fun createForegroundInfo(stage: String, completed: Int, total: Int): ForegroundInfo {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    NOTIFICATION_CHANNEL_ID,
                    "短期记忆索引",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { description = "Epi AI 建立对话向量索引" },
            )
        }
        val text = when {
            stage == STAGE_CHECKING -> "正在检查缺失的对话轮次…"
            total > 0 -> "正在建立索引：$completed/$total"
            else -> "对话索引已经是最新状态"
        }
        val notification = NotificationCompat.Builder(applicationContext, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Epi AI 短期记忆")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(stage != STAGE_COMPLETE)
            .setProgress(total.coerceAtLeast(0), completed.coerceAtLeast(0), total <= 0)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "short_term_memory_index_rebuild"
        const val PROGRESS_STAGE = "stage"
        const val PROGRESS_COMPLETED = "completed"
        const val PROGRESS_TOTAL = "total"
        const val PROGRESS_MODE = "mode"
        const val OUTPUT_INDEXED_COUNT = "indexed_count"
        const val OUTPUT_ERROR = "error"
        const val OUTPUT_MODE = "mode"
        const val STAGE_CHECKING = "checking"
        const val STAGE_INDEXING = "indexing"
        const val STAGE_COMPLETE = "complete"
        const val MODE_INCREMENTAL = "incremental"
        const val MODE_REBUILD = "rebuild"
        private const val INPUT_MODE = "mode"
        private const val NOTIFICATION_CHANNEL_ID = "short_term_memory_index"
        private const val NOTIFICATION_ID = 4102
        private const val PROGRESS_UPDATE_INTERVAL_MS = 1_000L

        fun enqueueIncremental(context: Context) = enqueue(context, MODE_INCREMENTAL, ExistingWorkPolicy.KEEP)

        fun enqueueRebuild(context: Context) = enqueue(context, MODE_REBUILD, ExistingWorkPolicy.REPLACE)

        private fun enqueue(context: Context, mode: String, policy: ExistingWorkPolicy) {
            val request = OneTimeWorkRequestBuilder<ShortTermMemoryIndexWorker>()
                .setInputData(workDataOf(INPUT_MODE to mode))
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                policy,
                request,
            )
        }
    }
}
