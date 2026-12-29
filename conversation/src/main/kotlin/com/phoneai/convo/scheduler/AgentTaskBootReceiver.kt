package com.phoneai.convo.scheduler

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat

class AgentTaskBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val supported = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
        if (intent.action !in supported) return
        val before = AgentTaskStore.list(context).size
        AgentTaskManager.rescheduleAll(context)
        // The daily distiller piggybacks on this receiver's boot/time/tz/permission
        // recovery so its single alarm survives reboots and schedule changes.
        com.phoneai.convo.accumulation.DailyDistillScheduler.rescheduleFromSettings(context, reset = intent.action == Intent.ACTION_TIMEZONE_CHANGED || intent.action == Intent.ACTION_TIME_CHANGED)
        val removed = before - AgentTaskStore.list(context).size
        if (removed > 0) notifyOrphanCleanup(context, removed)
    }

    private fun notifyOrphanCleanup(context: Context, removed: Int) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "定时任务清理",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
        manager.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("已清理失效定时任务")
                .setContentText("原会话或关联消息已不存在，已取消 $removed 个定时任务。")
                .setAutoCancel(true)
                .build(),
        )
    }

    companion object {
        private const val CHANNEL_ID = "agent_task_cleanup"
        private const val NOTIFICATION_ID = 0x5042
    }
}
