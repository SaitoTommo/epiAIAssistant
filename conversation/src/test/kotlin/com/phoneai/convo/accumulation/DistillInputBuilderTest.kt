package com.phoneai.convo.accumulation

import com.phoneai.convo.store.ConversationStore.TextRound
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class DistillInputBuilderTest {
    private fun round(
        title: String = "会话",
        at: Long,
        user: String = "u",
        assistant: String = "a",
        id: String = "c:$at",
    ) = TextRound(id, title, id, user, assistant, at)

    private fun millis(y: Int, mo: Int, d: Int, h: Int = 12) =
        LocalDate.of(y, mo, d).atTime(h, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun windowIsCursorBoundedAndExclusiveOfRunStart() {
        val rounds = listOf(round(at = 100), round(at = 200), round(at = 300))
        val selected = DistillInputBuilder.selectRounds(rounds, afterCursor = 150, runStart = 300)
        assertEquals(listOf(200L), selected.map { it.createdAt })
    }

    @Test fun systemConversationsAreNeverFedBack() {
        val rounds = listOf(
            round("每日沉淀 2026-09-18", at = 100),
            round("长期记忆整理", at = 150),
            round("正常会话", at = 200),
        )
        val selected = DistillInputBuilder.selectRounds(rounds, afterCursor = 0, runStart = 1000)
        assertEquals(1, selected.size)
        assertEquals("正常会话", selected.first().conversationTitle)
    }

    @Test fun selectionRetainsEntireBacklogChronologically() {
        val rounds = (1..25L).map { round(at = it * 10) }
        val selected = DistillInputBuilder.selectRounds(rounds, afterCursor = 0, runStart = 100_000)
        assertEquals(25, selected.size)
        assertEquals(250L, selected.last().createdAt)
        assertEquals(10L, selected.first().createdAt)
        assertTrue(selected.zipWithNext().all { (a, b) -> a.createdAt <= b.createdAt })
    }

    @Test fun longSidesAreFlattenedAndTruncatedWithEllipsis() {
        val r = round(at = 1, user = "x".repeat(500) + "\n多余换行", assistant = "y".repeat(800))
        val block = DistillInputBuilder.trimRound(r)
        val userPart = block.lineSequence().first { it.startsWith("[") }.substringAfter("用户：")
        assertEquals(DistillInputBuilder.USER_CAP + 1, userPart.length) // cap + …
        assertTrue(userPart.endsWith("…"))
        assertFalse(block.contains("\n多余"))
        val asst = block.lineSequence().last()
        assertEquals(DistillInputBuilder.ASSISTANT_CAP + 1, asst.substringAfter("助手：").length)
    }

    @Test fun blockBudgetConsumesOldestFirstWithoutDroppingBacklog() {
        val pad = "z".repeat(500)
        val rounds = (1..12L).map { round(at = it * 1000, user = "r$it-$pad", assistant = "a$it-$pad") }
        val selected = DistillInputBuilder.selectRounds(rounds, afterCursor = 0, runStart = 100_000)
        val (block, used) = DistillInputBuilder.buildRoundsBlock(selected, budget = 2_600)
        assertTrue("some rounds must be dropped", used < selected.size)
        assertEquals(used, block.split("\n\n").size)
        assertFalse(block.contains("r12-"))
        assertTrue(block.contains("r1-z"))
        // surviving blocks stay in chronological order: r11 before r12
        assertTrue(block.indexOf("r1-") in 0 until block.indexOf("r2-"))
    }
}
