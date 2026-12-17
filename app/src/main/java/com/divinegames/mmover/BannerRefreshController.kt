package com.divinegames.mmover

/** Shared across screen instances; contains no Activity, View or SDK references. */
internal class BannerTimingState(
    var nextAllowedMs: Long = 0,
    var retryDelayMs: Long = MIN_INTERVAL_MS,
    private val persist: (Long, Long) -> Unit = { _, _ -> }
) {
    fun save() = persist(nextAllowedMs, retryDelayMs)

    companion object {
        const val MIN_INTERVAL_MS = 60_000L

        fun restoreDeadline(saved: Long?, savedBoot: Int, currentBoot: Int, nowMs: Long): Long = when {
            saved == null -> 0L
            currentBoot >= 0 && currentBoot == savedBoot -> saved
            else -> nowMs + MIN_INTERVAL_MS
        }
    }
}

/** One queue per slot for initial loads, refreshes and retries. Main-thread only. */
internal class BannerRefreshController(
    private val scheduler: TaskScheduler,
    private val timing: BannerTimingState,
    private val sdkOwnsRefresh: Boolean,
    private val canLoad: () -> Boolean,
    private val load: () -> Unit
) {
    private var active = false
    private var pausedAtMs: Long? = null
    private var closed = false
    private var inFlight = false
    // The SDK handles refreshes once the sticky banner has content. A failed
    // first request can otherwise leave an empty slot for the entire screen.
    private var initialAttempts = 0
    private var hasContent = false
    private var generation = 0
    private var cancelPending: (() -> Unit)? = null

    fun resume() {
        if (closed || (active && cancelPending != null)) return
        val pausedAt = pausedAtMs
        pausedAtMs = null
        active = true
        // One final chance for an empty sticky slot, only on a real return after
        // both the minimum time away and the shared failure backoff have elapsed.
        val now = scheduler.nowMs
        val allowFinalRetry = pausedAt != null &&
            now - pausedAt >= BannerTimingState.MIN_INTERVAL_MS && now >= timing.nextAllowedMs
        schedule(allowFinalRetry)
    }

    fun pause() {
        if (active) pausedAtMs = scheduler.nowMs
        active = false
        cancel()
    }

    fun close() {
        pause()
        closed = true
    }

    fun loaded() {
        if (closed) return
        hasContent = true
        inFlight = false
        timing.retryDelayMs = BannerTimingState.MIN_INTERVAL_MS
        deferFromNow(BannerTimingState.MIN_INTERVAL_MS)
        schedule()
    }

    fun impression() {
        if (closed) return
        hasContent = true
        deferFromNow(BannerTimingState.MIN_INTERVAL_MS)
        schedule()
    }

    fun failed() {
        if (closed) return
        inFlight = false
        deferFromNow(timing.retryDelayMs)
        timing.retryDelayMs = (timing.retryDelayMs * 2).coerceAtMost(300_000L)
        timing.save()
        schedule()
    }

    private fun deferFromNow(delayMs: Long) {
        timing.nextAllowedMs = maxOf(timing.nextAllowedMs, scheduler.nowMs + delayMs)
        timing.save()
    }

    private fun schedule(allowFinalRetry: Boolean = false) {
        cancel()
        if (!active || closed || inFlight) return
        val limit = if (allowFinalRetry) MAX_INITIAL_ATTEMPTS + 1 else MAX_INITIAL_ATTEMPTS
        if (sdkOwnsRefresh && (hasContent || initialAttempts >= limit)) return
        val token = generation
        cancelPending = scheduler.schedule((timing.nextAllowedMs - scheduler.nowMs).coerceAtLeast(0)) task@{
            if (closed || !active || token != generation) return@task
            cancelPending = null
            if (scheduler.nowMs < timing.nextAllowedMs) {
                schedule() // Another screen/callback may have extended the shared deadline.
            } else if (canLoad()) {
                if (sdkOwnsRefresh) initialAttempts++
                inFlight = true
                deferFromNow(BannerTimingState.MIN_INTERVAL_MS)
                load()
            }
        }
    }

    private fun cancel() {
        generation++
        cancelPending?.invoke()
        cancelPending = null
    }

    private companion object {
        const val MAX_INITIAL_ATTEMPTS = 3 // Initial request and up to two delayed retries.
    }
}
