package com.divinegames.mmover

import android.content.res.Configuration
import android.content.res.Resources
import androidx.core.os.ConfigurationCompat
import androidx.preference.DropDownPreference
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SystemLanguageTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun unsetChoiceFollowsSystemAndExistingManualChoiceIsNotOverwritten() = withPreferences {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit().remove("Locale.Helper.Selected.Language").commit()
        val systemLanguage = ConfigurationCompat.getLocales(Resources.getSystem().configuration)[0]!!.language
        assertEquals("system", LocaleHelper.getLanguage(context))
        assertEquals(AppLanguagePolicy.effectiveLanguage("system", systemLanguage), LocaleHelper.onAttach(context).appLocale.language)
        assertFalse(prefs.contains("Locale.Helper.Selected.Language"))

        prefs.edit().putString("Locale.Helper.Selected.Language", "ru").commit()
        assertEquals("ru", LocaleHelper.onAttach(context).appLocale.language)
        assertEquals("ru", prefs.getString("Locale.Helper.Selected.Language", null))
    }

    @Test fun systemChoiceIsPersistedAndNotReplacedByTheResolvedLanguage() = withPreferences {
        LocaleHelper.setNewLocale(context, "de")
        val systemLanguage = ConfigurationCompat.getLocales(Resources.getSystem().configuration)[0]!!.language
        val expected = AppLanguagePolicy.effectiveLanguage("system", systemLanguage)
        val localized = LocaleHelper.setNewLocale(context, LocaleHelper.SYSTEM_LANGUAGE)
        assertEquals(expected, localized.appLocale.language)
        assertEquals("system", LocaleHelper.getLanguage(context))

        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            fun assertSelection(activity: SettingsActivity) {
                activity.supportFragmentManager.executePendingTransactions()
                val fragment = activity.supportFragmentManager.findFragmentById(android.R.id.content) as SettingsFragment
                val preference = fragment.findPreference<DropDownPreference>("language")!!
                assertEquals("system", preference.value)
                assertEquals(activity.getString(R.string.language_system), preference.entries.first().toString())
                assertEquals(listOf("system", "en", "ru", "de", "fr"), preference.entryValues.map { it.toString() })
                assertEquals(expected, activity.appLocale.language)
            }
            scenario.onActivity(::assertSelection)
            scenario.recreate()
            scenario.onActivity(::assertSelection)
        }
        assertEquals("system", LocaleHelper.getLanguage(context))
    }

    @Test fun systemChangesAreReadFreshAndExplicitLanguageRemainsPreferred() = withPreferences {
        val system = Resources.getSystem()
        val original = Configuration(system.configuration)
        fun setSystemLanguage(tag: String) {
            val config = Configuration(original).apply { setLocale(Locale.forLanguageTag(tag)) }
            @Suppress("DEPRECATION")
            system.updateConfiguration(config, system.displayMetrics)
        }
        try {
            LocaleHelper.setNewLocale(context, "system")
            setSystemLanguage("ru-RU")
            assertEquals("ru", LocaleHelper.onAttach(context).appLocale.language)
            setSystemLanguage("de-DE")
            assertEquals("de", LocaleHelper.onAttach(context).appLocale.language)
            setSystemLanguage("ja-JP")
            assertEquals("en", LocaleHelper.onAttach(context).appLocale.language)
            assertEquals("system", LocaleHelper.getLanguage(context))

            LocaleHelper.setNewLocale(context, "de")
            setSystemLanguage("fr-FR")
            assertEquals("de", LocaleHelper.onAttach(context).appLocale.language)
            assertEquals("de", LocaleHelper.getLanguage(context))
        } finally {
            @Suppress("DEPRECATION")
            system.updateConfiguration(original, system.displayMetrics)
        }
    }

    private fun withPreferences(block: () -> Unit) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val keys = listOf("Locale.Helper.Selected.Language", "language")
        val saved = keys.associateWith { prefs.getString(it, null) }
        val processLocale = Locale.getDefault()
        try {
            block()
        } finally {
            prefs.edit().apply {
                saved.forEach { (key, value) -> if (value == null) remove(key) else putString(key, value) }
            }.commit()
            Locale.setDefault(processLocale)
        }
    }
}
