package com.divinegames.mmover.diagnostics

import com.divinegames.mmover.TaskScheduler
import org.junit.Assert.*
import org.junit.Test

class DiagnosticReviewControllerTest {
    private class Scheduler : TaskScheduler {
        override var nowMs = 0L
        var timeout: (() -> Unit)? = null
        override fun schedule(delayMs: Long, action: () -> Unit): () -> Unit {
            timeout = action
            return { timeout = null }
        }
    }
    private class Client : DiagnosticReviewClient {
        object Prepared : DiagnosticReviewClient.Ticket
        var requests = 0
        var launches = 0
        var closed = false
        var throwRequest = false
        lateinit var ready: (DiagnosticReviewClient.Ticket) -> Unit
        lateinit var requestError: (String) -> Unit
        lateinit var done: () -> Unit
        lateinit var launchError: (String) -> Unit
        override fun prepare(onReady: (DiagnosticReviewClient.Ticket) -> Unit, onError: (String) -> Unit) {
            requests++
            if (throwRequest) throw IllegalStateException("test")
            ready = onReady; requestError = onError
        }
        override fun launch(ticket: DiagnosticReviewClient.Ticket, onDone: () -> Unit, onError: (String) -> Unit) {
            launches++; done = onDone; launchError = onError
        }
        override fun close() { closed = true }
    }
    private val client = Client()
    private val scheduler = Scheduler()
    private val states = mutableListOf<DiagnosticState>()
    private val controller = DiagnosticReviewController(client, scheduler, states::add)
    private fun request() { controller.setForeground(true); controller.request() }

    @Test fun onlyExplicitForegroundClickRequestsSdk() {
        controller.request(); assertEquals(0, client.requests)
        controller.setForeground(true); assertEquals(0, client.requests)
        controller.request(); assertEquals(1, client.requests)
    }
    @Test fun repeatedClicksAndDuplicateCallbacksDoNotLaunchTwice() {
        request(); repeat(8) { controller.request() }; assertEquals(1, client.requests)
        client.ready(Client.Prepared); client.ready(Client.Prepared)
        controller.request(); assertEquals(1, client.launches); assertEquals(1, client.requests)
    }
    @Test fun leavingDuringPreparationCancelsLateLaunch() {
        request(); controller.setForeground(false); client.ready(Client.Prepared)
        assertEquals(0, client.launches); assertEquals(DiagnosticPhase.CANCELLED, controller.state.phase)
        assertNull(scheduler.timeout)
    }
    @Test fun timeOutDoesNotAutoRetryOrAcceptLateInfo() {
        request(); scheduler.timeout!!(); client.ready(Client.Prepared)
        assertEquals(1, client.requests); assertEquals(0, client.launches)
        assertEquals(DiagnosticPhase.TIMED_OUT, controller.state.phase)
    }
    @Test fun staleResultCannotFinishNewRequest() {
        request(); val stale = client.ready
        controller.setForeground(false); request(); stale(Client.Prepared)
        assertEquals(DiagnosticPhase.PREPARING, controller.state.phase)
        assertEquals(0, client.launches); client.ready(Client.Prepared); assertEquals(1, client.launches)
    }
    @Test fun pausingForNativeWindowDoesNotCancelItsCompletion() {
        request(); client.ready(Client.Prepared); controller.setForeground(false)
        assertEquals(DiagnosticPhase.LAUNCHED, controller.state.phase)
        client.done(); assertEquals(DiagnosticPhase.FINISHED, controller.state.phase)
        assertFalse(controller.state.busy)
    }
    @Test fun requestErrorKeepsSdkClassAndStage() {
        request(); client.requestError("RuStoreUserUnauthorizedException")
        assertEquals(DiagnosticPhase.FAILED, controller.state.phase)
        assertEquals("RuStoreUserUnauthorizedException", controller.state.errorName)
        assertEquals("requestReviewFlow", controller.state.operation)
        assertNull(scheduler.timeout); assertEquals(0, client.launches)
    }
    @Test fun launchErrorKeepsSdkClassAndDoesNotAutoRetry() {
        request(); client.ready(Client.Prepared); client.launchError("RuStoreReviewExists")
        assertEquals("launchReviewFlow", controller.state.operation)
        assertEquals("RuStoreReviewExists", controller.state.errorName)
        assertEquals(1, client.requests); assertFalse(controller.state.busy)
    }
    @Test fun sdkSynchronousFailureIsReported() {
        client.throwRequest = true; request()
        assertEquals("IllegalStateException", controller.state.errorName)
        assertFalse(controller.state.busy); assertNull(scheduler.timeout)
    }
    @Test fun closeDiscardsCallbacksAndFurtherRequests() {
        request(); controller.close(); val count = states.size
        client.ready(Client.Prepared); client.requestError("late"); request()
        assertEquals(count, states.size); assertEquals(0, client.launches)
        assertEquals(1, client.requests); assertTrue(client.closed)
    }
}
