package com.thermora.cli.process

import com.thermora.cli.diagnostics.SafeErrorReporter
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.protocol.response.ResponseEnvelope

/**
 * Reports classified process failures through the appropriate
 * CLI output channel.
 *
 * Machine-readable recovery is permitted only when the
 * response writer has not started response delivery.
 *
 * This component does not classify raw exceptions, own
 * streams or terminate the JVM.
 *
 * Unexpected delivery exceptions are propagated to the
 * process exception boundary.
 */
internal class ProcessErrorReporter(
    private val responseWriter: MachineResponseWriter,
    private val errorReporter: SafeErrorReporter
) {

    /**
     * Reports a classified process failure.
     *
     * Interruption and cancellation never produce a new
     * machine-readable response.
     */
    fun report(
        failure: ProcessFailure,
        context: ProcessExecutionContext
    ): CliExitCode {

        return when (failure) {

            is ProcessFailure.Recoverable ->
                reportRecoverable(
                    failure = failure,
                    context = context
                )

            ProcessFailure.Interrupted ->
                reportToStderr(INTERRUPTED_MESSAGE)

            ProcessFailure.Cancelled ->
                reportToStderr(CANCELLED_MESSAGE)
        }
    }

    private fun reportRecoverable(
        failure: ProcessFailure.Recoverable,
        context: ProcessExecutionContext
    ): CliExitCode {

        if (Thread.currentThread().isInterrupted) {

            return reportToStderr(
                INTERRUPTED_MESSAGE
            )
        }

        if (
            context.outputMode == ProcessOutputMode.MACHINE &&
            responseWriter.canWriteResponse
        ) {

            return responseWriter.write(
                response = ResponseEnvelope.Failure(
                    requestId = context.trustedRequestId,
                    error = failure.error.error,
                    diagnostics = emptyList()
                ),
                intendedExit = CliExitCode.INTERNAL_ERROR
            )
        }

        return reportToStderr(
            failure.error.error.message
        )
    }

    private fun reportToStderr(
        message: String
    ): CliExitCode {

        errorReporter.report(message)

        return CliExitCode.INTERNAL_ERROR
    }

    private companion object {

        const val INTERRUPTED_MESSAGE =
            "CLI execution was interrupted"

        const val CANCELLED_MESSAGE =
            "CLI execution was cancelled"
    }
}