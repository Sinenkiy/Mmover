package com.divinegames.mmover

import java.util.Locale

/** Keeps a language choice separate from the device language it currently resolves to. */
object AppLanguagePolicy {
    const val SYSTEM = "system"
    const val FALLBACK = "en"
    val supportedLanguages = setOf("en", "ru", "de", "fr")

    fun selection(stored: String?): String {
        if (stored.isNullOrBlank()) return SYSTEM
        val normalized = stored.trim().lowercase(Locale.ROOT)
        if (normalized == SYSTEM) return SYSTEM
        return languageCode(normalized).takeIf { it in supportedLanguages } ?: FALLBACK
    }

    fun effectiveLanguage(stored: String?, systemLanguage: String): String {
        val selected = selection(stored)
        return if (selected == SYSTEM) {
            languageCode(systemLanguage).takeIf { it in supportedLanguages } ?: FALLBACK
        } else selected
    }

    private fun languageCode(value: String): String =
        value.trim().substringBefore('-').substringBefore('_').lowercase(Locale.ROOT)
}
