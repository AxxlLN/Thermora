package com.thermora.cli.command.handler

import com.thermora.cli.command.CommandArguments
import com.thermora.cli.command.CommandHandler
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.calculation.CalculationExecutionResult
import com.thermora.cli.execution.calculation.CalculationExecutor
import com.thermora.cli.execution.encoding.CalculationOutputEncoder
import com.thermora.cli.execution.encoding.CalculationOutputEncodingResult
import com.thermora.cli.execution.request.PreparedRequest
import com.thermora.cli.execution.request.RequestPreparationResult
import com.thermora.cli.execution.request.RequestPreparer
import com.thermora.cli.execution.response.CalculationResponseMapper
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.execution.response.MappedCalculationResponse
import com.thermora.cli.execution.failure.FailureScope
import com.thermora.cli.execution.ProcessExecutionPhase
import java.io.InputStream

/**
 * Executes the calculate command by coordinating the
 * existing request preparation, calculation, output
 * encoding, response mapping and delivery components.
 *
 * Performs no model-specific calculations, physical
 * validation, JSON processing or error classification.
 *
 * The handler is operation-scoped and must not be used
 * concurrently.
 *
 * Does not own or close the supplied streams.
 *
 * Unexpected exceptions and cancellation are propagated
 * to the process-level exception boundary.
 */
internal class CalculateCommandHandler(
    private val input: InputStream,
    private val requestPreparer: RequestPreparer,
    private val calculationExecutor: CalculationExecutor,
    private val responseWriter: MachineResponseWriter,
    private val outputEncoder: CalculationOutputEncoder =
        CalculationOutputEncoder(),
    private val responseMapper: CalculationResponseMapper =
        CalculationResponseMapper(),
    private val failures: FailureScope = FailureScope(),
    private val onPhaseChanged: (ProcessExecutionPhase) -> Unit = {}
) : CommandHandler {

    override fun execute(
        arguments: CommandArguments
    ): CliExitCode {

        check(arguments is CommandArguments.Calculate) {
            "CalculateCommandHandler requires calculate arguments"
        }

        return try {

            ensureNotInterrupted()

            if (!responseWriter.canWriteResponse) {

                return CliExitCode.INTERNAL_ERROR
            }

            val mapped = prepareAndCalculate()

            enterPhase(
                ProcessExecutionPhase.RESPONSE_DELIVERY
            )

            responseWriter.write(
                response = mapped.response,
                intendedExit = mapped.intendedExit
            )

        } catch (exception: InterruptedException) {

            Thread.currentThread().interrupt()

            throw exception
        }
    }

    /**
     * Prepares the incoming request and short-circuits
     * execution when request preparation fails.
     */
    private fun prepareAndCalculate():
            MappedCalculationResponse {

        val prepared = requestPreparer.prepare(input)

        ensureNotInterrupted()

        return when (prepared) {

            is RequestPreparationResult.Success ->

                calculate(prepared.request)

            is RequestPreparationResult.Failure -> {

                enterPhase(
                    ProcessExecutionPhase.RESPONSE_PREPARATION
                )

                responseMapper.mapFailure(
                    requestId = prepared.requestId,
                    failure = prepared.error
                )
            }
        }
    }

    /**
     * Executes the prepared calculation through Core.
     *
     * Failed calculations are mapped directly without
     * invoking the model output codec.
     */
    private fun calculate(
        request: PreparedRequest<*, *>
    ): MappedCalculationResponse {

        enterPhase(
            ProcessExecutionPhase.COMMAND_EXECUTION
        )

        val result = calculationExecutor.execute(request, failures)

        ensureNotInterrupted()

        enterPhase(
            ProcessExecutionPhase.RESPONSE_PREPARATION
        )

        return when (result) {

            is CalculationExecutionResult.Success<*, *> ->

                encodeOutput(
                    requestId = request.requestId,
                    result = result
                )

            is CalculationExecutionResult.Failure ->

                responseMapper.mapCalculationFailure(
                    requestId = request.requestId,
                    result = result
                )
        }
    }

    /**
     * Encodes a successful calculation output and maps
     * the resulting success or typed encoding failure.
     */
    private fun encodeOutput(
        requestId: String,
        result: CalculationExecutionResult.Success<*, *>
    ): MappedCalculationResponse {

        ensureNotInterrupted()

        val encoded = outputEncoder.encode(result)

        ensureNotInterrupted()

        return when (encoded) {

            is CalculationOutputEncodingResult.Success ->

                responseMapper.mapSuccess(
                    requestId = requestId,
                    result = encoded
                )

            is CalculationOutputEncodingResult.Failure ->

                responseMapper.mapEncodingFailure(
                    requestId = requestId,
                    result = encoded
                )
        }
    }

    private fun ensureNotInterrupted() {

        if (Thread.currentThread().isInterrupted) {

            throw InterruptedException(
                "Calculate command execution was interrupted"
            )
        }
    }

    private fun enterPhase(
        phase: ProcessExecutionPhase
    ) {

        ensureNotInterrupted()

        onPhaseChanged(phase)

        ensureNotInterrupted()
    }
}
