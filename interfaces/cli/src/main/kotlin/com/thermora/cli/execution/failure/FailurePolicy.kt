package com.thermora.cli.execution.failure

import java.io.InterruptedIOException
import java.io.UncheckedIOException
import java.net.SocketTimeoutException
import java.util.ArrayDeque
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.CancellationException

internal enum class FailureDisposition {
    RECOVERABLE, INTERRUPTED, CANCELLED, REJECTED
}

internal class ClassifiedFailure(
    val original: Exception,
    val disposition: FailureDisposition,
    val observedInterrupted: Boolean
)

/** Classifies a throwable without changing thread or delivery state. */
internal object FailurePolicy {
    private const val MAX_THROWABLE_NODES = 256
    private const val MAX_THROWABLE_EDGES = 4096

    private class GraphInspection(val directCause: Throwable?)

    fun inspect(
        exception: Exception,
        interrupted: Boolean
    ): ClassifiedFailure {
        val restoreInterrupt = interrupted || exception is InterruptedException
        val graph = inspectRecoverableGraph(exception)
        val disposition = when {
            graph == null -> FailureDisposition.REJECTED
            restoreInterrupt -> FailureDisposition.INTERRUPTED
            exception is CancellationException -> FailureDisposition.CANCELLED
            isIoInterruption(exception) -> FailureDisposition.INTERRUPTED
            exception is UncheckedIOException && isIoInterruption(graph.directCause) ->
                FailureDisposition.INTERRUPTED
            else -> FailureDisposition.RECOVERABLE
        }
        return ClassifiedFailure(exception, disposition, restoreInterrupt)
    }

    private fun isIoInterruption(throwable: Throwable?): Boolean =
        throwable is InterruptedIOException && throwable !is SocketTimeoutException

    private fun inspectRecoverableGraph(
        original: Exception
    ): GraphInspection? {

        val visited = Collections.newSetFromMap(
            IdentityHashMap<Throwable, Boolean>()
        )

        val pending = ArrayDeque<Throwable>()
        var directCause: Throwable? = null
        var edges = 0

        fun enqueue(throwable: Throwable): Boolean {

            if (!visited.add(throwable)) {
                return true
            }

            if (visited.size > MAX_THROWABLE_NODES) {
                return false
            }

            pending.addLast(throwable)
            return true
        }

        fun follow(throwable: Throwable): Boolean =
            ++edges <= MAX_THROWABLE_EDGES && enqueue(throwable)

        enqueue(original)

        while (pending.isNotEmpty()) {

            val current = pending.removeFirst()

            if (current is Error) {
                return null
            }

            val cause = try {
                current.cause
            } catch (_: Exception) {
                return null
            }
            if (current === original) {
                directCause = cause
            }
            if (cause != null && !follow(cause)) return null

            for (suppressed in current.suppressed) {
                if (!follow(suppressed)) return null
            }
        }

        return GraphInspection(directCause)
    }
}
