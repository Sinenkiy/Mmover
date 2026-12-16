package com.divinegames.mmover

import org.junit.Assert.*
import org.junit.Test

class ManualReviewControllerTest {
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
        var autoReady = false
        var throwPrepare = false
        var throwLaunch = false
        var onLaunch: () -> Unit = {}
        lateinit var ready: (ReviewGateway.PreparedReview) -> Unit
        lateinit var failure: (ReviewFailure) -> Unit
        lateinit var finish: (ReviewFailure?) -> Unit
        override fun prepare(onReady: (ReviewGateway.PreparedReview) -> Unit, onFailure: (ReviewFailure) -> Unit) {
            if (throwPrepare) error("prepare")
            requests++; ready = onReady; failure = onFailure
            if (autoReady) respond()
        }
        fun respond() { ready(Ticket) }
        override fun launch(review: ReviewGateway.PreparedReview, onFinished: (ReviewFailure?) -> Unit) {
            if (throwLaunch) error("launch")
            launches++; finish = onFinished; onLaunch()
        }
        override fun close() { closed = true }
    }

    private val store = Store()
    private val scheduler = Scheduler()
    private val gateway = Gateway()
    private val now = 1_790_000_000_000L
    private val policy = ReviewPolicy(store, { now })
    private val states = mutableListOf<ManualReviewState>()
    private var storeOpens = 0
    private var storeAvailable = true
    private val controller = ManualReviewController(policy, scheduler, gateway, states::add,
        openStore = { storeOpens++; storeAvailable })
    private fun click() { controller.setForeground(true); controller.request() }

    @Test fun onlyPublishedApplicationIdUsesNativeReview() {
        assertTrue(supportsNativeMmoverReview("com.divinegames.mmover"))
        assertFalse(supportsNativeMmoverReview("com.divinegames.mmover.purchasetest"))
        assertFalse(supportsNativeMmoverReview("com.divinegames.mmover.reviewtest"))
    }

    @Test fun explicitClickBypassesAutomaticEligibilityWithoutResettingUserChoices() {
        store.optedOut = true
        store.record = ReviewRecord(nextRequestAt = now + 7 * ReviewPolicy.DAY)
        controller.request()
        assertEquals(0, gateway.requests)
        controller.setForeground(true)
        scheduler.advance(20_000)
        assertEquals(0, gateway.requests)
        controller.request()
        assertEquals(1, gateway.requests)
        assertEquals(now + ReviewPolicy.DAY, store.record.nextRequestAt)
        assertEquals(0L, store.record.sessions)
        assertTrue(store.optedOut)
        assertFalse(store.record.alreadyReviewed)
    }

    @Test fun duplicateClicksAndCallbacksLaunchOnlyOnce() {
        click(); controller.request()
        assertEquals(1, gateway.requests)
        gateway.respond(); gateway.respond(); controller.request()
        assertEquals(1, gateway.launches)
        assertEquals(1, store.record.attemptCount)
        gateway.finish(null)
        gateway.finish(ReviewFailure.ALREADY_REVIEWED)
        assertFalse(store.record.alreadyReviewed)
        assertFalse(controller.state.busy)
    }

    @Test fun leavingBeforeReadyPreventsLateLaunchAndFailure() {
        click(); controller.setForeground(false)
        gateway.respond(); gateway.failure(ReviewFailure.ALREADY_REVIEWED)
        assertEquals(0, gateway.launches)
        assertFalse(store.record.alreadyReviewed)
        assertEquals(ManualReviewPhase.IDLE, controller.state.phase)
        scheduler.advance(20_000)
        assertEquals(ManualReviewPhase.IDLE, controller.state.phase)
    }

    @Test fun timeoutDoesNotRetryAndLateResultCannotCompleteNewRequest() {
        click()
        val oldReady = gateway.ready
        val oldFailure = gateway.failure
        scheduler.advance(15_000)
        assertEquals(ManualReviewPhase.STORE_OPENED, controller.state.phase)
        assertEquals(1, storeOpens)
        assertEquals(1, gateway.requests)
        controller.request()
        oldReady(object : ReviewGateway.PreparedReview {})
        oldFailure(ReviewFailure.ALREADY_REVIEWED)
        assertEquals(0, gateway.launches)
        assertFalse(store.record.alreadyReviewed)
        assertEquals(ManualReviewPhase.PREPARING, controller.state.phase)
        gateway.respond()
        assertEquals(1, gateway.launches)
    }

    @Test fun nativeWindowMayPauseActivityAndCompleteWhileBackgrounded() {
        gateway.onLaunch = { controller.setForeground(false) }
        click(); gateway.respond()
        assertEquals(ManualReviewPhase.LAUNCHED, controller.state.phase)
        scheduler.advance(20_000)
        gateway.finish(null)
        assertEquals(ManualReviewPhase.IDLE, controller.state.phase)
        assertFalse(store.record.alreadyReviewed)
    }

    @Test fun manualLaunchDelaysAutomaticPromptWithoutChangingUsageOrClaimingRating() {
        store.record = ReviewRecord(sessions = 10, usageMs = 60 * ReviewPolicy.MINUTE, multipleDays = true)
        assertTrue(policy.canPrompt())
        click(); gateway.respond(); gateway.finish(null)
        assertEquals(10L, store.record.sessions)
        assertEquals(60 * ReviewPolicy.MINUTE, store.record.usageMs)
        assertFalse(store.record.alreadyReviewed)
        assertFalse(policy.canPrompt())
        assertFalse(ReviewPolicy(store, { now + 2 * ReviewPolicy.DAY }).canPrompt())
        assertEquals(listOf(now), store.record.attempts)
    }

    @Test fun unavailableOpensStoreAndAllowsAnotherExplicitAttempt() {
        click(); gateway.failure(ReviewFailure.UNAVAILABLE)
        assertEquals(ManualReviewPhase.STORE_OPENED, controller.state.phase)
        assertEquals(1, storeOpens)
        assertEquals(0, store.record.attemptCount)
        controller.request()
        assertEquals(2, gateway.requests)
    }

    @Test fun alreadyReviewedInPreparationStopsAutomaticReminders() {
        click(); gateway.failure(ReviewFailure.ALREADY_REVIEWED)
        assertTrue(store.record.alreadyReviewed)
        assertEquals(ReviewFailure.ALREADY_REVIEWED, controller.state.failure)
        assertEquals(0, gateway.launches)
    }

    @Test fun alreadyReviewedInLaunchStopsAutomaticReminders() {
        click(); gateway.respond(); gateway.finish(ReviewFailure.ALREADY_REVIEWED)
        assertTrue(store.record.alreadyReviewed)
        assertEquals(ReviewFailure.ALREADY_REVIEWED, controller.state.failure)
    }

    @Test fun synchronousPreparationAndLaunchExceptionsDoNotLeaveButtonBusy() {
        gateway.throwPrepare = true
        click()
        assertEquals(ManualReviewPhase.STORE_OPENED, controller.state.phase)
        gateway.throwPrepare = false
        gateway.throwLaunch = true
        controller.request(); gateway.respond()
        assertEquals(ManualReviewPhase.STORE_OPENED, controller.state.phase)
        assertFalse(controller.state.busy)
        assertEquals(2, storeOpens)
    }

    @Test fun closingPreparationDiscardsCallbacksAndTimeout() {
        click()
        val count = states.size
        val record = store.record
        controller.close(); controller.close()
        gateway.respond(); gateway.failure(ReviewFailure.ALREADY_REVIEWED)
        scheduler.advance(20_000); click()
        assertTrue(gateway.closed)
        assertEquals(1, gateway.requests)
        assertEquals(count, states.size)
        assertEquals(record, store.record)
    }

    @Test fun closingDuringNativeFormDiscardsCompletion() {
        click(); gateway.respond()
        val count = states.size
        controller.close(); gateway.finish(ReviewFailure.ALREADY_REVIEWED)
        assertEquals(count, states.size)
        assertFalse(store.record.alreadyReviewed)
    }

    @Test fun closingNativeFormAllowsImmediateExplicitRequestWithNoNewSessions() {
        click(); gateway.respond(); gateway.finish(null)
        controller.request(); gateway.respond()
        assertEquals(2, gateway.requests)
        assertEquals(2, gateway.launches)
        assertEquals(0L, store.record.sessions)
        assertFalse(store.record.alreadyReviewed)
    }

    @Test fun knownRatingSkipsSdkAndDoesNotChangeBackoffOrCounts() {
        store.record = ReviewRecord(alreadyReviewed = true, sessions = 20, nextRequestAt = now + 100)
        val before = store.record
        click(); controller.request()
        assertEquals(0, gateway.requests)
        assertEquals(0, storeOpens)
        assertEquals(before, store.record)
        assertEquals(ReviewFailure.ALREADY_REVIEWED, controller.state.failure)
    }

    @Test fun confirmedRatingStopsFollowingExplicitRequests() {
        click(); gateway.failure(ReviewFailure.ALREADY_REVIEWED)
        controller.request()
        assertEquals(1, gateway.requests)
        assertEquals(0, storeOpens)
    }

    @Test fun quotaOpensStoreOncePerClickAndNeverClaimsRating() {
        click(); gateway.failure(ReviewFailure.RATE_LIMITED)
        gateway.failure(ReviewFailure.RATE_LIMITED)
        assertEquals(1, storeOpens)
        assertEquals(ManualReviewPhase.STORE_OPENED, controller.state.phase)
        assertFalse(store.record.alreadyReviewed)
        controller.request(); gateway.failure(ReviewFailure.RATE_LIMITED)
        assertEquals(2, storeOpens)
    }

    @Test fun leavingDuringPreparationPreventsLateStoreNavigation() {
        click(); controller.setForeground(false)
        gateway.failure(ReviewFailure.RATE_LIMITED)
        assertEquals(0, storeOpens)
        assertEquals(ManualReviewPhase.IDLE, controller.state.phase)
    }

    @Test fun launchErrorInBackgroundNeverOpensStoreUnexpectedlyOnReturn() {
        click(); gateway.respond(); controller.setForeground(false)
        gateway.finish(ReviewFailure.RATE_LIMITED)
        controller.setForeground(true)
        assertEquals(0, storeOpens)
        assertEquals(ManualReviewPhase.FAILED, controller.state.phase)
        controller.request(); gateway.failure(ReviewFailure.RATE_LIMITED)
        assertEquals(1, storeOpens)
    }

    @Test fun missingLinkHandlerShowsQuotaExplanationAndAllowsRetry() {
        storeAvailable = false
        click(); gateway.failure(ReviewFailure.RATE_LIMITED)
        assertEquals(ReviewFailure.RATE_LIMITED, controller.state.failure)
        assertFalse(controller.state.busy)
        controller.request()
        assertEquals(2, gateway.requests)
    }

    @Test fun unsupportedOsOpensStoreAndAllowsAnotherExplicitClick() {
        click(); gateway.failure(ReviewFailure.UNSUPPORTED_OS)
        assertEquals(1, storeOpens)
        assertEquals(ManualReviewPhase.STORE_OPENED, controller.state.phase)
        assertFalse(store.record.alreadyReviewed)
        controller.request(); gateway.failure(ReviewFailure.UNSUPPORTED_OS)
        assertEquals(2, storeOpens)
    }

    @Test fun unsupportedOsWithoutBrowserDoesNotCrashOrClaimReview() {
        storeAvailable = false
        click(); gateway.failure(ReviewFailure.UNSUPPORTED_OS)
        assertEquals(ManualReviewPhase.FAILED, controller.state.phase)
        assertFalse(store.record.alreadyReviewed)
        assertFalse(controller.state.busy)
    }

    @Test fun unavailableNativeFormsOpenStoreWithoutClaimingReviewSubmitted() {
        for (failure in listOf(ReviewFailure.UNAVAILABLE, ReviewFailure.STORE_MISSING,
            ReviewFailure.LOGIN_REQUIRED, ReviewFailure.STORE_OUTDATED)) {
            click(); gateway.failure(failure)
            assertEquals(ManualReviewPhase.STORE_OPENED, controller.state.phase)
        }
        assertEquals(4, storeOpens)
        assertFalse(store.record.alreadyReviewed)
    }

    @Test fun unavailableStoreAndBrowserKeepSpecificFailureAndButtonEnabled() {
        storeAvailable = false
        for (failure in listOf(ReviewFailure.UNAVAILABLE, ReviewFailure.STORE_MISSING,
            ReviewFailure.LOGIN_REQUIRED, ReviewFailure.STORE_OUTDATED)) {
            click(); gateway.failure(failure)
            assertEquals(failure, controller.state.failure)
            assertFalse(controller.state.busy)
        }
        assertEquals(4, storeOpens)
        assertFalse(store.record.alreadyReviewed)
    }

    @Test fun unavailablePackageOpensPublishedPageWithoutRequestingNativeForm() {
        val sideBySide = ManualReviewController(policy, scheduler, gateway, states::add,
            openStore = { storeOpens++; true }, nativeReviewAvailable = false)
        sideBySide.setForeground(true)
        sideBySide.request()
        assertEquals(0, gateway.requests)
        assertEquals(1, storeOpens)
        assertEquals(ManualReviewPhase.STORE_OPENED, sideBySide.state.phase)
        assertFalse(store.record.alreadyReviewed)
        sideBySide.request()
        assertEquals(2, storeOpens)
        store.record = store.record.copy(alreadyReviewed = true)
        sideBySide.request()
        assertEquals(2, storeOpens)
        assertEquals(ReviewFailure.ALREADY_REVIEWED, sideBySide.state.failure)
        sideBySide.close()
    }

    @Test fun timeoutWithNoStoreHandlerStillShowsTimeoutAndAllowsRetry() {
        storeAvailable = false
        click(); scheduler.advance(15_000)
        assertEquals(ManualReviewPhase.TIMED_OUT, controller.state.phase)
        assertFalse(controller.state.busy)
        assertEquals(1, storeOpens)
        controller.request()
        assertEquals(2, gateway.requests)
    }
}
