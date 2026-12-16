package com.divinegames.mmover.diagnostics

import android.content.Context
import android.os.Handler
import android.os.Looper
import ru.rustore.sdk.review.RuStoreReviewManagerFactory
import ru.rustore.sdk.review.model.ReviewInfo

/** Real SDK, using the application's actual package and signature. No custom form or store link. */
internal class NativeDiagnosticReviewClient(context: Context) : DiagnosticReviewClient {
    private val appContext = context.applicationContext
    private val manager by lazy { RuStoreReviewManagerFactory.create(appContext) }
    private val handler = Handler(Looper.getMainLooper())
    private var closed = false
    private class NativeTicket(val info: ReviewInfo) : DiagnosticReviewClient.Ticket

    override fun prepare(onReady: (DiagnosticReviewClient.Ticket) -> Unit, onError: (String) -> Unit) {
        manager.requestReviewFlow()
            .addOnSuccessListener { info -> dispatch { onReady(NativeTicket(info)) } }
            .addOnFailureListener { error -> dispatch { onError(errorNames(error)) } }
    }

    override fun launch(ticket: DiagnosticReviewClient.Ticket, onDone: () -> Unit, onError: (String) -> Unit) {
        manager.launchReviewFlow((ticket as NativeTicket).info)
            .addOnSuccessListener { dispatch(onDone) }
            .addOnFailureListener { error -> dispatch { onError(errorNames(error)) } }
    }

    private fun errorNames(error: Throwable): String =
        generateSequence(error) { it.cause }.take(4).map { it.javaClass.simpleName }.distinct().joinToString(" → ")

    private fun dispatch(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (!closed) action()
        } else handler.post { if (!closed) action() }
    }

    override fun close() {
        closed = true
        handler.removeCallbacksAndMessages(null)
    }
}
