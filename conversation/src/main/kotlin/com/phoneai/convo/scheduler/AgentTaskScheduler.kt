package com.phoneai.convo.scheduler

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

object AgentTaskScheduler {
    private const val URI_SCHEME = "phoneai"
    private const val URI_HOST = "self-task"

    fun canScheduleExact(context: Context): Boolean {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()
    }

    fun schedule(context: Context, task: AgentTask) {
        require(task.status == AgentTaskStatus.SCHEDULED) { "Only scheduled tasks can be registered" }
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !manager.canScheduleExactAlarms()) {
            throw IllegalStateException("需要“闹钟和提醒”精确调度权限")
        }
        manager.setExactAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            task.nextRunAtMillis,
            requireNotNull(pendingIntent(context, task.id, PendingIntent.FLAG_UPDATE_CURRENT)),
        )
    }

    fun cancel(context: Context, taskId: String) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending = pendingIntent(context, taskId, PendingIntent.FLAG_NO_CREATE) ?: return
        manager.cancel(pending)
        pending.cancel()
    }

    private fun pendingIntent(context: Context, taskId: String, lookupFlag: Int): PendingIntent? {
        val intent = Intent(context, AgentTaskReceiver::class.java).apply {
            action = AgentTaskReceiver.ACTION_RUN_SELF_TASK
            data = Uri.Builder()
                .scheme(URI_SCHEME)
                .authority(URI_HOST)
                .appendPath(taskId)
                .build()
            putExtra(AgentTaskReceiver.EXTRA_TASK_ID, taskId)
        }
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or lookupFlag,
        )
    }
}
