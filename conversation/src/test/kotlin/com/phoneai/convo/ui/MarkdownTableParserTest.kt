package com.phoneai.convo.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTableParserTest {
    @Test fun structuralPipesDoNotCreateEmptyColumns() {
        assertEquals(listOf("维度", "土地财政", "税收模式"), splitMarkdownTableRow(" | 维度 | 土地财政 | 税收模式 |  "))
    }

    @Test fun intentionalEmptyCellsArePreserved() {
        assertEquals(listOf("", "value", ""), splitMarkdownTableRow("| | value | |"))
    }

    @Test fun escapedPipesStayInTheirCell() {
        assertEquals(listOf("a|b", "c|"), splitMarkdownTableRow("| a\\|b | c\\|"))
    }

    @Test fun optionalTrailingPipeHasTheSameColumns() {
        assertEquals(splitMarkdownTableRow("| a | b |"), splitMarkdownTableRow("| a | b"))
    }

    @Test fun escapedBackslashBeforeDelimiterDoesNotEscapePipe() {
        assertEquals(listOf("a\\", "b"), splitMarkdownTableRow("| a\\\\|b|"))
    }
}
