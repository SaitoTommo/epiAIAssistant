package com.phoneai.base

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

object BaseEventLog {
    private const val MAX_LINES = 300
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val lines = ArrayDeque<String>()

    @Synchronized
    fun add(message: String) {
        val line = "${LocalDateTime.now().format(fmt)}  $message"
        lines.addLast(line)
        while (lines.size > MAX_LINES) lines.removeFirst()
    }

    @Synchronized
    fun snapshot(): String =
        if (lines.isEmpty()) "暂无日志" else lines.joinToString("\n")

    @Synchronized
    fun clear() {
        lines.clear()
    }
}
