package com.divinegames.mmover

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri

internal const val MMOVER_RUSTORE_PACKAGE = "com.divinegames.mmover"
internal fun supportsNativeMmoverReview(applicationId: String): Boolean =
    applicationId == MMOVER_RUSTORE_PACKAGE

/** Explicit manual-review fallback only; the automatic review flow never opens a store or browser. */
internal fun Activity.openMmoverReviewPage(): Boolean {
    val native = Intent(Intent.ACTION_VIEW, "rustore://apps.rustore.ru/app/$MMOVER_RUSTORE_PACKAGE".toUri())
        .setPackage("ru.vk.store")
    val web = Intent(Intent.ACTION_VIEW, "https://www.rustore.ru/catalog/app/$MMOVER_RUSTORE_PACKAGE".toUri())
    for (intent in listOf(native, web)) {
        try {
            startActivity(intent)
            return true
        } catch (_: ActivityNotFoundException) {
            // Try the documented HTTPS page if the store cannot handle its own URI.
        } catch (_: SecurityException) {
            // A restricted handler must not crash the FAQ screen.
        }
    }
    return false
}
