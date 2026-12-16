package com.divinegames.mmover

import android.content.Context
import android.os.Build

internal fun createLifetimePurchases(context: Context): LifetimePurchases = LifetimePurchases(
    productId = "no_ads_forever",
    backend = HttpPurchaseBackend(BuildConfig.PURCHASE_BASE_URL, BuildConfig.PURCHASE_ENVIRONMENT),
    store = SecurePurchaseJournal(context.applicationContext, BuildConfig.PURCHASE_ENVIRONMENT),
    scheduler = MainThreadScheduler(),
    environment = BuildConfig.PURCHASE_ENVIRONMENT,
    deviceLabel = (Build.MANUFACTURER + " " + Build.MODEL).filter { it.code >= 32 }.trim().take(64).ifBlank { "Android" }
)
