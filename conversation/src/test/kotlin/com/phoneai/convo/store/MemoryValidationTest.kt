package com.phoneai.convo.store

import org.junit.Assert.*
import org.junit.Test

class MemoryValidationTest {

    @Test fun accepts100ButRejects101Characters() {
        assertTrue(MemoryValidation.accepts("字".repeat(100)))
        assertFalse(MemoryValidation.accepts("字".repeat(101)))
        assertFalse(MemoryValidation.accepts("a".repeat(101)))
        assertFalse(MemoryValidation.accepts("  "))
    }

    @Test fun rejects100EnglishWordsWhenOverCharacterLimit() {
        assertFalse(MemoryValidation.accepts(List(100) { "word" }.joinToString(" ")))
    }

}
