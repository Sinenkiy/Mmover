package com.divinegames.mmover

import org.junit.Assert.*
import org.junit.Test

class SessionTimerControllerTest {
    private val clock = Clock()
    private var finishes = 0
    private fun timer(minutes: Int = 1) = SessionTimerController(clock, minutes, {}, { finishes++ })

    @Test fun configuredTimerWaitsForStartAndFinishesOnlyOnce() {
        val timer = timer()
        clock.advance(90_000)
        assertEquals(SessionTimerController.Phase.READY, timer.state.phase)
        assertEquals(0, clock.pending)
        timer.start()
        clock.advance(59_999)
        assertEquals(1, timer.state.remainingSeconds)
        assertEquals(0, finishes)
        clock.advance(1)
        assertEquals(SessionTimerController.Phase.FINISHED, timer.state.phase)
        assertEquals(0, timer.state.remainingSeconds)
        assertEquals(1, finishes)
        assertEquals(0, clock.pending)
        clock.advance(600_000)
        assertEquals(1, finishes)
        timer.stop() // Main renders the stopped movement after expiration.
        assertEquals(SessionTimerController.Phase.FINISHED, timer.state.phase)
        timer.start()
        assertEquals(60, timer.state.remainingSeconds)
    }

    @Test fun disabledTimerCanBeEnabledDuringAnExistingSession() {
        val timer = timer(0)
        timer.start()
        assertEquals(SessionTimerController.Phase.OFF, timer.state.phase)
        assertTrue(timer.state.sessionRunning)
        assertEquals(0, clock.pending)
        clock.advance(70_000)
        timer.configure(1)
        clock.advance(59_000)
        assertEquals(1, timer.state.remainingSeconds)
        clock.advance(1000)
        assertEquals(1, finishes)
    }

    @Test fun repeatedStartDoesNotExtendCountdownOrDuplicateCallbacks() {
        val timer = timer()
        timer.start()
        clock.advance(15_000)
        repeat(10) { timer.start() }
        assertEquals(45, timer.state.remainingSeconds)
        assertEquals(1, clock.pending)
        clock.advance(45_000)
        assertEquals(1, finishes)
    }

    @Test fun manualOrBackgroundStopResetsDurationAndRejectsStaleCallbacks() {
        val timer = timer()
        timer.start()
        val old = clock.next().action
        clock.advance(5000)
        timer.stop()
        assertEquals(SessionTimerController.Phase.READY, timer.state.phase)
        assertFalse(timer.state.sessionRunning)
        assertEquals(60, timer.state.remainingSeconds)
        assertEquals(0, clock.pending)
        clock.advance(90_000)
        timer.start()
        old()
        assertEquals(60, timer.state.remainingSeconds)
        assertEquals(1, clock.pending)
        assertEquals(0, finishes)
    }

    @Test fun applyingNewDurationRestartsFromNowAndCancelsPreviousDeadline() {
        val timer = timer()
        timer.start()
        clock.advance(40_000)
        val old = clock.next().action
        timer.configure(2)
        old()
        assertEquals(120, timer.state.remainingSeconds)
        assertEquals(1, clock.pending)
        clock.advance(119_999)
        assertEquals(0, finishes)
        clock.advance(1)
        assertEquals(1, finishes)
    }

    @Test fun turningTimerOffKeepsTheSessionRunningAndCanBeReenabled() {
        val timer = timer()
        timer.start()
        clock.advance(20_000)
        timer.configure(0)
        assertTrue(timer.state.sessionRunning)
        assertEquals(0, clock.pending)
        clock.advance(100_000)
        assertEquals(0, finishes)
        timer.configure(1)
        assertEquals(SessionTimerController.Phase.RUNNING, timer.state.phase)
        assertEquals(60, timer.state.remainingSeconds)
    }

    @Test fun lateCallbackUsesElapsedDeadlineWithoutAddingExtraTime() {
        val timer = timer()
        timer.start()
        clock.deliverLate(59_500)
        assertEquals(1, timer.state.remainingSeconds)
        assertEquals(60_000L, clock.next().due)
        clock.deliverLate(65_000)
        assertEquals(1, finishes)
        assertEquals(0, clock.pending)
    }

    @Test fun closeCancelsAndRejectsWorkFromAnOldActivity() {
        val timer = timer()
        timer.start()
        val old = clock.next().action
        timer.close()
        clock.advance(100_000)
        old()
        timer.start()
        timer.configure(2)
        timer.close()
        assertEquals(0, clock.pending)
        assertEquals(0, finishes)
    }

    @Test fun invalidSavedDurationsAreBounded() {
        val timer = timer(-1)
        assertEquals(SessionTimerController.Phase.OFF, timer.state.phase)
        timer.configure(Int.MAX_VALUE)
        timer.start()
        assertEquals(23 * 3600 + 59 * 60, timer.state.remainingSeconds)
        timer.configure(Int.MIN_VALUE)
        assertEquals(SessionTimerController.Phase.OFF, timer.state.phase)
        assertEquals(0, clock.pending)
    }

    @Test fun expiryStopsNormalAndStealthWaitingIncludingTheirScheduledRestart() {
        for (stealth in listOf(false, true)) {
            val scheduler = Clock()
            val motion = MotionController(scheduler, { MotionController.Settings(1, 180, stealth) }, { it }, {})
            val timer = SessionTimerController(scheduler, 1, {}, motion::stop)
            timer.start(); motion.start()
            scheduler.advance(1000)
            assertTrue(motion.state is MotionController.State.Waiting)
            scheduler.advance(59_000)
            assertEquals(MotionController.State.Stopped, motion.state)
            assertEquals(0, scheduler.pending)
            scheduler.advance(1_000_000)
            assertEquals(MotionController.State.Stopped, motion.state)
        }
    }

    @Test fun unavailableSavedSelectionIsClearedAndNormalSessionHasNoDeadline() {
        val timer = timer(30)
        assertTrue(timer.clearUnavailableSelection(hasAccess = false))
        assertEquals(0, timer.state.minutes)
        assertEquals(SessionTimerController.Phase.OFF, timer.state.phase)
        assertFalse(timer.clearUnavailableSelection(hasAccess = false))
        timer.start()
        clock.advance(31 * 60_000L)
        assertTrue(timer.state.sessionRunning)
        assertEquals(SessionTimerController.Phase.OFF, timer.state.phase)
        assertEquals(0, clock.pending)
        assertEquals(0, finishes)
    }

    @Test fun validAccessPreservesTheSelectedDurationAndOriginalDeadline() {
        val timer = timer(30)
        assertFalse(timer.clearUnavailableSelection(hasAccess = true))
        assertEquals(30, timer.state.minutes)
        timer.start()
        clock.advance(60_000)
        assertFalse(timer.clearUnavailableSelection(hasAccess = true))
        assertEquals(29 * 60, timer.state.remainingSeconds)
        clock.advance(29 * 60_000L)
        assertEquals(1, finishes)
    }

    @Test fun expiringRewardKeepsCountdownUntilItStopsMotionThenClearsSelection() {
        var timer: SessionTimerController? = null
        val motion = MotionController(clock, { MotionController.Settings(1, 180, false) }, { it }, {})
        timer = SessionTimerController(clock, 1, {}, {
            finishes++
            motion.stop()
            timer!!.stop()
            assertTrue(timer!!.clearUnavailableSelection(hasAccess = false))
        })
        val activeTimer = timer
        activeTimer.start(); motion.start()
        clock.advance(10_000)
        assertFalse(activeTimer.clearUnavailableSelection(hasAccess = false))
        assertEquals(SessionTimerController.Phase.RUNNING, activeTimer.state.phase)
        assertEquals(50, activeTimer.state.remainingSeconds)
        clock.advance(50_000)
        assertEquals(1, finishes)
        assertEquals(MotionController.State.Stopped, motion.state)
        assertEquals(SessionTimerController.Phase.OFF, activeTimer.state.phase)
        assertEquals(0, activeTimer.state.minutes)
        assertEquals(0, clock.pending)
        clock.advance(600_000)
        assertEquals(1, finishes)
        assertEquals(MotionController.State.Stopped, motion.state)
    }

    @Test fun stoppingRevokedTimerAllowsCleanupWithoutAStaleDeadlineStoppingNextSession() {
        val timer = timer()
        timer.start()
        val staleTick = clock.next().action
        clock.advance(5000)
        timer.stop()
        assertTrue(timer.clearUnavailableSelection(hasAccess = false))
        // The next ordinary session must not inherit the revoked timer's callback.
        timer.start()
        staleTick()
        clock.advance(120_000)
        assertTrue(timer.state.sessionRunning)
        assertEquals(SessionTimerController.Phase.OFF, timer.state.phase)
        assertEquals(0, clock.pending)
        assertEquals(0, finishes)
        assertFalse(timer.clearUnavailableSelection(hasAccess = true))
        assertEquals(0, timer.state.minutes)
    }

    private class Clock : TaskScheduler {
        data class Task(val due: Long, val action: () -> Unit, var cancelled: Boolean = false)
        val tasks = mutableListOf<Task>()
        override var nowMs = 0L
        val pending get() = tasks.count { !it.cancelled }
        fun next() = tasks.filter { !it.cancelled }.minBy { it.due }
        override fun schedule(delayMs: Long, action: () -> Unit): () -> Unit {
            val task = Task(nowMs + delayMs, action)
            tasks += task
            return { task.cancelled = true }
        }
        fun advance(ms: Long) {
            val target = nowMs + ms
            while (true) {
                val task = tasks.filter { !it.cancelled && it.due <= target }.minByOrNull { it.due } ?: break
                tasks.remove(task); nowMs = task.due; task.action()
            }
            nowMs = target
        }
        fun deliverLate(at: Long) {
            val task = next()
            tasks.remove(task); nowMs = at; task.action()
        }
    }
}
