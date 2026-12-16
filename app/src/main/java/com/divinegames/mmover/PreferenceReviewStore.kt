package com.divinegames.mmover

import android.content.Context
import androidx.core.content.edit
import androidx.preference.PreferenceManager

internal class PreferenceReviewStore(context: Context) : ReviewStore {
    private val prefs = context.applicationContext.getSharedPreferences("review_prompt", Context.MODE_PRIVATE)
    private val legacy = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
    override val optedOut: Boolean get() = legacy.getBoolean("never_show_rating", false)

    override fun read() = ReviewRecord(
        sessions = prefs.getLong("sessions", 0),
        usageMs = prefs.getLong("usage_ms", 0),
        firstDay = prefs.getString("first_day", "").orEmpty(),
        multipleDays = prefs.getBoolean("multiple_days", false),
        attempts = prefs.getString("attempts", "").orEmpty().split(',').mapNotNull(String::toLongOrNull),
        attemptCount = prefs.getInt("attempt_count", 0),
        sessionsAtAttempt = prefs.getLong("sessions_at_attempt", 0),
        nextRequestAt = prefs.getLong("next_request_at", 0),
        adQuietUntil = prefs.getLong("ad_quiet_until", 0),
        alreadyReviewed = prefs.getBoolean("already_reviewed", false)
    )

    override fun write(record: ReviewRecord) {
        prefs.edit {
            putLong("sessions", record.sessions).putLong("usage_ms", record.usageMs)
            putString("first_day", record.firstDay).putBoolean("multiple_days", record.multipleDays)
            putString("attempts", record.attempts.joinToString(",")).putInt("attempt_count", record.attemptCount)
            putLong("sessions_at_attempt", record.sessionsAtAttempt).putLong("next_request_at", record.nextRequestAt)
            putLong("ad_quiet_until", record.adQuietUntil).putBoolean("already_reviewed", record.alreadyReviewed)
        }
    }
}
