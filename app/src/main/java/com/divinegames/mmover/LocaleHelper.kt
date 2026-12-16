package com.divinegames.mmover

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.core.content.edit
import androidx.core.os.ConfigurationCompat
import androidx.preference.PreferenceManager
import java.util.Locale

object LocaleHelper {

    private const val SELECTED_LANGUAGE = "Locale.Helper.Selected.Language"
    const val SYSTEM_LANGUAGE = AppLanguagePolicy.SYSTEM

    fun onAttach(context: Context): Context {
        return updateContextLocale(context, effectiveLocale(context))
    }

    /** Returns the user's choice, including system, rather than its resolved language. */
    fun getLanguage(context: Context): String {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        return AppLanguagePolicy.selection(prefs.getString(SELECTED_LANGUAGE, null))
    }

    fun getEffectiveLanguage(context: Context): String = effectiveLocale(context).language

    /**
     * Вызывать только когда пользователь ЯВНО выбрал новый язык в настройках.
     * Эта функция сохраняет язык и возвращает context с новой локалью.
     */
    fun setNewLocale(context: Context, language: String): Context {
        persistLanguage(context, AppLanguagePolicy.selection(language))
        return updateContextLocale(context, effectiveLocale(context))
    }

    /**
     * Только применяет локаль к context, ничего не сохраняя.
     */
    private fun updateContextLocale(context: Context, locale: Locale): Context {
        Locale.setDefault(locale)

        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)

        return context.createConfigurationContext(config)
    }

    private fun effectiveLocale(context: Context): Locale {
        // Locale.getDefault() is changed by manual app selections. System resources
        // retain the actual device locale, including on API 21 and 22.
        val systemLocale = ConfigurationCompat.getLocales(Resources.getSystem().configuration)[0]
            ?: Locale.ENGLISH
        val selection = getLanguage(context)
        val language = AppLanguagePolicy.effectiveLanguage(selection, systemLocale.language)
        return if (selection == SYSTEM_LANGUAGE && systemLocale.language == language) {
            systemLocale
        } else Locale.forLanguageTag(language)
    }

    private fun persistLanguage(context: Context, language: String) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        prefs.edit { putString(SELECTED_LANGUAGE, language) }
    }
}
