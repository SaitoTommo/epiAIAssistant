package com.phoneai.convo.scheduler

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.phoneai.convo.MainActivity
import com.phoneai.convo.agent.ChatItem
import com.phoneai.convo.agent.SharedAgent
import com.phoneai.convo.store.ConversationStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class AgentTaskExecutionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannels()
        startForeground(
            RUNNING_NOTIFICATION_ID,
            NotificationCompat.Builder(this, RUNNING_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_sync)
                .setContentTitle("Epi AI 定时任务")
                .setContentText("正在执行 Agent 回调")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build(),
        )
        val taskId = intent?.getStringExtra(AgentTaskReceiver.EXTRA_TASK_ID)
        val triggeredAt = intent?.getLongExtra(
            AgentTaskReceiver.EXTRA_TRIGGERED_AT,
            System.currentTimeMillis(),
        ) ?: System.currentTimeMillis()
        if (taskId == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        scope.launch {
            execute(taskId, triggeredAt)
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private suspend fun execute(taskId: String, triggeredAt: Long) {
        val task = AgentTaskManager.claimForExecution(this, taskId, triggeredAt) ?: return
        if (!ConversationStore.exists(this, task.conversationId) ||
            !ConversationStore.taskSourceStillExists(this, task)
        ) {
            AgentTaskManager.delete(this, task.id)
            notifyResult(task, "关联会话或消息已删除，任务已取消")
            return
        }

        try {
            AgentTaskRuntimeFactory.ensureAgent(this, task.conversationId)
            if (AgentTaskStore.get(this, task.id)?.status != AgentTaskStatus.RUNNING ||
                !ConversationStore.exists(this, task.conversationId)
            ) {
                return
            }
            val generation = SharedAgent.beginGeneration(task.conversationId)
            AgentTaskExecutionRegistry.register(task.id) {
                SharedAgent.cancelGeneration(task.conversationId, generation)
            }
            val callbackItem = ChatItem.ScheduledCallback(
                taskId = task.id,
                text = task.messageToSelf,
                ts = nowText(),
                turnId = "scheduled:${task.id}:${task.runCount + 1}",
            )
            SharedAgent.routeItem(
                callbackItem,
                generation,
                task.conversationId,
                this,
            )
            var agentCompleted = false
            val job = SharedAgent.launchGeneration(
                context = this,
                convId = task.conversationId,
                reqGeneration = generation,
                phase = "定时回调",
            ) { agent, guarded ->
                val scheduled = task.lastScheduledForMillis ?: task.nextRunAtMillis
                val delay = (triggeredAt - scheduled).coerceAtLeast(0L)
                agent.continueWith(
                    """
                    [scheduled_callback task_id=${task.id}]
                    这是你此前在本会话中写给未来自己的信息：
                    ${task.messageToSelf}

                    原计划时间：${formatMillis(scheduled, task.recurrence.timezone)}
                    实际触发时间：${formatMillis(triggeredAt, task.recurrence.timezone)}
                    触发延迟：${delay}ms
                    请结合本会话上下文继续执行，并向用户给出现在需要的回应。
                    """.trimIndent(),
                    guarded,
                    turnId = callbackItem.turnId,
                    sourceMessageId = callbackItem.messageId,
                )
                agentCompleted = true
            }
            job.join()
            if (AgentTaskStore.get(this, task.id)?.status == AgentTaskStatus.RUNNING) {
                if (agentCompleted) {
                    AgentTaskManager.completeExecution(this, task)
                    notifyResult(task, "定时回调已完成")
                } else {
                    throw IllegalStateException("Agent 回调未完成")
                }
            }
        } catch (e: Exception) {
            if (AgentTaskStore.get(this, task.id) != null) {
                AgentTaskManager.failExecution(this, task, e)
                notifyResult(task, "执行失败：${e.message ?: e.javaClass.simpleName}")
            }
        } finally {
            AgentTaskExecutionRegistry.unregister(task.id)
        }
    }

    private fun notifyResult(task: AgentTask, text: String) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val tap = PendingIntent.getActivity(
            this,
            task.id.hashCode(),
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_CONVERSATION_ID, task.conversationId)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            task.id.hashCode() and Int.MAX_VALUE,
            NotificationCompat.Builder(this, RESULT_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Epi AI 定时任务")
                .setContentText(text)
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("$text\n${task.messageToSelf}"),
                )
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build(),
        )
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                RUNNING_CHANNEL,
                "Agent 定时任务执行",
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        manager.createNotificationChannel(
            NotificationChannel(
                RESULT_CHANNEL,
                "Agent 定时任务结果",
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun nowText(): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault())
            .format(Instant.now())

    private fun formatMillis(value: Long, timezone: String): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss VV")
            .withZone(ZoneId.of(timezone))
            .format(Instant.ofEpochMilli(value))

    companion object {
        private const val RUNNING_CHANNEL = "agent_task_running"
        private const val RESULT_CHANNEL = "agent_task_result"
        private const val RUNNING_NOTIFICATION_ID = 0x5041
    }
}
