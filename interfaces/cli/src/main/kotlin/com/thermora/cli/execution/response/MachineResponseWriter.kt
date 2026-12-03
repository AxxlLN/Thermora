package com.thermora.cli.execution.response

import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.ensureExecutionNotInterrupted
import com.thermora.cli.execution.error.ErrorMapper
import com.thermora.cli.execution.error.MappedError
import com.thermora.cli.protocol.error.ProtocolErrorStage
import com.thermora.cli.protocol.json.ResponseEncodeError
import com.thermora.cli.protocol.response.ResponseEncodeResult
import com.thermora.cli.protocol.response.ResponseEnvelope
import com.thermora.cli.protocol.response.StrictJsonResponseEncoder
import com.thermora.cli.transport.BoundedOutputWriter
import com.thermora.cli.transport.OutputWriteError
import com.thermora.cli.transport.OutputWriteResult
import com.thermora.cli.diagnostics.SafeErrorReporter
import java.io.OutputStream

/**
 * Delivers at most one machine response for a CLI operation.
 *
 * A minimal fallback response may be attempted only when
 * the original response failed before output I/O.
 *
 * This component is operation-scoped and is not thread-safe.
 * It does not own or close the supplied streams.
 */
internal class MachineResponseWriter(
    private val output: OutputStream,
    private val errorReporter: SafeErrorReporter,
    private val encoder: StrictJsonResponseEncoder =
        StrictJsonResponseEncoder(),
    private val writer: BoundedOutputWriter =
        BoundedOutputWriter()
) {

    private sealed interface State {

        data object Ready : State

        data object Preparing : State

        data object WriteAttempted : State

        data class Completed(val exitCode: CliExitCode) : State

        data object Failed : State
    }

    private var state: State = State.Ready

    private var fallbackUsed = false

    /**
     * Indicates whether another response may safely be
     * prepared by the operation owner.
     */
    val canWriteResponse: Boolean
        get() = state == State.Ready && !fallbackUsed

    val completedExitCode: CliExitCode?
        get() = (state as? State.Completed)?.exitCode

    /**
     * Encodes and delivers a response.
     *
     * Returns the intended exit code only when the response
     * has been delivered successfully.
     */
    fun write(
        response: ResponseEnvelope,
        intendedExit: CliExitCode
    ): CliExitCode {

        check(canWriteResponse) {
            "Machine response delivery has already started"
        }

        return deliver(
            response = response,
            intendedExit = intendedExit
        )
    }

    private fun deliver(
        response: ResponseEnvelope,
        intendedExit: CliExitCode
    ): CliExitCode {

        state = State.Preparing

        ensureExecutionNotInterrupted()
        val encoded = encoder.encode(response)

        return when (encoded) {

            is ResponseEncodeResult.Success -> {

                writeEncoded(
                    json = encoded.json,
                    response = response,
                    intendedExit = intendedExit
                )
            }

            is ResponseEncodeResult.Failure -> {

                fallback(
                    response = response,
                    intendedExit = intendedExit,
                    failure = ErrorMapper.fromResponseEncode(
                        encoded.error
                    ),
                    limitExceeded = encoded.error == ResponseEncodeError.RESPONSE_LIMIT_EXCEEDED ||
                            encoded.error == ResponseEncodeError.RESPONSE_TOO_LARGE
                )
            }
        }
    }

    private fun writeEncoded(
        json: String,
        response: ResponseEnvelope,
        intendedExit: CliExitCode
    ): CliExitCode {

        // Conservatively assume that output I/O may occur.
        // An exception without a typed result must never
        // permit another response attempt.
        state = State.WriteAttempted

        return when (val result = writer.write(output, json)) {

            is OutputWriteResult.Success -> {

                ensureExecutionNotInterrupted()
                state = State.Completed(intendedExit)

                intendedExit
            }

            is OutputWriteResult.Failure -> {

                if (
                    result.outputMayBePartial ||
                    result.error ==
                    OutputWriteError.OUTPUT_WRITE_FAILED
                ) {

                    fail(OUTPUT_WRITE_FAILED_MESSAGE)

                } else {

                    // The typed result establishes that
                    // no output I/O has occurred.
                    state = State.Preparing

                    fallback(
                        response = response,
                        intendedExit = intendedExit,
                        failure = ErrorMapper
                            .fromOutputPreparation(result),
                        limitExceeded = result.error == OutputWriteError.RESPONSE_TOO_LARGE
                    )
                }
            }
        }
    }

    private fun fallback(
        response: ResponseEnvelope,
        intendedExit: CliExitCode,
        failure: MappedError,
        limitExceeded: Boolean
    ): CliExitCode {

        check(state == State.Preparing) {
            "Fallback response requires a pre-write failure"
        }

        if (fallbackUsed) {

            return fail(RESPONSE_PREPARATION_FAILED_MESSAGE)
        }

        fallbackUsed = true

        // A budget failure while reporting an output error must not replace that error.
        val fallbackFailure = if (
            limitExceeded &&
            response is ResponseEnvelope.Failure &&
            response.error.stage == ProtocolErrorStage.OUTPUT &&
            response.diagnostics.isNotEmpty()
        ) {
            MappedError(response.error, intendedExit)
        } else {
            failure
        }

        return deliver(
            response = ResponseEnvelope.Failure(
                requestId = response.requestId,
                error = fallbackFailure.error,
                diagnostics = emptyList()
            ),
            intendedExit = fallbackFailure.exitCode
        )
    }

    private fun fail(
        message: String
    ): CliExitCode {

        state = State.Failed

        errorReporter.report(message)

        return CliExitCode.INTERNAL_ERROR
    }

    private companion object {

        const val OUTPUT_WRITE_FAILED_MESSAGE =
            "Failed to write response to output stream"

        const val RESPONSE_PREPARATION_FAILED_MESSAGE =
            "Failed to prepare a response"
    }
}
