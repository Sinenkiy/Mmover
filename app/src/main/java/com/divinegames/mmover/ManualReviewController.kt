package com.divinegames.mmover

internal enum class ManualReviewPhase { IDLE, PREPARING, LAUNCHED, STORE_OPENED, FAILED, TIMED_OUT }
internal data class ManualReviewState(
    val phase: ManualReviewPhase = ManualReviewPhase.IDLE,
    val failure: ReviewFailure? = null
) {
    val busy: Boolean get() = phase == ManualReviewPhase.PREPARING || phase == ManualReviewPhase.LAUNCHED
}

/** Explicit user action bypasses automatic eligibility, but postpones automatic reminders. */
internal class ManualReviewController(
    private val policy: ReviewPolicy,
    private val scheduler: TaskScheduler,
    private val gateway: ReviewGateway,
    private val onChanged: (ManualReviewState) -> Unit,
    private val openStore: () -> Boolean = { false },
    private val nativeReviewAvailable: Boolean = true
) {
    var state = ManualReviewState()
        private set
    private var foreground = false
    private var closed = false
    private var generation = 0
    private var cancelTimeout: (() -> Unit)? = null

    fun setForeground(value: Boolean) {
        foreground = value
        if (!closed && !value && state.phase == ManualReviewPhase.PREPARING) {
            generation++
            clearTimeout()
            publish(ManualReviewState())
        }
    }

    fun request() {
        if (closed || !foreground || state.busy) return
        if (policy.isAlreadyReviewed()) {
            publish(ManualReviewState(ManualReviewPhase.FAILED, ReviewFailure.ALREADY_REVIEWED))
            return
        }
        val token = ++generation
        policy.requestStarted()
        // A side-by-side test package is not the app published in RuStore.
        // Its explicit review button should open the published application's page.
        if (!nativeReviewAvailable) {
            openStoreOrPublish(ManualReviewState(ManualReviewPhase.FAILED, ReviewFailure.UNAVAILABLE))
            return
        }
        publish(ManualReviewState(ManualReviewPhase.PREPARING))
        cancelTimeout = scheduler.schedule(15_000) {
            if (valid(token, ManualReviewPhase.PREPARING)) {
                cancelTimeout = null
                generation++
                openStoreOrPublish(ManualReviewState(ManualReviewPhase.TIMED_OUT))
            }
        }
        try {
            gateway.prepare(onReady = { review ->
                if (foreground && valid(token, ManualReviewPhase.PREPARING)) {
                    clearTimeout()
                    policy.launchStarted()
                    // The SDK can pause our Activity synchronously during launch.
                    publish(ManualReviewState(ManualReviewPhase.LAUNCHED))
                    try {
                        gateway.launch(review) { finish(token, ManualReviewPhase.LAUNCHED, it) }
                    } catch (_: Exception) {
                        finish(token, ManualReviewPhase.LAUNCHED, ReviewFailure.UNAVAILABLE)
                    }
                }
            }, onFailure = { finish(token, ManualReviewPhase.PREPARING, it) })
        } catch (_: Exception) {
            finish(token, ManualReviewPhase.PREPARING, ReviewFailure.UNAVAILABLE)
        }
    }

    private fun valid(token: Int, phase: ManualReviewPhase) =
        !closed && generation == token && state.phase == phase

    private fun finish(token: Int, phase: ManualReviewPhase, failure: ReviewFailure?) {
        if (!valid(token, phase)) return
        clearTimeout()
        failure?.let(policy::failed)
        if (failure != null && failure != ReviewFailure.ALREADY_REVIEWED) {
            openStoreOrPublish(ManualReviewState(ManualReviewPhase.FAILED, failure))
            return
        }
        // Successful completion does not prove that a rating was submitted.
        publish(if (failure == null) ManualReviewState() else ManualReviewState(ManualReviewPhase.FAILED, failure))
    }

    private fun openStoreOrPublish(fallback: ManualReviewState) {
        // Never navigate after the user left, even if a native callback arrives later.
        if (!foreground) {
            publish(fallback)
            return
        }
        // Consume this response before navigation, which can synchronously pause the Activity.
        publish(ManualReviewState(ManualReviewPhase.STORE_OPENED))
        val opened = try { openStore() } catch (_: Exception) { false }
        if (!opened && !closed) publish(fallback)
    }

    private fun clearTimeout() { cancelTimeout?.invoke(); cancelTimeout = null }
    private fun publish(value: ManualReviewState) { state = value; onChanged(value) }

    fun close() {
        if (closed) return
        closed = true
        generation++
        clearTimeout()
        gateway.close()
    }
}
