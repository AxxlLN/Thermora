package com.thermora.cli.diagnostics

import com.thermora.cli.execution.failure.FailureDisposition
import com.thermora.cli.execution.failure.FailureScope
import java.io.OutputStream
import java.io.PrintStream

/**
 * Performs best-effort delivery of public CLI error messages.
 *
 * The caller is responsible for supplying an already
 * sanitized public message.
 *
 * This reporter does not close the underlying stream,
 * retry failed writes or report its own failures.
 */
internal class SafeErrorReporter(
    private val output: OutputStream,
    private val failures: FailureScope = FailureScope()
) {

    enum class DeliveryState { READY, WRITE_ATTEMPTED, COMPLETED, FAILED }

    var deliveryState = DeliveryState.READY
        private set

    /**
     * Attempts to write a public error message followed by LF.
     *
     * Ordinary delivery failures are represented as false.
     * Interruption and cancellation are propagated.
     * Fatal errors are never recovered.
     */
    fun report(message: String): Boolean {

        if (deliveryState != DeliveryState.READY) {
            return false
        }

        val thread = Thread.currentThread()
        var observedInterruption = thread.isInterrupted

        try {

            val bytes = "$message\n".toByteArray(
                Charsets.UTF_8
            )

            deliveryState = DeliveryState.WRITE_ATTEMPTED
            output.write(bytes)

            observedInterruption = observedInterruption || thread.isInterrupted
            output.flush()

            observedInterruption = observedInterruption || thread.isInterrupted
            if (output is PrintStream && output.checkError()) {
                return false
            }

            deliveryState = DeliveryState.COMPLETED
            return true

        } catch (exception: Exception) {

            observedInterruption = observedInterruption ||
                    thread.isInterrupted || exception is InterruptedException

            val decision = failures.decision(exception, observedInterruption)
            if (decision.disposition != FailureDisposition.RECOVERABLE) {
                failures.propagate(decision)
            }
            return false

        } finally {

            if (deliveryState == DeliveryState.WRITE_ATTEMPTED) {
                deliveryState = DeliveryState.FAILED
            }
            if (observedInterruption) {
                thread.interrupt()
            }
        }
    }
}
