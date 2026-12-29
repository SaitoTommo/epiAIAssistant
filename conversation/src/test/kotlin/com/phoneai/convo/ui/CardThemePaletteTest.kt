package com.phoneai.convo.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardThemePaletteTest {
    private val light = CardThemePalette(
        background = "#010101",
        surface = "#020202",
        surfaceContainer = "#030303",
        onSurface = "#040404",
        onSurfaceVariant = "#050505",
        primary = "#111111",
        onPrimary = "#121212",
        primaryContainer = "#131313",
        onPrimaryContainer = "#141414",
        secondary = "#151515",
        outline = "#161616",
        outlineVariant = "#171717",
        error = "#181818",
        errorContainer = "#191919",
        onErrorContainer = "#1a1a1a",
    )

    private val dark = CardThemePalette(
        background = "#e10101",
        surface = "#e20202",
        surfaceContainer = "#e30303",
        onSurface = "#e40404",
        onSurfaceVariant = "#e50505",
        primary = "#f11111",
        onPrimary = "#f21212",
        primaryContainer = "#f31313",
        onPrimaryContainer = "#f41414",
        secondary = "#f51515",
        outline = "#f61616",
        outlineVariant = "#f71717",
        error = "#f81818",
        errorContainer = "#f91919",
        onErrorContainer = "#fafafa",
    )

    @Test fun injectsCustomPalettesIntoRootAdaptiveMediaAndDarkThemeBlocks() {
        val document = buildCardDocument(
            html = "<p>hello</p>",
            reserveToolbarSpace = false,
            darkTheme = null,
            lightPalette = light,
            darkPalette = dark,
        )

        val mediaIndex = document.indexOf("@media (prefers-color-scheme:dark)")
        val darkThemeIndex = document.indexOf(":root[data-phoneai-theme='dark']")
        assertTrue(mediaIndex > 0)
        assertTrue(darkThemeIndex > mediaIndex)

        val rootBlock = document.substring(0, mediaIndex)
        val mediaBlock = document.substring(mediaIndex, darkThemeIndex)
        val darkThemeBlock = document.substring(darkThemeIndex, document.indexOf("html,body"))

        assertTrue(rootBlock.contains("--phoneai-background:${light.background};"))
        assertTrue(rootBlock.contains("--phoneai-surface-container:${light.surfaceContainer};"))
        assertTrue(rootBlock.contains("--phoneai-primary:${light.primary};"))
        assertTrue(rootBlock.contains("--phoneai-on-primary-container:${light.onPrimaryContainer};"))
        assertTrue(rootBlock.contains("--phoneai-on-error-container:${light.onErrorContainer};"))

        assertTrue(mediaBlock.contains("--phoneai-background:${dark.background};"))
        assertTrue(mediaBlock.contains("--phoneai-primary:${dark.primary};"))
        assertTrue(mediaBlock.contains("--phoneai-on-error-container:${dark.onErrorContainer};"))

        assertTrue(darkThemeBlock.contains("--phoneai-background:${dark.background};"))
        assertTrue(darkThemeBlock.contains("--phoneai-primary:${dark.primary};"))
        assertTrue(darkThemeBlock.contains("--phoneai-on-error-container:${dark.onErrorContainer};"))

        assertFalse(document.contains("#4f46e5"))
        assertFalse(document.contains("#a5b4fc"))
        assertFalse(document.contains("#e0e7ff"))
        assertFalse(document.contains("#3730a3"))
    }

    @Test fun preservesDefaultPalettesWhenNoCustomPalettePassed() {
        val document = buildCardDocument("<p>hello</p>", reserveToolbarSpace = true, darkTheme = null)

        val mediaIndex = document.indexOf("@media (prefers-color-scheme:dark)")
        val darkThemeIndex = document.indexOf(":root[data-phoneai-theme='dark']")
        assertTrue(mediaIndex > 0)
        assertTrue(darkThemeIndex > mediaIndex)

        val rootBlock = document.substring(0, mediaIndex)
        val mediaBlock = document.substring(mediaIndex, darkThemeIndex)
        val darkThemeBlock = document.substring(darkThemeIndex, document.indexOf("html,body"))

        assertTrue(rootBlock.contains("--phoneai-primary:${DEFAULT_LIGHT_CARD_PALETTE.primary};"))
        assertTrue(rootBlock.contains("--phoneai-primary-container:${DEFAULT_LIGHT_CARD_PALETTE.primaryContainer};"))
        assertTrue(rootBlock.contains("--phoneai-on-surface:${DEFAULT_LIGHT_CARD_PALETTE.onSurface};"))
        assertTrue(mediaBlock.contains("--phoneai-primary:${DEFAULT_DARK_CARD_PALETTE.primary};"))
        assertTrue(darkThemeBlock.contains("--phoneai-primary:${DEFAULT_DARK_CARD_PALETTE.primary};"))
        assertTrue(darkThemeBlock.contains("--phoneai-background:${DEFAULT_DARK_CARD_PALETTE.background};"))
        assertTrue(document.contains("#4f46e5"))
        assertTrue(document.contains("#a5b4fc"))
        assertTrue(document.contains("padding-top:44px"))
    }
}
