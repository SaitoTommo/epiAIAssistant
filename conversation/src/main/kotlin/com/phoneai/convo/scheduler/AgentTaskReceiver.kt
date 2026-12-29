package com.phoneai.convo.scheduler

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class AgentTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_RUN_SELF_TASK) return
        val taskId = intent.getStringExtra(EXTRA_TASK_ID)
            ?: intent.data?.lastPathSegment
            ?: return
        if (AgentTaskStore.get(context, taskId) == null) return
        val serviceIntent = Intent(context, AgentTaskExecutionService::class.java)
            .putExtra(EXTRA_TASK_ID, taskId)
            .putExtra(EXTRA_TRIGGERED_AT, System.currentTimeMillis())
        ContextCompat.startForegroundService(context, serviceIntent)
    }

    companion object {
        const val ACTION_RUN_SELF_TASK = "com.phoneai.convo.action.RUN_SELF_TASK"
        const val EXTRA_TASK_ID = "agent_task_id"
        const val EXTRA_TRIGGERED_AT = "agent_task_triggered_at"
    }
}
