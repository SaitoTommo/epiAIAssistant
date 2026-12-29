package com.phoneai.convo.accumulation

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

object DistillSchedulePolicy {
    val modes = setOf("manual", "turns", "daily", "weekly", "combined")
    fun next(hhmm: String, now: Long, zone: ZoneId, weekday: Int? = null): Long {
        val local = Instant.ofEpochMilli(now).atZone(zone)
        val time = LocalTime.parse(hhmm)
        var date = local.toLocalDate()
        repeat(8) {
            val candidate = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
            if (candidate > now && (weekday == null || date.dayOfWeek.value == weekday)) return candidate
            date = date.plusDays(1)
        }
        error("无效的星期")
    }
}
