package com.phoneai.convo.accumulation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.phoneai.convo.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Foreground runner for one distillation pass (auto alarm or manual button).
 *  Mirrors scheduler/AgentTaskExecutionService minus the SharedAgent wiring —
 *  the heavy lifting lives in AccumulationManager/DistillRunner. */
class DailyDistillExecutionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannels()
        startForeground(
            RUNNING_NOTIFICATION_ID,
            NotificationCompat.Builder(this, RUNNING_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_sync)
                .setContentTitle("Epi AI 自动记忆整理")
                .setContentText("正在回顾新增对话并整理记忆")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build(),
        )
        val manual = intent?.getBooleanExtra(EXTRA_MANUAL, false) ?: false
        DistillWorker.enqueue(applicationContext, manual)
        stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun notifyResult(run: DistillRun) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val text = when (run.status) {
            DistillRunStatus.SKIPPED -> if (run.manual) "跳过：没有新的对话轮次需要沉淀" else null
            DistillRunStatus.FAILED -> "沉淀失败：${run.error ?: "未知错误"}"
            DistillRunStatus.RUNNING -> null
            DistillRunStatus.COMPLETED -> "沉淀完成：${run.summary.ifBlank { "无变化" }}（${run.promptTokens}+${run.completionTokens} tokens）"
        } ?: return
        val tap = run.conversationId?.let { convId ->
            PendingIntent.getActivity(
                this,
                run.id.hashCode(),
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(MainActivity.EXTRA_CONVERSATION_ID, convId)
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        manager.notify(
            run.id.hashCode() and Int.MAX_VALUE,
            NotificationCompat.Builder(this, RESULT_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Epi AI 自动记忆整理")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .apply { tap?.let { setContentIntent(it).setAutoCancel(true) } }
                .build(),
        )
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(RUNNING_CHANNEL, "自动记忆整理执行", NotificationManager.IMPORTANCE_LOW),
        )
        manager.createNotificationChannel(
            NotificationChannel(RESULT_CHANNEL, "自动记忆整理结果", NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PhoneAI-Distill"
        const val EXTRA_MANUAL = "accumulation_manual"
        const val RUNNING_CHANNEL = "accumulation_running"
        const val RESULT_CHANNEL = "accumulation_result"
        private const val RUNNING_NOTIFICATION_ID = 0x5051
    }
}
