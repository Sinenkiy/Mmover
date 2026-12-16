package com.divinegames.mmover

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import ru.rustore.sdk.review.RuStoreReviewManagerFactory
import ru.rustore.sdk.review.errors.RuStoreReviewExists
import ru.rustore.sdk.review.errors.RuStoreRequestLimitReached
import ru.rustore.sdk.core.exception.RuStoreNotInstalledException
import ru.rustore.sdk.core.exception.RuStoreOutdatedException
import ru.rustore.sdk.core.exception.RuStoreUserUnauthorizedException
import ru.rustore.sdk.review.model.ReviewInfo

/** Created lazily, only after eligibility; SDK never holds the Activity. No automatic store/browser fallback. */
@androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.M)
internal class RuStoreReviewGateway(
    context: Context,
    private val detailedErrors: Boolean = false
) : ReviewGateway {
    private val appContext = context.applicationContext
    private val manager by lazy { RuStoreReviewManagerFactory.create(appContext) }
    private val handler = Handler(Looper.getMainLooper())
    private var closed = false
    private var readyCallback: ((ReviewGateway.PreparedReview) -> Unit)? = null
    private var failureCallback: ((ReviewFailure) -> Unit)? = null
    private var finishedCallback: ((ReviewFailure?) -> Unit)? = null
    private var requestId = 0
    private class Ticket(val info: ReviewInfo) : ReviewGateway.PreparedReview

    override fun prepare(onReady: (ReviewGateway.PreparedReview) -> Unit, onFailure: (ReviewFailure) -> Unit) {
        if (closed) return
        val id = ++requestId
        readyCallback = onReady
        failureCallback = onFailure
        try {
            manager.requestReviewFlow()
                .addOnSuccessListener { info -> dispatch {
                    if (id == requestId) {
                        val callback = readyCallback
                        readyCallback = null; failureCallback = null
                        callback?.invoke(Ticket(info))
                    }
                } }
                .addOnFailureListener { error -> preparationFailed(id, error) }
        } catch (error: Exception) { preparationFailed(id, error) }
    }

    private fun preparationFailed(id: Int, error: Throwable) = dispatch {
        if (id == requestId) {
            val callback = failureCallback
            readyCallback = null; failureCallback = null
            callback?.invoke(classify(error))
        }
    }

    override fun launch(review: ReviewGateway.PreparedReview, onFinished: (ReviewFailure?) -> Unit) {
        if (closed) return
        finishedCallback = onFinished
        try {
            manager.launchReviewFlow((review as Ticket).info)
                .addOnSuccessListener { finish(null) }
                .addOnFailureListener { finish(classify(it)) }
        } catch (error: Exception) { finish(classify(error)) }
    }

    private fun finish(failure: ReviewFailure?) = dispatch {
        val callback = finishedCallback
        finishedCallback = null
        callback?.invoke(failure)
    }

    private fun classify(error: Throwable): ReviewFailure {
        // No personal data or SDK payload in logs; errors are intentionally invisible to users.
        Log.d("RuStoreReview", "Review unavailable: ${error.javaClass.simpleName}")
        return classifyFailure(error, detailedErrors)
    }

    internal companion object {
        fun classifyFailure(error: Throwable, detailed: Boolean = false): ReviewFailure {
            // Preserve the automatic flow. Detailed reasons are opt-in for the manual button.
            if (!detailed) return if (error is RuStoreReviewExists)
                ReviewFailure.ALREADY_REVIEWED else ReviewFailure.UNAVAILABLE
            return generateSequence(error) { it.cause }.take(4).map { cause ->
                when (cause) {
                    is RuStoreReviewExists -> ReviewFailure.ALREADY_REVIEWED
                    is RuStoreRequestLimitReached -> ReviewFailure.RATE_LIMITED
                    is RuStoreNotInstalledException -> ReviewFailure.STORE_MISSING
                    is RuStoreUserUnauthorizedException -> ReviewFailure.LOGIN_REQUIRED
                    is RuStoreOutdatedException -> ReviewFailure.STORE_OUTDATED
                    else -> ReviewFailure.UNAVAILABLE
                }
            }.firstOrNull { it != ReviewFailure.UNAVAILABLE } ?: ReviewFailure.UNAVAILABLE
        }
    }

    private fun dispatch(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) { if (!closed) action() }
        else handler.post { if (!closed) action() }
    }

    override fun close() {
        closed = true
        readyCallback = null; failureCallback = null; finishedCallback = null
        handler.removeCallbacksAndMessages(null)
    }
}
