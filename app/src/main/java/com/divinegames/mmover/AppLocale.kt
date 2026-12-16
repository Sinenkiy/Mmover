package com.divinegames.mmover

import android.content.Context
import androidx.core.os.ConfigurationCompat
import java.util.Locale

/** Configuration.locales was added in API 24; retain the selected app locale on Android 5. */
internal val Context.appLocale: Locale
    get() = ConfigurationCompat.getLocales(resources.configuration)[0] ?: Locale.getDefault()
