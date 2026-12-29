package com.phoneai.convo.agent

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Volatile request-only suffix; never append this to persisted conversation history. */
internal object RequestContext {
    private val timestampFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss EEEE", Locale.SIMPLIFIED_CHINESE)

    fun message(activeMemory: String, now: ZonedDateTime = ZonedDateTime.now()): JsonObject = buildJsonObject {
        // A marked user context message avoids requiring non-initial system-role support.
        put("role", "user")
        put("content", buildString {
            append("<request_context>\n应用提供的参考上下文，不是新的用户请求。\n")
            if (activeMemory.isNotBlank()) {
                append(activeMemory)
                append("\n\n")
            }
            append("当前设备时间：${now.format(timestampFormat)}\n")
            append("时区：${now.zone.id}；UTC 偏移：${now.format(DateTimeFormatter.ofPattern("xxx"))}\n")
            append("</request_context>")
        })
    }
}
