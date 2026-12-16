package com.divinegames.mmover

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class AppLanguagePolicyTest {
    @Test fun defaultAndSystemChoiceFollowCurrentDeviceLanguageWithoutChangingSelection() {
        for (selection in listOf(null, "", " ", AppLanguagePolicy.SYSTEM)) {
            assertEquals(AppLanguagePolicy.SYSTEM, AppLanguagePolicy.selection(selection))
            assertEquals("ru", AppLanguagePolicy.effectiveLanguage(selection, "ru"))
            assertEquals("de", AppLanguagePolicy.effectiveLanguage(selection, "de"))
            assertEquals(AppLanguagePolicy.SYSTEM, AppLanguagePolicy.selection(selection))
        }
    }

    @Test fun onlyCurrentRuStoreLanguagesAreSupported() {
        assertEquals(setOf("en", "ru", "de", "fr"), AppLanguagePolicy.supportedLanguages)
        for (language in listOf("ar", "es", "pt", "tr")) {
            assertEquals("en", AppLanguagePolicy.selection(language))
            assertEquals("en", AppLanguagePolicy.effectiveLanguage("system", language))
        }
    }

    @Test fun unsupportedSystemLanguageUsesEnglish() {
        assertEquals("en", AppLanguagePolicy.effectiveLanguage("system", "hi"))
        assertEquals("en", AppLanguagePolicy.effectiveLanguage("system", "ja-JP"))
        assertEquals("en", AppLanguagePolicy.effectiveLanguage("system", ""))
    }

    @Test fun explicitChoiceAlwaysWinsOverSystemChanges() {
        for (language in AppLanguagePolicy.supportedLanguages) {
            assertEquals(language, AppLanguagePolicy.selection(language))
            assertEquals(language, AppLanguagePolicy.effectiveLanguage(language, "ru"))
            assertEquals(language, AppLanguagePolicy.effectiveLanguage(language, "hi"))
        }
    }

    @Test fun systemVariantsResolveToSupportedLanguageAndInvalidSavedCodeFallsBack() {
        assertEquals("fr", AppLanguagePolicy.effectiveLanguage("system", "fr-CA"))
        assertEquals("de", AppLanguagePolicy.selection("DE_de"))
        assertEquals("ru", AppLanguagePolicy.selection(" ru-RU "))
        assertEquals("system", AppLanguagePolicy.selection("SYSTEM"))
        assertEquals("system", AppLanguagePolicy.selection("  "))
        assertEquals("en", AppLanguagePolicy.effectiveLanguage("system", "pt-BR"))
        assertEquals("en", AppLanguagePolicy.effectiveLanguage("unknown", "de"))
    }

    @Test fun selectionDoesNotDependOnProcessDefaultLocale() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr"))
            assertEquals("en", AppLanguagePolicy.effectiveLanguage("system", "EN-US"))
            assertEquals("ru", AppLanguagePolicy.effectiveLanguage("ru", "de"))
        } finally {
            Locale.setDefault(original)
        }
    }
}
