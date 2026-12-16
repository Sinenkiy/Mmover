package com.divinegames.mmover

import org.junit.Assert.*
import org.junit.Test

class ReviewPromptTest {
    private class Store : ReviewStore {
        override var optedOut = false
        var record = ReviewRecord()
        override fun read() = record
        override fun write(record: ReviewRecord) { this.record = record }
    }
    private class Scheduler : TaskScheduler {
        override var nowMs = 0L
        private data class Task(val at: Long, val action: () -> Unit)
        private val tasks = mutableListOf<Task>()
        override fun schedule(delayMs: Long, action: () -> Unit): () -> Unit {
            val task = Task(nowMs + delayMs, action)
            tasks.add(task)
            return { tasks.remove(task) }
        }
        fun advance(ms: Long) {
            val target = nowMs + ms
            while (true) {
                val task = tasks.minByOrNull { it.at }?.takeIf { it.at <= target } ?: break
                tasks.remove(task)
                nowMs = task.at
                task.action()
            }
            nowMs = target
        }
    }
    private class Gateway : ReviewGateway {
        private object Ticket : ReviewGateway.PreparedReview
        var requests = 0
        var launches = 0
        var closed = false
        var autoReady = true
        lateinit var ready: (ReviewGateway.PreparedReview) -> Unit
        lateinit var failure: (ReviewFailure) -> Unit
        lateinit var finish: (ReviewFailure?) -> Unit
        override fun prepare(onReady: (ReviewGateway.PreparedReview) -> Unit, onFailure: (ReviewFailure) -> Unit) {
            requests++; ready = onReady; failure = onFailure
            if (autoReady) respond()
        }
        fun respond() { ready(Ticket) }
        override fun launch(review: ReviewGateway.PreparedReview, onFinished: (ReviewFailure?) -> Unit) {
            launches++; finish = onFinished
        }
        override fun close() { closed = true }
    }
    private val store = Store()
    private val scheduler = Scheduler()
    private val gateway = Gateway()
    private var now = 1_790_000_000_000L
    private var day = "2026-10-25"
    private var canShow = true
    private val policy = ReviewPolicy(store, { now }, { day })
    private val controller = ReviewController(policy, scheduler, gateway) { canShow }.also { it.onResume() }
    private val minute = ReviewPolicy.MINUTE
    private val days = ReviewPolicy.DAY

    private fun eligibleOnNextStop() {
        store.record = ReviewRecord(sessions = 2, usageMs = 8 * minute,
            firstDay = "2026-10-24", multipleDays = true)
    }
    private fun session(ms: Long = 2 * minute) {
        controller.onSessionStarted(); scheduler.advance(ms); controller.onManualStop()
    }
    private fun prompt() { eligibleOnNextStop(); session(); scheduler.advance(1000) }

    @Test fun shortSessionsAndUnmatchedStopsNeverCount() {
        repeat(10) { session(2 * minute - 1); controller.onManualStop() }
        scheduler.advance(20_000)
        assertEquals(0, store.record.sessions)
        assertEquals(0, gateway.requests)
    }

    @Test fun automaticStopDoesNotPromptOrLeakItsDurationIntoNextSession() {
        eligibleOnNextStop()
        val before = store.record
        controller.onSessionStarted()
        scheduler.advance(20 * minute)
        controller.onAutomaticStop()
        scheduler.advance(5000)
        assertEquals(0, gateway.requests)
        assertEquals(before, store.record)
        session(minute) // Too short on its own: must not inherit the preceding automatic session.
        scheduler.advance(5000)
        assertEquals(before, store.record)
        assertEquals(0, gateway.requests)
        session(2 * minute)
        scheduler.advance(1000)
        assertEquals(1, gateway.requests)
    }

    @Test fun firstPromptNeedsThreeSessionsTenMinutesAndTwoDays() {
        session(4 * minute); session(4 * minute)
        assertFalse(policy.canPrompt())
        session(2 * minute)
        assertFalse("Same-day use is insufficient", policy.canPrompt())
        day = "2026-10-26"
        session()
        scheduler.advance(999)
        assertEquals(0, gateway.requests)
        scheduler.advance(1)
        assertEquals(1, gateway.launches)
    }

    @Test fun threeTwoMinuteSessionsNeedMoreTotalUse() {
        session(); day = "2026-10-26"; session(); session()
        assertFalse(policy.canPrompt())
        session(4 * minute); scheduler.advance(1000)
        assertEquals(1, gateway.launches)
    }

    @Test fun oneLongSessionDoesNotReplaceThreeSeparateSessions() {
        session(20 * minute); day = "2026-10-26"; session()
        scheduler.advance(1000)
        assertEquals(0, gateway.requests)
    }

    @Test fun oldOptOutIsHonoredEvenAfterLongUse() {
        eligibleOnNextStop(); store.optedOut = true
        session(); scheduler.advance(1000)
        assertEquals(0, gateway.requests)
        assertEquals(2, store.record.sessions)
    }

    @Test fun automaticCycleDoesNotEndOrMultiplySession() {
        eligibleOnNextStop(); controller.onSessionStarted()
        scheduler.advance(10 * minute)
        assertEquals(2, store.record.sessions)
        assertEquals(0, gateway.requests)
        controller.onManualStop(); controller.onManualStop(); scheduler.advance(1000)
        assertEquals(3, store.record.sessions)
        assertEquals(1, gateway.launches)
    }

    @Test fun duplicateStartDoesNotResetSessionClock() {
        eligibleOnNextStop(); controller.onSessionStarted(); scheduler.advance(minute)
        controller.onSessionStarted(); scheduler.advance(minute)
        controller.onManualStop(); scheduler.advance(1000)
        assertEquals(1, gateway.launches)
    }

    @Test fun restartingCancelsPendingPrompt() {
        eligibleOnNextStop(); session(); controller.onSessionStarted()
        scheduler.advance(1000)
        assertEquals(0, gateway.requests)
    }

    @Test fun dialogOrMenuCancelsPendingPrompt() {
        eligibleOnNextStop(); session(); controller.cancelPending()
        scheduler.advance(1000)
        assertEquals(0, gateway.requests)
    }

    @Test fun backgroundDiscardsRunningSessionAndDoesNotPromptOnResume() {
        eligibleOnNextStop(); controller.onSessionStarted(); scheduler.advance(2 * minute)
        controller.onPause(); controller.onResume(); controller.onManualStop(); scheduler.advance(1000)
        assertEquals(2, store.record.sessions)
        assertEquals(0, gateway.requests)
    }

    @Test fun backgroundCancelsStoppedPendingPrompt() {
        eligibleOnNextStop(); session(); controller.onPause(); controller.onResume()
        scheduler.advance(1000)
        assertEquals(0, gateway.requests)
    }

    @Test fun lostUiAvailabilitySuppressesWithoutQueuingForLater() {
        eligibleOnNextStop(); session(); canShow = false; scheduler.advance(1000)
        canShow = true; scheduler.advance(60_000)
        assertEquals(0, gateway.requests)
    }

    @Test fun latePreparationCannotOpenOverMovement() {
        gateway.autoReady = false; eligibleOnNextStop(); session(); scheduler.advance(1000)
        controller.onSessionStarted(); gateway.respond()
        assertEquals(0, gateway.launches)
    }

    @Test fun latePreparationCannotOpenAfterPauseResume() {
        gateway.autoReady = false; eligibleOnNextStop(); session(); scheduler.advance(1000)
        controller.onPause(); controller.onResume(); gateway.respond()
        assertEquals(0, gateway.launches)
    }

    @Test fun eligibilityAndUiAreRecheckedWhenSdkPreparationFinishes() {
        gateway.autoReady = false; eligibleOnNextStop(); session(); scheduler.advance(1000)
        store.optedOut = true; gateway.respond()
        assertEquals(0, gateway.launches)
    }

    @Test fun preparationTimeoutDiscardsLateResultAndBacksOff() {
        gateway.autoReady = false; eligibleOnNextStop(); session(); scheduler.advance(16_000)
        gateway.respond()
        assertEquals(0, gateway.launches)
        assertFalse(policy.canPrompt())
        assertTrue(store.record.attempts.isEmpty())
    }

    @Test fun missingStoreFailureIsSilentAndWaitsADayWithoutSpendingAttempt() {
        gateway.autoReady = false; eligibleOnNextStop(); session(); scheduler.advance(1000)
        gateway.failure(ReviewFailure.UNAVAILABLE)
        session(); scheduler.advance(1000)
        assertEquals(1, gateway.requests)
        assertTrue(store.record.attempts.isEmpty())
        now += days - 1
        assertFalse(policy.canPrompt())
        now++
        assertTrue(ReviewPolicy(store, { now }, { day }).canPrompt())
    }

    @Test fun alreadyReviewedAtPreparationPermanentlyStopsAutomaticPrompts() {
        gateway.autoReady = false; eligibleOnNextStop(); session(); scheduler.advance(1000)
        gateway.failure(ReviewFailure.ALREADY_REVIEWED)
        now += 2 * ReviewPolicy.YEAR
        assertFalse(ReviewPolicy(store, { now }, { day }).canPrompt())
        assertTrue(store.record.alreadyReviewed)
    }

    @Test fun completionIsNotProofOfRatingAndDuplicateSdkEventsDoNotLaunchTwice() {
        prompt(); gateway.respond()
        assertEquals(1, gateway.launches)
        gateway.finish(null)
        assertFalse(store.record.alreadyReviewed)
        assertEquals(1, store.record.attempts.size)
    }

    @Test fun nativeFlowCanCompleteAfterActivityPauseWithoutBeingClosed() {
        prompt(); controller.onPause()
        assertFalse(gateway.closed)
        gateway.finish(ReviewFailure.ALREADY_REVIEWED)
        assertTrue(store.record.alreadyReviewed)
    }

    @Test fun firstRepeatRequiresFourteenDaysAndThreeNewSessions() {
        prompt(); gateway.finish(null)
        now += 14 * days
        repeat(2) { session() }
        assertFalse(policy.canPrompt())
        session()
        now--
        assertFalse(policy.canPrompt())
        now++
        scheduler.advance(1000)
        assertEquals(2, gateway.launches)
    }

    @Test fun nextRepeatRequiresSixtyDaysAndNoMoreThanThreePerRollingYear() {
        prompt(); gateway.finish(null)
        now += 14 * days; repeat(3) { session() }; scheduler.advance(1000); gateway.finish(null)
        now += 60 * days - 1; repeat(3) { session() }
        assertFalse(policy.canPrompt())
        now++; session(); scheduler.advance(1000); gateway.finish(null)
        assertEquals(3, gateway.launches)
        now += 60 * days; repeat(3) { session() }
        assertFalse(policy.canPrompt())
        now = store.record.attempts.first() + ReviewPolicy.YEAR
        assertTrue(policy.canPrompt())
        session(); scheduler.advance(1000)
        assertEquals(4, gateway.launches)
        assertEquals(3, store.record.attempts.size)
    }

    @Test fun launchFailureAlsoKeepsConservativePromptCooldown() {
        prompt(); gateway.finish(ReviewFailure.UNAVAILABLE)
        repeat(3) { session() }; now += days
        assertFalse(policy.canPrompt())
        assertEquals(1, store.record.attempts.size)
    }

    @Test fun fullscreenAdCancelsPendingAndRequiresQuietTime() {
        eligibleOnNextStop(); session(); controller.onFullscreenAd(); scheduler.advance(1000)
        assertEquals(0, gateway.requests)
        assertFalse(policy.canPrompt())
        now += 2 * minute - 1
        assertFalse(policy.canPrompt())
        now++
        assertTrue(policy.canPrompt())
        scheduler.advance(1000)
        assertEquals("No automatic prompt when ad cooldown elapses", 0, gateway.requests)
    }

    @Test fun clockRollbackDoesNotBypassRateLimits() {
        prompt(); gateway.finish(null); repeat(3) { session() }
        now -= ReviewPolicy.YEAR
        assertFalse(policy.canPrompt())
    }

    @Test fun recreationPreservesUsageAndLimitsWithoutVersionReset() {
        prompt(); controller.close()
        val restored = ReviewPolicy(store, { now }, { day })
        assertEquals(3, store.record.sessions)
        assertFalse(restored.canPrompt())
        now += 14 * days
        repeat(3) { restored.recordSession(2 * minute) }
        assertTrue(restored.canPrompt())
    }

    @Test fun closeDetachesGatewayAndRejectsLateCallbacksAndNewWork() {
        gateway.autoReady = false; eligibleOnNextStop(); session(); scheduler.advance(1000)
        controller.close(); gateway.respond(); controller.onResume(); session(); scheduler.advance(1000)
        assertTrue(gateway.closed)
        assertEquals(1, gateway.requests)
        assertEquals(0, gateway.launches)
    }
}
