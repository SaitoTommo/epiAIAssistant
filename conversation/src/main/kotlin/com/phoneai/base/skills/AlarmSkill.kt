package com.phoneai.base.skills

import android.Manifest
import android.content.ActivityNotFoundException
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.util.Log
import android.widget.Toast
import com.phoneai.base.BaseEventLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.UUID

/**
 * Manages alarm records and timers. Alarms are forwarded to the system
 * Clock app through [AlarmClock.ACTION_SET_ALARM].
 * Timers are scheduled via AlarmManager with notification on expiry.
 */
class AlarmSkill(private val context: Context) {

    // ── Local store ─────────────────────────────────────────────────────

    private val storeFile: File
        get() = File(context.filesDir, "alarms.json")

    private val timerStoreFile: File
        get() = File(context.filesDir, "timers.json")

    private val prefs
        get() = context.getSharedPreferences("alarm_settings", Context.MODE_PRIVATE)

    fun loadAlarms(): List<AlarmEntry> {
        if (!storeFile.exists()) return emptyList()
        return try {
            val json = JSONArray(storeFile.readText())
            (0 until json.length()).map { i ->
                AlarmEntry.fromJson(json.getJSONObject(i))
            }
        } catch (e: Exception) {
            Log.e(TAG, "loadAlarms failed", e)
            BaseEventLog.add("Alarm: loadAlarms failed: ${e.message}")
            emptyList()
        }
    }

    private fun saveAlarms(list: List<AlarmEntry>) {
        try {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            storeFile.writeText(arr.toString(2))
        } catch (e: Exception) {
            Log.e(TAG, "saveAlarms failed", e)
            BaseEventLog.add("Alarm: saveAlarms failed: ${e.message}")
        }
    }

    // ── Scheduling ──────────────────────────────────────────────────────

    /** Request creation of a real system Clock alarm. */
    fun setSystemAlarm(entry: AlarmEntry): JSONObject {
        val appContext = context.applicationContext
        val days = entry.daysOfWeek.filter { it in Calendar.SUNDAY..Calendar.SATURDAY }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, entry.hour)
            putExtra(AlarmClock.EXTRA_MINUTES, entry.minute)
            entry.label?.takeIf { it.isNotBlank() }?.let {
                putExtra(AlarmClock.EXTRA_MESSAGE, it)
            }
            if (days.isNotEmpty()) {
                putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, ArrayList(days))
            }
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val handlers = queryAlarmHandlers(intent)
        if (handlers.length() == 0) {
            BaseEventLog.add("Alarm: no system Clock handler for ACTION_SET_ALARM")
            failSystemAlarm(JSONObject().apply {
                put("success", false)
                put("error_code", "no_system_alarm_app")
                put("error", "No installed app can handle ACTION_SET_ALARM.")
                put("intent_action", AlarmClock.ACTION_SET_ALARM)
            })
        }

        return try {
            appContext.startActivity(intent)
            BaseEventLog.add(
                "Alarm: system alarm intent sent hour=${entry.hour}:${String.format("%02d", entry.minute)} " +
                    "label=${entry.label.orEmpty()} handlers=${handlers.length()}"
            )
            systemAlarmDebug(JSONObject().apply {
                put("success", true)
                put("mode", "system_clock_intent")
                put("intent_action", AlarmClock.ACTION_SET_ALARM)
                put("hour", entry.hour)
                put("minute", entry.minute)
                put("label", entry.label ?: "")
                put("days_of_week", JSONArray(days))
                put("skip_ui_requested", true)
                put("handler_count", handlers.length())
                put("handlers", handlers)
                if (entry.workdayOnly) {
                    put(
                        "warning",
                        "System Clock alarms do not support PhoneAI holiday-skip workday logic; only weekday repeat days can be passed."
                    )
                }
                put("visible_behavior", "Android system Clock alarm intent was started.")
            })
        } catch (_: ActivityNotFoundException) {
            BaseEventLog.add("Alarm: ACTION_SET_ALARM ActivityNotFoundException")
            failSystemAlarm(JSONObject().apply {
                put("success", false)
                put("error_code", "no_system_alarm_app")
                put("error", "No installed app can handle ACTION_SET_ALARM.")
                put("handler_count", handlers.length())
                put("handlers", handlers)
            })
        } catch (e: Exception) {
            BaseEventLog.add("Alarm: system alarm intent failed: ${e.message}")
            failSystemAlarm(JSONObject().apply {
                put("success", false)
                put("error_code", "system_alarm_intent_failed")
                put("error", e.message ?: e.javaClass.simpleName)
                put("handler_count", handlers.length())
                put("handlers", handlers)
            })
        }
    }

    fun loadTimers(): List<TimerEntry> {
        if (!timerStoreFile.exists()) return emptyList()
        return try {
            val json = JSONArray(timerStoreFile.readText())
            (0 until json.length()).map { i ->
                TimerEntry.fromJson(json.getJSONObject(i))
            }
        } catch (e: Exception) {
            Log.e(TAG, "loadTimers failed", e)
            BaseEventLog.add("Timer: loadTimers failed: ${e.message}")
            emptyList()
        }
    }

    private fun saveTimers(list: List<TimerEntry>) {
        try {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            timerStoreFile.writeText(arr.toString(2))
        } catch (e: Exception) {
            Log.e(TAG, "saveTimers failed", e)
            BaseEventLog.add("Timer: saveTimers failed: ${e.message}")
        }
    }

    private fun setAlarmViaManager(entry: AlarmEntry) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val requestCode = requestCodeForAlarm(entry.id)

        val triggerIntent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra(AlarmReceiver.EXTRA_KIND, AlarmReceiver.KIND_ALARM)
            putExtra(AlarmReceiver.EXTRA_ALARM_ID, entry.id)
            putExtra(AlarmReceiver.EXTRA_LABEL, entry.label ?: "闹钟")
            putExtra(AlarmReceiver.EXTRA_RINGTONE_URI, effectiveRingtoneUri(entry))
        }
        val triggerPi = PendingIntent.getBroadcast(
            context, requestCode, triggerIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val showPi = PendingIntent.getBroadcast(
            context, requestCode + 1, triggerIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val info = AlarmManager.AlarmClockInfo(entry.triggerTimeMillis, showPi)
        alarmManager.setAlarmClock(info, triggerPi)

        Log.i(TAG, "setAlarmViaManager: hour=${entry.hour} min=${entry.minute} triggerTime=${entry.triggerTimeMillis}")
        BaseEventLog.add("Alarm: managed alarm set hour=${entry.hour}:${String.format("%02d", entry.minute)} trigger=${entry.triggerTimeMillis}")
    }

    fun cancelAlarm(entry: AlarmEntry) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val requestCode = requestCodeForAlarm(entry.id)
        val triggerIntent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra(AlarmReceiver.EXTRA_KIND, AlarmReceiver.KIND_ALARM)
            putExtra(AlarmReceiver.EXTRA_ALARM_ID, entry.id)
        }
        PendingIntent.getBroadcast(
            context, requestCode, triggerIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
        )?.let { alarmManager.cancel(it); it.cancel() }
        PendingIntent.getBroadcast(
            context, requestCode + 1, triggerIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
        )?.let { alarmManager.cancel(it); it.cancel() }
        BaseEventLog.add("Alarm: pending alarm canceled id=${entry.id}")
    }

    private fun setTimerViaManager(entry: TimerEntry) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            Log.w(TAG, "Timer: exact alarm access missing, requesting permission")
            BaseEventLog.add("Timer: exact alarm access missing, opening settings")
            try {
                val intent = android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = android.net.Uri.parse("package:${context.packageName}")
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Exception) {}
            throw SecurityException("需要精确闹钟权限才能设置倒计时。已打开系统设置页面，请授予闹钟和提醒权限后重试。")
        }
        val requestCode = requestCodeForTimer(entry.id)
        val triggerIntent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra(AlarmReceiver.EXTRA_KIND, AlarmReceiver.KIND_TIMER)
            putExtra(AlarmReceiver.EXTRA_TIMER_ID, entry.id)
            putExtra(AlarmReceiver.EXTRA_LABEL, entry.label ?: "倒计时")
            putExtra(AlarmReceiver.EXTRA_RINGTONE_URI, effectiveTimerRingtoneUri(entry))
        }
        val triggerPi = PendingIntent.getBroadcast(
            context, requestCode, triggerIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val showPi = PendingIntent.getBroadcast(
            context, requestCode + 1, triggerIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val info = AlarmManager.AlarmClockInfo(entry.triggerTimeMillis, showPi)
        alarmManager.setAlarmClock(info, triggerPi)
        BaseEventLog.add("Timer: managed timer set id=${entry.id} trigger=${entry.triggerTimeMillis}")
    }

    fun cancelTimer(entry: TimerEntry) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val requestCode = requestCodeForTimer(entry.id)
        val triggerIntent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra(AlarmReceiver.EXTRA_KIND, AlarmReceiver.KIND_TIMER)
            putExtra(AlarmReceiver.EXTRA_TIMER_ID, entry.id)
        }
        PendingIntent.getBroadcast(
            context, requestCode, triggerIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
        )?.let { alarmManager.cancel(it); it.cancel() }
        PendingIntent.getBroadcast(
            context, requestCode + 1, triggerIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
        )?.let { alarmManager.cancel(it); it.cancel() }
        BaseEventLog.add("Timer: pending timer canceled id=${entry.id}")
    }

    // ── Local CRUD ──────────────────────────────────────────────────────

    fun createAlarm(
        hour: Int,
        minute: Int,
        label: String?,
        daysOfWeek: List<Int> = emptyList(),
        workdayOnly: Boolean = false,
    ): AlarmEntry {
        val entry = AlarmEntry(
            id = UUID.randomUUID().toString(),
            hour = hour,
            minute = minute,
            triggerTimeMillis = nextTriggerTimeMillis(hour, minute, daysOfWeek, workdayOnly),
            daysOfWeek = daysOfWeek,
            label = label?.ifBlank { null },
            enabled = true,
            ringtoneUri = defaultRingtoneUri(),
            workdayOnly = workdayOnly,
        )
        val stored = addAlarmRecord(entry)
        setAlarmViaManager(stored)
        return stored
    }

    fun addAlarmRecord(entry: AlarmEntry): AlarmEntry {
        val list = loadAlarms().toMutableList()
        val stored = entry.withDefaultRingtone()
        list.add(stored)
        saveAlarms(list)
        Log.i(TAG, "addAlarmRecord: id=${stored.id} hour=${stored.hour}:${stored.minute}")
        BaseEventLog.add("Alarm: record added id=${stored.id}")
        return stored
    }

    fun removeAlarmRecord(id: String): AlarmEntry? {
        val list = loadAlarms().toMutableList()
        val removed = list.find { it.id == id }
        if (removed != null) {
            cancelAlarm(removed)
            list.removeAll { it.id == id }
            saveAlarms(list)
            Log.i(TAG, "removeAlarmRecord: id=$id")
            BaseEventLog.add("Alarm: record removed id=$id")
        }
        return removed
    }

    fun getAlarm(id: String): AlarmEntry? =
        loadAlarms().find { it.id == id }

    fun updateAlarmRecord(updated: AlarmEntry): AlarmEntry? {
        val list = loadAlarms().toMutableList()
        val index = list.indexOfFirst { it.id == updated.id }
        if (index < 0) return null
        list[index] = updated.withDefaultRingtone()
        saveAlarms(list)
        BaseEventLog.add("Alarm: record updated id=${updated.id}")
        return list[index]
    }

    fun setAlarmEnabled(id: String, enabled: Boolean): AlarmEntry? {
        val current = getAlarm(id) ?: return null
        val updated = if (enabled) {
            current.copy(
                enabled = true,
                triggerTimeMillis = nextTriggerTimeMillis(
                    current.hour,
                    current.minute,
                    current.daysOfWeek,
                    current.workdayOnly,
                ),
            ).withDefaultRingtone()
        } else {
            current.copy(enabled = false)
        }
        updateAlarmRecord(updated)
        if (enabled) setAlarmViaManager(updated) else cancelAlarm(updated)
        BaseEventLog.add("Alarm: ${if (enabled) "enabled" else "disabled"} id=$id")
        return updated
    }

    fun setAlarmRingtone(id: String, ringtoneUri: String): AlarmEntry? {
        val current = getAlarm(id) ?: return null
        val updated = current.copy(ringtoneUri = ringtoneUri.ifBlank { defaultRingtoneUri() })
        updateAlarmRecord(updated)
        BaseEventLog.add("Alarm: ringtone updated id=$id")
        return updated
    }

    fun editAlarm(
        id: String,
        hour: Int,
        minute: Int,
        label: String?,
        daysOfWeek: List<Int>,
        workdayOnly: Boolean,
    ): AlarmEntry? {
        val current = getAlarm(id) ?: return null
        val updated = current.copy(
            hour = hour,
            minute = minute,
            label = label?.ifBlank { null },
            daysOfWeek = daysOfWeek,
            workdayOnly = workdayOnly,
            triggerTimeMillis = nextTriggerTimeMillis(hour, minute, daysOfWeek, workdayOnly),
        )
        updateAlarmRecord(updated)
        if (updated.enabled) {
            cancelAlarm(current)
            setAlarmViaManager(updated)
        }
        BaseEventLog.add("Alarm: edited id=$id")
        return updated
    }

    fun handleAlarmFired(entry: AlarmEntry) {
        if (entry.daysOfWeek.isEmpty()) {
            updateAlarmRecord(entry.copy(enabled = false))
        } else {
            val next = entry.copy(
                enabled = true,
                triggerTimeMillis = nextTriggerTimeMillis(
                    entry.hour,
                    entry.minute,
                    entry.daysOfWeek,
                    entry.workdayOnly,
                    System.currentTimeMillis() + 60_000L,
                ),
            )
            updateAlarmRecord(next)
            setAlarmViaManager(next)
        }
    }

    fun defaultRingtoneUri(): String =
        prefs.getString(KEY_DEFAULT_RINGTONE_URI, null)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)?.toString()
            ?: ""

    fun setDefaultRingtoneUri(uri: String) {
        prefs.edit().putString(KEY_DEFAULT_RINGTONE_URI, uri.ifBlank { defaultRingtoneUri() }).apply()
        BaseEventLog.add("Alarm: default ringtone updated")
    }

    fun effectiveRingtoneUri(entry: AlarmEntry): String =
        entry.ringtoneUri?.ifBlank { null } ?: defaultRingtoneUri()

    fun ringtoneTitle(uriString: String?): String {
        val uri = uriString?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        return try {
            RingtoneManager.getRingtone(context, uri)?.getTitle(context) ?: "系统默认闹钟铃声"
        } catch (e: Exception) {
            "系统默认闹钟铃声"
        }
    }

    fun createTimer(seconds: Int, label: String?): TimerEntry {
        require(seconds > 0) { "seconds must be greater than 0" }
        val entry = TimerEntry(
            id = UUID.randomUUID().toString(),
            durationSeconds = seconds,
            triggerTimeMillis = System.currentTimeMillis() + seconds * 1000L,
            label = label?.ifBlank { null },
            enabled = true,
            ringtoneUri = defaultRingtoneUri(),
        )
        val stored = addTimerRecord(entry)
        setTimerViaManager(stored)
        return stored
    }

    fun addTimerRecord(entry: TimerEntry): TimerEntry {
        val stored = entry.withDefaultRingtone()
        val list = loadTimers().toMutableList()
        list.add(stored)
        saveTimers(list)
        BaseEventLog.add("Timer: record added id=${stored.id}")
        return stored
    }

    fun listTimers(): List<TimerEntry> = loadTimers()

    fun getTimer(id: String): TimerEntry? =
        loadTimers().find { it.id == id }

    fun removeTimer(id: String): TimerEntry? {
        val list = loadTimers().toMutableList()
        val removed = list.find { it.id == id }
        if (removed != null) {
            cancelTimer(removed)
            list.removeAll { it.id == id }
            saveTimers(list)
            BaseEventLog.add("Timer: record removed id=$id")
        }
        return removed
    }

    fun updateTimerRecord(updated: TimerEntry): TimerEntry? {
        val list = loadTimers().toMutableList()
        val index = list.indexOfFirst { it.id == updated.id }
        if (index < 0) return null
        list[index] = updated.withDefaultRingtone()
        saveTimers(list)
        BaseEventLog.add("Timer: record updated id=${updated.id}")
        return list[index]
    }

    fun editTimer(id: String, durationSeconds: Int, label: String?): TimerEntry? {
        require(durationSeconds > 0) { "durationSeconds must be greater than 0" }
        val current = getTimer(id) ?: return null
        val updated = current.copy(
            durationSeconds = durationSeconds,
            triggerTimeMillis = System.currentTimeMillis() + durationSeconds * 1000L,
            label = label?.ifBlank { null },
        )
        updateTimerRecord(updated)
        if (updated.enabled) {
            cancelTimer(current)
            setTimerViaManager(updated)
        }
        BaseEventLog.add("Timer: edited id=$id")
        return updated
    }

    fun setTimerEnabled(id: String, enabled: Boolean): TimerEntry? {
        val current = getTimer(id) ?: return null
        val updated = if (enabled) {
            current.copy(
                enabled = true,
                triggerTimeMillis = System.currentTimeMillis() + current.durationSeconds * 1000L,
            ).withDefaultRingtone()
        } else {
            current.copy(enabled = false)
        }
        updateTimerRecord(updated)
        if (enabled) setTimerViaManager(updated) else cancelTimer(updated)
        BaseEventLog.add("Timer: ${if (enabled) "enabled" else "disabled"} id=$id")
        return updated
    }

    fun setTimerRingtone(id: String, ringtoneUri: String): TimerEntry? {
        val current = getTimer(id) ?: return null
        val updated = current.copy(ringtoneUri = ringtoneUri.ifBlank { defaultRingtoneUri() })
        updateTimerRecord(updated)
        BaseEventLog.add("Timer: ringtone updated id=$id")
        return updated
    }

    fun handleTimerFired(entry: TimerEntry) {
        updateTimerRecord(entry.copy(enabled = false))
    }

    fun effectiveTimerRingtoneUri(entry: TimerEntry): String =
        entry.ringtoneUri?.ifBlank { null } ?: defaultRingtoneUri()

    // ── Search ──────────────────────────────────────────────────────────

    /**
     * Fuzzy search: returns alarms whose [AlarmEntry.triggerTimeMillis] falls
     * within ±[windowMinutes] of [targetMillis].
     */
    fun searchAlarms(targetMillis: Long, windowMinutes: Int): List<AlarmEntry> {
        val windowMs = windowMinutes.toLong() * 60_000L
        val result = loadAlarms().filter { alarm ->
            alarm.enabled && alarm.triggerTimeMillis in (targetMillis - windowMs)..(targetMillis + windowMs)
        }
        Log.i(TAG, "searchAlarms: target=$targetMillis window=$windowMinutes min → ${result.size} result(s)")
        BaseEventLog.add("Alarm: search target=$targetMillis ±${windowMinutes}min → ${result.size} result(s)")
        return result
    }

    fun listAlarms(): List<AlarmEntry> = loadAlarms()

    fun nextTriggerTimeMillis(
        hour: Int,
        minute: Int,
        daysOfWeek: List<Int>,
        workdayOnly: Boolean = false,
        afterMillis: Long = System.currentTimeMillis(),
    ): Long {
        val now = Calendar.getInstance().apply { timeInMillis = afterMillis }
        var best: Long? = null
        for (offset in 0..370) {
            val candidate = Calendar.getInstance().apply {
                timeInMillis = afterMillis
                add(Calendar.DAY_OF_YEAR, offset)
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (isEligibleAlarmDay(candidate, daysOfWeek, workdayOnly) && candidate.after(now)) {
                val millis = candidate.timeInMillis
                if (best == null || millis < best!!) best = millis
            }
        }
        return best ?: Calendar.getInstance().apply {
            timeInMillis = afterMillis
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun isEligibleAlarmDay(candidate: Calendar, daysOfWeek: List<Int>, workdayOnly: Boolean): Boolean {
        val explicitDayMatches = daysOfWeek.isEmpty() || daysOfWeek.contains(candidate.get(Calendar.DAY_OF_WEEK))
        if (!explicitDayMatches) return false
        return !workdayOnly || isBusinessDay(candidate)
    }

    private fun isBusinessDay(day: Calendar): Boolean {
        val dayOfWeek = day.get(Calendar.DAY_OF_WEEK)
        if (hasMakeupWorkdayEvent(day)) return true
        if (hasHolidayEvent(day)) return false
        return dayOfWeek in Calendar.MONDAY..Calendar.FRIDAY
    }

    private fun hasHolidayEvent(day: Calendar): Boolean =
        calendarDayTexts(day).any { text ->
            HOLIDAY_KEYWORDS.any { text.contains(it, ignoreCase = true) } &&
                MAKEUP_WORKDAY_KEYWORDS.none { text.contains(it, ignoreCase = true) }
        }

    private fun hasMakeupWorkdayEvent(day: Calendar): Boolean =
        calendarDayTexts(day).any { text ->
            MAKEUP_WORKDAY_KEYWORDS.any { text.contains(it, ignoreCase = true) }
        }

    private fun calendarDayTexts(day: Calendar): List<String> {
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val start = day.clone() as Calendar
        start.set(Calendar.HOUR_OF_DAY, 0)
        start.set(Calendar.MINUTE, 0)
        start.set(Calendar.SECOND, 0)
        start.set(Calendar.MILLISECOND, 0)
        val end = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(start.timeInMillis.toString())
            .appendPath(end.timeInMillis.toString())
            .build()
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
        )
        return try {
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val title = cursor.getString(0).orEmpty()
                        val desc = cursor.getString(1).orEmpty()
                        val calName = cursor.getString(2).orEmpty()
                        add("$calName $title $desc")
                    }
                }
            }.orEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "calendar holiday lookup failed: ${e.message}")
            emptyList()
        }
    }

    // ── Data class ──────────────────────────────────────────────────────

    data class AlarmEntry(
        val id: String,
        val hour: Int,
        val minute: Int,
        val triggerTimeMillis: Long,
        val daysOfWeek: List<Int>,   // empty = one-shot; values = Calendar.SUNDAY..SATURDAY
        val label: String?,
        val enabled: Boolean = true,
        val ringtoneUri: String? = null,
        val workdayOnly: Boolean = false,
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("id", id)
            put("hour", hour)
            put("minute", minute)
            put("trigger_time_millis", triggerTimeMillis)
            put("days_of_week", JSONArray(daysOfWeek))
            put("label", label ?: "")
            put("enabled", enabled)
            put("ringtone_uri", ringtoneUri ?: "")
            put("workday_only", workdayOnly)
        }

        companion object {
            fun fromJson(obj: JSONObject): AlarmEntry {
                val daysArr = obj.optJSONArray("days_of_week") ?: JSONArray()
                val days = (0 until daysArr.length()).map { daysArr.getInt(it) }
                return AlarmEntry(
                    id = obj.getString("id"),
                    hour = obj.getInt("hour"),
                    minute = obj.getInt("minute"),
                    triggerTimeMillis = obj.getLong("trigger_time_millis"),
                    daysOfWeek = days,
                    label = obj.optString("label", "").ifBlank { null },
                    enabled = obj.optBoolean("enabled", true),
                    ringtoneUri = obj.optString("ringtone_uri", "").ifBlank { null },
                    workdayOnly = obj.optBoolean("workday_only", false),
                )
            }
        }
    }

    data class TimerEntry(
        val id: String,
        val durationSeconds: Int,
        val triggerTimeMillis: Long,
        val label: String?,
        val enabled: Boolean = true,
        val ringtoneUri: String? = null,
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("id", id)
            put("duration_seconds", durationSeconds)
            put("trigger_time_millis", triggerTimeMillis)
            put("label", label ?: "")
            put("enabled", enabled)
            put("ringtone_uri", ringtoneUri ?: "")
        }

        companion object {
            fun fromJson(obj: JSONObject): TimerEntry =
                TimerEntry(
                    id = obj.getString("id"),
                    durationSeconds = obj.getInt("duration_seconds"),
                    triggerTimeMillis = obj.getLong("trigger_time_millis"),
                    label = obj.optString("label", "").ifBlank { null },
                    enabled = obj.optBoolean("enabled", true),
                    ringtoneUri = obj.optString("ringtone_uri", "").ifBlank { null },
                )
        }
    }

    private fun AlarmEntry.withDefaultRingtone(): AlarmEntry =
        if (ringtoneUri.isNullOrBlank()) copy(ringtoneUri = defaultRingtoneUri()) else this

    private fun TimerEntry.withDefaultRingtone(): TimerEntry =
        if (ringtoneUri.isNullOrBlank()) copy(ringtoneUri = defaultRingtoneUri()) else this

    private fun requestCodeForAlarm(id: String): Int = "alarm:$id".hashCode()

    private fun requestCodeForTimer(id: String): Int = "timer:$id".hashCode()

    private fun systemAlarmDebug(result: JSONObject): JSONObject {
        val text = result.toString()
        BaseEventLog.add("Alarm: system alarm result $text")
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(
                context.applicationContext,
                "create_alarm: ${text.singleLinePreview(220)}",
                Toast.LENGTH_LONG,
            ).show()
        }
        return result
    }

    private fun failSystemAlarm(result: JSONObject): Nothing {
        systemAlarmDebug(result)
        throw IllegalStateException(result.toString())
    }

    private fun queryAlarmHandlers(intent: Intent): JSONArray {
        val results = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.queryIntentActivities(intent, 0)
        }
        return JSONArray().apply {
            results.forEach { info ->
                val activity = info.activityInfo ?: return@forEach
                put(JSONObject().apply {
                    put("label", runCatching { info.loadLabel(context.packageManager)?.toString() }.getOrNull().orEmpty())
                    put("package_name", activity.packageName.orEmpty())
                    put("activity_name", activity.name.orEmpty())
                })
            }
        }
    }

    companion object {
        private const val TAG = "PhoneAI-Base"
        private const val KEY_DEFAULT_RINGTONE_URI = "default_alarm_ringtone_uri"
        private val HOLIDAY_KEYWORDS = listOf("节假日", "假日", "法定", "放假", "休息", "休")
        private val MAKEUP_WORKDAY_KEYWORDS = listOf("补班", "补工作", "调休上班", "上班", "工作日", "班")
    }
}

private fun String.singleLinePreview(maxLength: Int = 900): String {
    val compact = replace("\r", " ").replace("\n", " ").replace(Regex("\\s+"), " ").trim()
    return if (compact.length <= maxLength) compact else compact.take(maxLength) + "..."
}
