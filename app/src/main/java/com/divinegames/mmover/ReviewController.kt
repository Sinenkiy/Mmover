package com.divinegames.mmover

internal enum class ReviewFailure {
    ALREADY_REVIEWED, UNAVAILABLE, RATE_LIMITED, STORE_MISSING, LOGIN_REQUIRED, STORE_OUTDATED, UNSUPPORTED_OS
}

/** Native SDK boundary. Callbacks and controller operations run on the main thread. */
internal interface ReviewGateway {
    interface PreparedReview
    fun prepare(onReady: (PreparedReview) -> Unit, onFailure: (ReviewFailure) -> Unit)
    fun launch(review: PreparedReview, onFinished: (ReviewFailure?) -> Unit)
    fun close()
}

internal class ReviewController(
    private val policy: ReviewPolicy,
    private val scheduler: TaskScheduler,
    private val gateway: ReviewGateway,
    private val canShow: () -> Boolean
) {
    private var resumed = false
    private var closed = false
    private var sessionStartedAt: Long? = null
    private var generation = 0
    private var preparing = false
    private var launched = false
    private var cancelTask: (() -> Unit)? = null

    fun onResume() { if (!closed) resumed = true }

    fun onSessionStarted() {
        cancelPending()
        if (resumed && !closed && !launched && sessionStartedAt == null) sessionStartedAt = scheduler.nowMs
    }

    fun onManualStop() {
        val startedAt = sessionStartedAt ?: return
        sessionStartedAt = null
        if (!resumed || closed || launched || !policy.recordSession(scheduler.nowMs - startedAt)) return
        if (!policy.canPrompt()) return
        cancelPending()
        val token = generation
        cancelTask = scheduler.schedule(1000) {
            cancelTask = null
            if (valid(token) && canShow() && policy.canPrompt()) prepare(token)
        }
    }

    private fun valid(token: Int) = !closed && resumed && generation == token && sessionStartedAt == null

    private fun prepare(token: Int) {
        preparing = true
        // Even a missing/outdated store, quota error or cancelled request waits a day before retrying.
        policy.requestStarted()
        cancelTask = scheduler.schedule(15_000) { cancelPending() }
        gateway.prepare(onReady = { review ->
            if (preparing && valid(token)) {
                preparing = false
                cancelTask?.invoke(); cancelTask = null
                if (canShow() && policy.canPrompt(ignoreRequestBackoff = true)) {
                    policy.launchStarted()
                    launched = true
                    gateway.launch(review) { failure ->
                        if (!closed && launched) {
                            launched = false
                            failure?.let(policy::failed)
                            // Completion does not tell us whether the user submitted a rating.
                        }
                    }
                }
            }
        }, onFailure = { failure ->
            if (preparing && valid(token)) {
                preparing = false
                cancelTask?.invoke(); cancelTask = null
                policy.failed(failure)
            }
        })
    }

    /** Invalidate preparation only; never dismiss or interfere with an already launched native form. */
    fun cancelPending() {
        generation++
        preparing = false
        cancelTask?.invoke(); cancelTask = null
    }

    fun onFullscreenAd() {
        if (closed) return
        cancelPending()
        policy.fullscreenAd()
    }

    /** An automatic stop must not prompt, or leave a session clock attached to the next run. */
    fun onAutomaticStop() {
        sessionStartedAt = null
        cancelPending()
    }

    fun onPause() {
        resumed = false
        sessionStartedAt = null // Interrupted sessions are not counted as a manual completion.
        cancelPending()
    }

    fun close() {
        if (closed) return
        onPause()
        closed = true
        gateway.close()
    }
}
