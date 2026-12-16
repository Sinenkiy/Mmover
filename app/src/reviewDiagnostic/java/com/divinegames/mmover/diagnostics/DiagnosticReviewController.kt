package com.divinegames.mmover.diagnostics

import com.divinegames.mmover.TaskScheduler

internal interface DiagnosticReviewClient {
    interface Ticket
    fun prepare(onReady: (Ticket) -> Unit, onError: (String) -> Unit)
    fun launch(ticket: Ticket, onDone: () -> Unit, onError: (String) -> Unit)
    fun close()
}

internal enum class DiagnosticPhase { IDLE, PREPARING, LAUNCHED, FINISHED, FAILED, CANCELLED, TIMED_OUT }
internal data class DiagnosticState(
    val phase: DiagnosticPhase = DiagnosticPhase.IDLE,
    val operation: String = "",
    val errorName: String = ""
) {
    val busy: Boolean get() = phase == DiagnosticPhase.PREPARING || phase == DiagnosticPhase.LAUNCHED
}

/** Manual diagnostics only. No ReviewStore dependency: never resets or writes production counters. */
internal class DiagnosticReviewController(
    private val client: DiagnosticReviewClient,
    private val scheduler: TaskScheduler,
    private val onChanged: (DiagnosticState) -> Unit
) {
    var state = DiagnosticState()
        private set
    private var foreground = false
    private var closed = false
    private var generation = 0
    private var cancelTimeout: (() -> Unit)? = null

    fun setForeground(value: Boolean) {
        foreground = value
        if (!value && state.phase == DiagnosticPhase.PREPARING) {
            generation++
            cancelTimeout?.invoke(); cancelTimeout = null
            publish(DiagnosticState(DiagnosticPhase.CANCELLED))
        }
    }

    fun request() {
        if (closed || !foreground || state.busy) return
        val token = ++generation
        publish(DiagnosticState(DiagnosticPhase.PREPARING, "requestReviewFlow"))
        cancelTimeout = scheduler.schedule(15_000) {
            if (valid(token, DiagnosticPhase.PREPARING)) {
                cancelTimeout = null
                generation++
                publish(DiagnosticState(DiagnosticPhase.TIMED_OUT, "requestReviewFlow"))
            }
        }
        try {
            client.prepare(onReady = { ticket ->
                if (foreground && valid(token, DiagnosticPhase.PREPARING)) {
                    cancelTimeout?.invoke(); cancelTimeout = null
                    // Set this before SDK launch: its window can immediately pause the Activity.
                    publish(DiagnosticState(DiagnosticPhase.LAUNCHED, "launchReviewFlow"))
                    try {
                        client.launch(ticket,
                            onDone = {
                                if (valid(token, DiagnosticPhase.LAUNCHED))
                                    publish(DiagnosticState(DiagnosticPhase.FINISHED, "launchReviewFlow"))
                            },
                            onError = { failed(token, DiagnosticPhase.LAUNCHED, "launchReviewFlow", it) })
                    } catch (error: Exception) {
                        failed(token, DiagnosticPhase.LAUNCHED, "launchReviewFlow", error.javaClass.simpleName)
                    }
                }
            }, onError = { failed(token, DiagnosticPhase.PREPARING, "requestReviewFlow", it) })
        } catch (error: Exception) {
            failed(token, DiagnosticPhase.PREPARING, "requestReviewFlow", error.javaClass.simpleName)
        }
    }

    private fun valid(token: Int, phase: DiagnosticPhase) =
        !closed && generation == token && state.phase == phase

    private fun failed(token: Int, phase: DiagnosticPhase, operation: String, name: String) {
        if (!valid(token, phase)) return
        cancelTimeout?.invoke(); cancelTimeout = null
        publish(DiagnosticState(DiagnosticPhase.FAILED, operation, name))
    }

    private fun publish(value: DiagnosticState) {
        state = value
        onChanged(value)
    }

    fun close() {
        closed = true
        generation++
        cancelTimeout?.invoke(); cancelTimeout = null
        client.close()
        // SDK owns an already launched form; do not dismiss it or report a submitted rating.
    }
}
