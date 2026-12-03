package com.thermora.cli.execution.failure

import java.util.IdentityHashMap

/**
 * Holds terminal decisions by identity for a single invocation. Recoverable
 * failures can gain suppressed exceptions during cleanup and are never cached.
 */
internal class FailureScope {
    private val terminal = IdentityHashMap<Exception, ClassifiedFailure>()

    fun decision(
        exception: Exception,
        observedInterrupted: Boolean = false
    ): ClassifiedFailure {
        val known = terminal[exception]
        if (known != null) {
            val thread = Thread.currentThread()
            if (known.observedInterrupted || observedInterrupted) thread.interrupt()
            return known.withObservedInterrupt(thread.isInterrupted).also { terminal[exception] = it }
        }
        val decision = inspectPreservingInterrupt(exception, observedInterrupted)
        if (decision.disposition == FailureDisposition.REJECTED) {
            terminal[exception] = decision
        }
        return decision
    }

    fun requireRecoveryAllowed(exception: Exception) {
        val decision = decision(exception)
        if (decision.disposition == FailureDisposition.REJECTED) propagate(decision)
    }

    fun propagate(decision: ClassifiedFailure): Nothing {
        check(decision.disposition != FailureDisposition.RECOVERABLE)
        terminal.putIfAbsent(decision.original, decision)
        if (decision.observedInterrupted) Thread.currentThread().interrupt()
        throw decision.original
    }
}

/** Preserves observed interruption even if a cause getter clears it or throws. */
internal fun inspectPreservingInterrupt(
    exception: Exception,
    observedInterrupted: Boolean = false
): ClassifiedFailure {
    val thread = Thread.currentThread()
    val interrupted = observedInterrupted || thread.isInterrupted || exception is InterruptedException
    return try {
        FailurePolicy.inspect(exception, interrupted).withObservedInterrupt(thread.isInterrupted)
    } finally {
        if (interrupted) thread.interrupt()
    }
}


private fun ClassifiedFailure.withObservedInterrupt(interrupted: Boolean): ClassifiedFailure {
    if (!interrupted || observedInterrupted) return this
    val current = if (disposition == FailureDisposition.REJECTED) disposition else FailureDisposition.INTERRUPTED
    return ClassifiedFailure(original, current, observedInterrupted = true)
}
