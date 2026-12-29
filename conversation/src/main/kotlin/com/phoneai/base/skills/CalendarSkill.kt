package com.phoneai.base.skills

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import android.util.Log
import com.phoneai.base.BaseEventLog

/**
 * Wraps Android Calendar Provider CRUD operations for the calendar skill.
 * All times are Unix epoch milliseconds (UTC).
 */
class CalendarSkill(private val context: Context) {

    // ── Calendar queries ────────────────────────────────────────────────

    fun listCalendars(): List<CalendarInfo> {
        val uri = CalendarContract.Calendars.CONTENT_URI
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.VISIBLE,
            CalendarContract.Calendars.IS_PRIMARY,
        )
        val cursor = context.contentResolver.query(
            uri, projection, null, null, null
        ) ?: run {
            Log.w(TAG, "listCalendars: cursor is null (no permission or no calendars)")
            BaseEventLog.add("Calendar: listCalendars returned null cursor")
            return emptyList()
        }
        val result = cursor.use {
            val list = mutableListOf<CalendarInfo>()
            while (it.moveToNext()) {
                list.add(
                    CalendarInfo(
                        id = it.getLong(0),
                        displayName = it.getString(1).orEmpty(),
                        accountName = it.getString(2).orEmpty(),
                        accountType = it.getString(3).orEmpty(),
                        visible = it.getInt(4) != 0,
                        isPrimary = it.getInt(5) != 0,
                    )
                )
            }
            list
        }
        Log.i(TAG, "listCalendars: ${result.size} calendar(s) found")
        BaseEventLog.add("Calendar: listCalendars → ${result.size} calendar(s)")
        return result
    }

    // ── Event queries ───────────────────────────────────────────────────

    fun listEvents(
        calendarId: Long?,
        startMillis: Long,
        endMillis: Long,
    ): List<EventInfo> {
        val builder = UriBuilder("content://com.android.calendar/instances/when/$startMillis/$endMillis")
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.ALL_DAY,
        )
        var selection: String? = null
        var selectionArgs: Array<String>? = null
        if (calendarId != null) {
            selection = "${CalendarContract.Instances.CALENDAR_ID} = ?"
            selectionArgs = arrayOf(calendarId.toString())
        }
        val sortOrder = "${CalendarContract.Instances.BEGIN} ASC"

        val cursor = context.contentResolver.query(
            builder.uri, projection, selection, selectionArgs, sortOrder
        ) ?: run {
            Log.w(TAG, "listEvents: cursor is null")
            BaseEventLog.add("Calendar: listEvents returned null cursor")
            return emptyList()
        }
        val result = cursor.use {
            val list = mutableListOf<EventInfo>()
            while (it.moveToNext()) {
                list.add(
                    EventInfo(
                        id = it.getLong(0),
                        calendarId = it.getLong(4),
                        title = it.getString(1).orEmpty(),
                        startTime = it.getLong(2),
                        endTime = it.getLong(3),
                        location = it.getString(5),
                        description = it.getString(6),
                        allDay = it.getInt(7) != 0,
                    )
                )
            }
            list
        }
        Log.i(TAG, "listEvents: ${result.size} event(s) in [$startMillis, $endMillis] calendarId=$calendarId")
        BaseEventLog.add("Calendar: listEvents → ${result.size} event(s)")
        return result
    }

    // ── CRUD ────────────────────────────────────────────────────────────

    fun createEvent(
        calendarId: Long,
        title: String,
        startMillis: Long,
        endMillis: Long,
        description: String?,
        location: String?,
        reminderMinutesBefore: Int? = null,
    ): Long {
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, endMillis)
            put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            if (reminderMinutesBefore != null) {
                put(CalendarContract.Events.HAS_ALARM, 1)
            }
            if (!description.isNullOrBlank()) {
                put(CalendarContract.Events.DESCRIPTION, description)
            }
            if (!location.isNullOrBlank()) {
                put(CalendarContract.Events.EVENT_LOCATION, location)
            }
        }
        val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: throw IllegalStateException("Calendar insert returned null URI")
        val eventId = ContentUris.parseId(uri)
        if (reminderMinutesBefore != null) {
            addAlertReminder(eventId, reminderMinutesBefore)
        }
        Log.i(TAG, "createEvent: id=$eventId title=$title start=$startMillis end=$endMillis calendarId=$calendarId")
        BaseEventLog.add("Calendar: createEvent id=$eventId title=$title")
        return eventId
    }

    private fun addAlertReminder(eventId: Long, minutesBefore: Int) {
        val values = ContentValues().apply {
            put(CalendarContract.Reminders.EVENT_ID, eventId)
            put(CalendarContract.Reminders.MINUTES, minutesBefore.coerceAtLeast(0))
            put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
        }
        context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, values)
            ?: throw IllegalStateException("Calendar reminder insert returned null URI")
        Log.i(TAG, "addAlertReminder: eventId=$eventId minutesBefore=$minutesBefore")
        BaseEventLog.add("Calendar: addAlertReminder eventId=$eventId minutesBefore=$minutesBefore")
    }

    fun updateEvent(
        eventId: Long,
        calendarId: Long?,
        title: String?,
        startMillis: Long?,
        endMillis: Long?,
        description: String?,
        location: String?,
    ): EventInfo {
        // Fetch the current event first so we can return the updated state
        val before = getEvent(eventId)

        val values = ContentValues()
        if (calendarId != null) values.put(CalendarContract.Events.CALENDAR_ID, calendarId)
        if (title != null) values.put(CalendarContract.Events.TITLE, title)
        if (startMillis != null) values.put(CalendarContract.Events.DTSTART, startMillis)
        if (endMillis != null) values.put(CalendarContract.Events.DTEND, endMillis)
        if (description != null) values.put(CalendarContract.Events.DESCRIPTION, description)
        if (location != null) values.put(CalendarContract.Events.EVENT_LOCATION, location)

        if (values.size() == 0) {
            Log.i(TAG, "updateEvent: no fields to update for event $eventId")
            BaseEventLog.add("Calendar: updateEvent id=$eventId — no changes")
            return before ?: throw IllegalStateException("Event $eventId not found")
        }

        val updated = context.contentResolver.update(
            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
            values, null, null
        )
        Log.i(TAG, "updateEvent: id=$eventId rows=$updated")
        BaseEventLog.add("Calendar: updateEvent id=$eventId rows=$updated")
        if (updated == 0) throw IllegalStateException("Event $eventId not found or update failed")
        return getEvent(eventId)
            ?: throw IllegalStateException("Event $eventId disappeared after update")
    }

    fun deleteEvent(eventId: Long) {
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
        val deleted = context.contentResolver.delete(uri, null, null)
        Log.i(TAG, "deleteEvent: id=$eventId rows=$deleted")
        BaseEventLog.add("Calendar: deleteEvent id=$eventId rows=$deleted")
        if (deleted == 0) throw IllegalStateException("Event $eventId not found")
    }

    fun getEvent(eventId: Long): EventInfo? {
        val uri = CalendarContract.Events.CONTENT_URI
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.CALENDAR_ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.EVENT_LOCATION,
            CalendarContract.Events.DESCRIPTION,
            CalendarContract.Events.ALL_DAY,
        )
        val selection = "${CalendarContract.Events._ID} = ?"
        val cursor = context.contentResolver.query(
            uri, projection, selection, arrayOf(eventId.toString()), null
        ) ?: return null
        return cursor.use {
            if (it.moveToFirst()) {
                EventInfo(
                    id = it.getLong(0),
                    calendarId = it.getLong(1),
                    title = it.getString(2).orEmpty(),
                    startTime = it.getLong(3),
                    endTime = it.getLong(4),
                    location = it.getString(5),
                    description = it.getString(6),
                    allDay = it.getInt(7) != 0,
                )
            } else null
        }
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    /** Simple URI builder that avoids the hidden-API restrictions on some devices. */
    private class UriBuilder(uriString: String) {
        val uri: android.net.Uri = android.net.Uri.parse(uriString)
    }

    // ── Data classes ────────────────────────────────────────────────────

    data class CalendarInfo(
        val id: Long,
        val displayName: String,
        val accountName: String,
        val accountType: String,
        val visible: Boolean,
        val isPrimary: Boolean,
    )

    data class EventInfo(
        val id: Long,
        val calendarId: Long,
        val title: String,
        val startTime: Long,
        val endTime: Long,
        val location: String?,
        val description: String?,
        val allDay: Boolean,
    )

    companion object {
        private const val TAG = "PhoneAI-Base"
    }
}
