package com.thermora.cli.process

import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.ensureExecutionNotInterrupted
import com.thermora.cli.execution.failure.FailureDisposition
import com.thermora.cli.execution.failure.FailureScope

/**
 * Provides the terminal exception boundary for a CLI operation.
 *
 * Ordinary exceptions are classified and converted into
 * public process failures.
 *
 * Interruption and cancellation terminate the operation
 * without attempting another machine response.
 *
 * Fatal errors are never recovered.
 *
 * Recovery is attempted at most once. Secondary reporting
 * failures must not trigger recursive recovery.
 *
 * This component does not terminate the JVM or own streams.
 */
internal class ProcessExceptionBoundary(
    private val errorReporter: ProcessErrorReporter,
    private val failures: FailureScope = FailureScope(),
    private val completedDelivery: () -> CliExitCode? = { null }
) {

    /**
     * Executes an operation within the process exception boundary.
     */
    fun execute(
        context: ProcessExecutionContext,
        operation: () -> CliExitCode
    ): CliExitCode {

        return try {

            ensureExecutionNotInterrupted()

            val exitCode = operation()
            val delivered = completedDelivery()
            if (delivered != null) {
                delivered
            } else {
                ensureExecutionNotInterrupted()
                exitCode
            }

        } catch (exception: Exception) {

            handleFailure(
                exception = exception,
                context = context
            )
        }
    }

    private fun handleFailure(
        exception: Exception,
        context: ProcessExecutionContext
    ): CliExitCode {

        val failure = classify(exception)

        if (failure === ProcessFailure.Interrupted) {
            completedDelivery()?.let { return it }
        }

        return try {

            errorReporter.report(
                failure = failure,
                context = context
            )

        } catch (secondary: Exception) {

            handleSecondaryFailure(
                primary = exception,
                secondary = secondary
            )
        }
    }

    /**
     * Handles an exception raised during failure reporting.
     *
     * No further output or recovery is attempted.
     */
    private fun handleSecondaryFailure(
        primary: Exception,
        secondary: Exception
    ): CliExitCode {

        val decision = failures.decision(secondary)
        when (decision.disposition) {
            FailureDisposition.REJECTED -> {
                if (secondary !== primary) {
                    try {
                        if (secondary.suppressed.none { it === primary }) {
                            secondary.addSuppressed(primary)
                        }
                    } catch (_: OutOfMemoryError) {
                        // Recording an additional exception is best-effort.
                    }
                }
                throw secondary
            }
            FailureDisposition.INTERRUPTED ->
                return completedDelivery() ?: CliExitCode.INTERNAL_ERROR
            else -> return CliExitCode.INTERNAL_ERROR
        }
    }

    private fun classify(exception: Exception): ProcessFailure =
        ProcessFailureClassifier.map(failures.decision(exception))
}
