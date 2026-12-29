package com.phoneai.convo.agent

import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class RequestContextTest {
    @Test fun dateAndWeekdayFollowDeviceZoneAcrossMidnight() {
        val instant = Instant.parse("2026-09-18T23:30:00Z")
        val berlin = RequestContext.message("工作记忆", instant.atZone(ZoneId.of("Europe/Berlin")))
            .getValue("content").jsonPrimitive.content
        assertTrue(berlin.contains("2026-09-19 01:30:00 星期六"))
        assertTrue(berlin.contains("Europe/Berlin；UTC 偏移：+02:00"))
        assertTrue(berlin.indexOf("工作记忆") < berlin.indexOf("当前设备时间"))
        val utc = RequestContext.message("", instant.atZone(ZoneId.of("UTC")))
            .getValue("content").jsonPrimitive.content
        assertTrue(utc.contains("2026-09-18 23:30:00 星期五"))
        assertTrue(utc.contains("UTC 偏移：+00:00"))
        assertFalse(utc.contains("工作记忆"))
    }

    @Test fun timezoneOffsetTracksDaylightSavingAndContextIsReplaced() {
        val zone = ZoneId.of("Europe/Berlin")
        val first = RequestContext.message("旧记忆", Instant.parse("2026-10-25T00:30:00Z").atZone(zone))
        val next = RequestContext.message("新记忆", Instant.parse("2026-10-25T01:30:00Z").atZone(zone))
        val firstText = first.getValue("content").jsonPrimitive.content
        val nextText = next.getValue("content").jsonPrimitive.content
        assertTrue(firstText.contains("+02:00"))
        assertTrue(nextText.contains("+01:00"))
        assertTrue(nextText.contains("星期日"))
        assertTrue(nextText.contains("新记忆"))
        assertFalse(nextText.contains("旧记忆"))
        assertEquals("user", next.getValue("role").jsonPrimitive.content)
    }
}
