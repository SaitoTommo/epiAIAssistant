package com.phoneai.convo.scheduler

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

object RecurrenceCalculator {
    private val localTimeFormatter = DateTimeFormatter.ofPattern("HH:mm[:ss]")

    fun parseFirstRun(
        at: String?,
        afterSeconds: Long?,
        timezone: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Long {
        require((at != null) xor (afterSeconds != null)) {
            "Exactly one of at or after_seconds is required"
        }
        if (afterSeconds != null) {
            require(afterSeconds > 0) { "after_seconds must be greater than 0" }
            return Math.addExact(nowMillis, Math.multiplyExact(afterSeconds, 1_000L))
        }
        val raw = at!!.trim()
        val zone = ZoneId.of(timezone)
        return runCatching { Instant.parse(raw).toEpochMilli() }
            .recoverCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }
            .recoverCatching { ZonedDateTime.parse(raw).toInstant().toEpochMilli() }
            .recoverCatching { LocalDateTime.parse(raw).atZone(zone).toInstant().toEpochMilli() }
            .getOrElse { throw IllegalArgumentException("Invalid at time: $raw", it) }
    }

    fun nextRun(task: AgentTask, nowMillis: Long = System.currentTimeMillis()): Long? {
        val rule = task.recurrence
        if (rule.frequency == RecurrenceFrequency.ONCE) return null
        if (rule.count != null && task.runCount >= rule.count) return null

        val candidate = when (rule.frequency) {
            RecurrenceFrequency.ONCE -> null
            RecurrenceFrequency.INTERVAL -> nextInterval(task, nowMillis)
            RecurrenceFrequency.DAILY,
            RecurrenceFrequency.WEEKLY,
            RecurrenceFrequency.MONTHLY,
            RecurrenceFrequency.YEARLY -> nextCalendar(task, nowMillis)
        } ?: return null

        if (rule.untilMillis != null && candidate > rule.untilMillis) return null
        return candidate
    }

    private fun nextInterval(task: AgentTask, nowMillis: Long): Long {
        val seconds = task.recurrence.intervalSeconds
            ?: throw IllegalArgumentException("interval_seconds is required for interval recurrence")
        require(seconds > 0) { "interval_seconds must be greater than 0" }
        val step = Math.multiplyExact(seconds, 1_000L)
        val previous = task.lastScheduledForMillis ?: task.nextRunAtMillis
        val elapsedSteps = ((previous - task.firstScheduledAtMillis) / step).coerceAtLeast(0L) + 1L
        var candidate = Math.addExact(
            task.firstScheduledAtMillis,
            Math.multiplyExact(elapsedSteps, step),
        )
        if (candidate <= nowMillis) {
            candidate = if (task.misfirePolicy == MisfirePolicy.RUN_ONCE) {
                nowMillis + 1_000L
            } else {
                val nextStep = ((nowMillis - task.firstScheduledAtMillis) / step) + 1L
                Math.addExact(task.firstScheduledAtMillis, Math.multiplyExact(nextStep, step))
            }
        }
        return candidate
    }

    private fun nextCalendar(task: AgentTask, nowMillis: Long): Long? {
        val rule = task.recurrence
        val zone = ZoneId.of(rule.timezone)
        val anchor = Instant.ofEpochMilli(task.firstScheduledAtMillis).atZone(zone)
        val previous = Instant.ofEpochMilli(task.lastScheduledForMillis ?: task.nextRunAtMillis).atZone(zone)
        val time = rule.localTime
            ?.let { LocalTime.parse(it, localTimeFormatter) }
            ?: anchor.toLocalTime().withNano(0)
        val searchAfter = if (task.misfirePolicy == MisfirePolicy.SKIP) {
            maxOf(previous.toInstant().toEpochMilli(), nowMillis)
        } else {
            previous.toInstant().toEpochMilli()
        }

        var date = Instant.ofEpochMilli(searchAfter).atZone(zone).toLocalDate()
        repeat(366 * 20) {
            val candidate = date.atTime(time).atZone(zone)
            if (
                candidate.toInstant().toEpochMilli() > searchAfter &&
                matches(rule, task.invalidDatePolicy, anchor.toLocalDate(), date)
            ) {
                val value = candidate.toInstant().toEpochMilli()
                return if (value <= nowMillis && task.misfirePolicy == MisfirePolicy.RUN_ONCE) {
                    nowMillis + 1_000L
                } else {
                    value
                }
            }
            date = date.plusDays(1)
        }
        return null
    }

    private fun matches(
        rule: RecurrenceRule,
        invalidDatePolicy: InvalidDatePolicy,
        anchor: LocalDate,
        date: LocalDate,
    ): Boolean {
        val interval = rule.interval.coerceAtLeast(1)
        return when (rule.frequency) {
            RecurrenceFrequency.DAILY ->
                ChronoUnit.DAYS.between(anchor, date) >= 0 &&
                    ChronoUnit.DAYS.between(anchor, date) % interval == 0L

            RecurrenceFrequency.WEEKLY -> {
                val anchorWeek = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val dateWeek = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val weeks = ChronoUnit.WEEKS.between(anchorWeek, dateWeek)
                val weekdays = rule.byWeekday.ifEmpty { listOf(anchor.dayOfWeek.value) }
                weeks >= 0 && weeks % interval == 0L && date.dayOfWeek.value in weekdays
            }

            RecurrenceFrequency.MONTHLY -> {
                val anchorMonth = YearMonth.from(anchor)
                val dateMonth = YearMonth.from(date)
                val months = ChronoUnit.MONTHS.between(anchorMonth, dateMonth)
                val allowedMonths = rule.byMonth
                months >= 0 && months % interval == 0L &&
                    (allowedMonths.isEmpty() || date.monthValue in allowedMonths) &&
                    matchesMonthDay(rule, invalidDatePolicy, date, anchor.dayOfMonth)
            }

            RecurrenceFrequency.YEARLY -> {
                val years = date.year - anchor.year
                val months = rule.byMonth.ifEmpty { listOf(anchor.monthValue) }
                years >= 0 && years % interval == 0 &&
                    date.monthValue in months &&
                    matchesMonthDay(rule, invalidDatePolicy, date, anchor.dayOfMonth)
            }

            else -> false
        }
    }

    private fun matchesMonthDay(
        rule: RecurrenceRule,
        invalidDatePolicy: InvalidDatePolicy,
        date: LocalDate,
        defaultDay: Int,
    ): Boolean {
        val ordinal = rule.weekdayOrdinal
        if (ordinal != null) {
            val weekday = rule.byWeekday.firstOrNull() ?: return false
            val wanted = if (ordinal > 0) {
                date.withDayOfMonth(1)
                    .with(TemporalAdjusters.dayOfWeekInMonth(ordinal, DayOfWeek.of(weekday)))
            } else {
                date.with(TemporalAdjusters.lastDayOfMonth())
                    .with(TemporalAdjusters.previousOrSame(DayOfWeek.of(weekday)))
            }
            return date == wanted
        }

        val yearMonth = YearMonth.from(date)
        val requested = rule.byMonthDay.ifEmpty { listOf(defaultDay) }
        return requested.any { raw ->
            val resolved = when {
                raw < 0 -> yearMonth.lengthOfMonth() + raw + 1
                raw <= yearMonth.lengthOfMonth() -> raw
                invalidDatePolicy == InvalidDatePolicy.LAST_DAY -> yearMonth.lengthOfMonth()
                else -> -1
            }
            date.dayOfMonth == resolved
        }
    }

}
