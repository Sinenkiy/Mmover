package com.divinegames.mmover

import java.time.LocalDate

/** Persisted across app updates; no assumption that a completed flow submitted a rating. */
internal data class ReviewRecord(
    val sessions: Long = 0,
    val usageMs: Long = 0,
    val firstDay: String = "",
    val multipleDays: Boolean = false,
    val attempts: List<Long> = emptyList(),
    val attemptCount: Int = 0,
    val sessionsAtAttempt: Long = 0,
    val nextRequestAt: Long = 0,
    val adQuietUntil: Long = 0,
    val alreadyReviewed: Boolean = false
)

internal interface ReviewStore {
    val optedOut: Boolean
    fun read(): ReviewRecord
    fun write(record: ReviewRecord)
}

internal class ReviewPolicy(
    private val store: ReviewStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val day: () -> String = { LocalDate.now().toString() }
) {
    fun recordSession(durationMs: Long): Boolean {
        val record = store.read()
        if (durationMs < MIN_SESSION_MS || store.optedOut || record.alreadyReviewed) return false
        val today = day()
        store.write(record.copy(
            sessions = record.sessions + 1,
            usageMs = record.usageMs + durationMs,
            firstDay = record.firstDay.ifEmpty { today },
            multipleDays = record.multipleDays || (record.firstDay.isNotEmpty() && record.firstDay != today)
        ))
        return true
    }

    fun isAlreadyReviewed(): Boolean = store.read().alreadyReviewed

    fun canPrompt(ignoreRequestBackoff: Boolean = false): Boolean {
        val r = store.read()
        val time = now()
        if (store.optedOut || r.alreadyReviewed || r.sessions < 3 ||
            r.usageMs < 10 * MINUTE || !r.multipleDays || time < r.adQuietUntil) return false
        if (!ignoreRequestBackoff && time < r.nextRequestAt) return false
        // Keep future timestamps too: setting the clock back must not bypass the limits.
        if (r.attempts.count { time - it < YEAR } >= 3) return false
        val last = r.attempts.lastOrNull() ?: return true
        val cooldown = if (r.attemptCount <= 1) 14 * DAY else 60 * DAY
        return time - last >= cooldown && r.sessions - r.sessionsAtAttempt >= 3
    }

    fun requestStarted() {
        store.write(store.read().copy(nextRequestAt = now() + DAY))
    }

    fun launchStarted() {
        val r = store.read()
        val time = now()
        store.write(r.copy(
            attempts = (r.attempts.filter { time - it < YEAR } + time).takeLast(3),
            attemptCount = (r.attemptCount + 1).coerceAtMost(2),
            sessionsAtAttempt = r.sessions
        ))
    }

    fun failed(failure: ReviewFailure) {
        if (failure == ReviewFailure.ALREADY_REVIEWED) {
            store.write(store.read().copy(alreadyReviewed = true))
        }
    }

    fun fullscreenAd() { store.write(store.read().copy(adQuietUntil = now() + 2 * MINUTE)) }

    companion object {
        const val MINUTE = 60_000L
        const val DAY = 24 * 60 * MINUTE
        const val YEAR = 365 * DAY
        const val MIN_SESSION_MS = 2 * MINUTE
    }
}
