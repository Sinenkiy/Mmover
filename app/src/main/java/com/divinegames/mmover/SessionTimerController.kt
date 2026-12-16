package com.divinegames.mmover

/** A foreground session deadline, independent of the movement/pause cycle and wall-clock changes. */
internal class SessionTimerController(
    private val scheduler: TaskScheduler,
    initialMinutes: Int,
    onStateChanged: (State) -> Unit,
    onFinished: () -> Unit
) {
    enum class Phase { OFF, READY, RUNNING, FINISHED }
    data class State(val minutes: Int, val phase: Phase, val remainingSeconds: Int, val sessionRunning: Boolean = false)

    var state = initialMinutes.coerceIn(0, MAX_MINUTES).let {
        State(it, if (it == 0) Phase.OFF else Phase.READY, it * 60)
    }
        private set
    private var listener: ((State) -> Unit)? = onStateChanged
    private var finishListener: (() -> Unit)? = onFinished
    private var sessionRunning = false
    private var deadline: Long? = null
    private var cancelPending: (() -> Unit)? = null
    private var generation = 0L
    private var closed = false

    fun configure(minutes: Int) {
        if (closed) return
        state = state.copy(minutes = minutes.coerceIn(0, MAX_MINUTES))
        resetDeadline()
    }

    /** Drop a stale selection without cancelling a countdown earned before midnight. */
    fun clearUnavailableSelection(hasAccess: Boolean): Boolean {
        if (closed || hasAccess || state.minutes == 0 || state.sessionRunning) return false
        configure(0)
        return true
    }

    fun start() {
        if (closed || sessionRunning) return
        sessionRunning = true
        resetDeadline()
    }

    fun stop() {
        if (closed) return
        sessionRunning = false
        cancel()
        deadline = null
        if (state.phase != Phase.FINISHED) publish(readyState())
    }

    fun close() {
        if (closed) return
        closed = true
        sessionRunning = false
        cancel()
        deadline = null
        listener = null
        finishListener = null
    }

    private fun readyState() = State(state.minutes,
        if (state.minutes == 0) Phase.OFF else Phase.READY, state.minutes * 60, sessionRunning)

    private fun resetDeadline() {
        cancel()
        deadline = if (sessionRunning && state.minutes > 0) scheduler.nowMs + state.minutes * 60_000L else null
        if (deadline == null) publish(readyState()) else tick()
    }

    private fun tick() {
        val remaining = (deadline ?: return) - scheduler.nowMs
        if (remaining <= 0) {
            cancel()
            sessionRunning = false
            deadline = null
            val token = generation
            publish(State(state.minutes, Phase.FINISHED, 0))
            if (!closed && generation == token) finishListener?.invoke()
            return
        }
        val token = generation
        // Aim at the next displayed second boundary; delayed callbacks never extend the deadline.
        val delay = ((remaining - 1) % 1000) + 1
        cancelPending = scheduler.schedule(delay) {
            if (!closed && token == generation) {
                cancelPending = null
                tick()
            }
        }
        publish(State(state.minutes, Phase.RUNNING, ((remaining + 999) / 1000).toInt(), true))
    }

    private fun publish(value: State) {
        if (state == value) return
        state = value
        listener?.invoke(value)
    }

    private fun cancel() {
        generation++
        cancelPending?.invoke()
        cancelPending = null
    }

    companion object {
        const val MAX_MINUTES = 23 * 60 + 59
        const val PREFERENCE = "auto_stop_minutes"
    }
}
