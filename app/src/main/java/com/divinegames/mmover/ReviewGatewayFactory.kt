package com.divinegames.mmover

import android.content.Context
import android.os.Build

/** Do not load or initialize any RuStore SDK class on Android 5.x. */
internal fun createReviewGateway(context: Context, detailedErrors: Boolean = false): ReviewGateway =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        RuStoreReviewGateway(context, detailedErrors)
    } else {
        UnsupportedReviewGateway()
    }

internal class UnsupportedReviewGateway : ReviewGateway {
    private var closed = false
    override fun prepare(onReady: (ReviewGateway.PreparedReview) -> Unit, onFailure: (ReviewFailure) -> Unit) {
        if (!closed) onFailure(ReviewFailure.UNSUPPORTED_OS)
    }
    override fun launch(review: ReviewGateway.PreparedReview, onFinished: (ReviewFailure?) -> Unit) {
        if (!closed) onFinished(ReviewFailure.UNSUPPORTED_OS)
    }
    override fun close() { closed = true }
}
