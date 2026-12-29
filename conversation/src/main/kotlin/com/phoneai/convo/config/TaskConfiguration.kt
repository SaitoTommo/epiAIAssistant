package com.phoneai.convo.config

import android.content.Context
import com.phoneai.convo.scheduler.AgentTaskManager
import kotlinx.serialization.json.*

/**
 * Scheduling remains owned by AgentTaskManager; configuration does not write its database directly
 * or bypass its permission/recurrence validation.
 */
internal object TaskConfiguration {
    fun read(context: Context): JsonElement =
        Json.encodeToJsonElement(AgentTaskManager.list(context))

    fun change(context: Context, action: String, id: String, data: JsonObject): String {
        val args = JsonObject(data + ("task_id" to JsonPrimitive(id)))
        return when (action) {
            "create" -> AgentTaskManager.createFromTool(context, args).id
            "update" -> AgentTaskManager.updateFromTool(context, args).id
            "pause" -> AgentTaskManager.pause(context, id).id
            "resume" -> AgentTaskManager.resume(context, id).id
            "delete" -> requireNotNull(AgentTaskManager.delete(context, id)) { "Task not found" }.id
            else -> error("Unsupported task action")
        }
    }
}
