package com.phoneai.convo.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.phoneai.convo.llm.AppSettings
import java.util.Locale

/**
 * Registry of built-in UI language packs.
 * Adding a new language pack only requires registering a new entry here.
 */
enum class AppLanguage(
    val code: String,
    val nativeName: String,
) {
    ENGLISH(AppSettings.LANGUAGE_EN, "English"),
    CHINESE(AppSettings.LANGUAGE_ZH, "简体中文");

    companion object {
        val DEFAULT = ENGLISH

        fun fromCode(code: String?): AppLanguage? {
            if (code.isNullOrBlank()) return null
            val normalized = code.trim().lowercase(Locale.ROOT)
            return entries.firstOrNull { it.code == normalized }
        }
    }
}

object AppLocale {
    var mode by mutableStateOf(AppSettings.LANGUAGE_SYSTEM)
        private set

    fun supportedLanguages(): List<AppLanguage> = AppLanguage.entries

    fun syncFromSettings(context: Context) {
        mode = AppSettings(context).appLanguage
    }

    fun setLanguage(context: Context, newMode: String) {
        AppSettings(context).appLanguage = newMode
        mode = newMode
    }

    /**
     * Resolves the active language pack:
     * 1. Explicit user selection if it matches a registered language pack.
     * 2. In system mode, scans the device's ordered preferred LocaleList and picks
     *    the first language that matches a registered language pack.
     * 3. Falls back to [AppLanguage.ENGLISH] if none of the system locales are installed.
     */
    fun resolve(context: Context, selectedMode: String = mode): AppLanguage {
        if (selectedMode != AppSettings.LANGUAGE_SYSTEM) {
            return AppLanguage.fromCode(selectedMode) ?: AppLanguage.DEFAULT
        }
        val locales = context.resources.configuration.locales
        for (i in 0 until locales.size()) {
            val match = AppLanguage.fromCode(locales[i]?.language)
            if (match != null) return match
        }
        return AppLanguage.fromCode(Locale.getDefault().language) ?: AppLanguage.DEFAULT
    }

    fun isChinese(context: Context, selectedMode: String = mode): Boolean =
        resolve(context, selectedMode) == AppLanguage.CHINESE

    fun tr(context: Context, zh: String, en: String): String =
        if (resolve(context) == AppLanguage.CHINESE) zh else en
}

val LocalAppLanguage = compositionLocalOf { AppLanguage.DEFAULT }
val LocalIsChinese = compositionLocalOf { false }

@Composable
fun tr(zh: String, en: String): String =
    when (LocalAppLanguage.current) {
        AppLanguage.CHINESE -> zh
        AppLanguage.ENGLISH -> en
    }
