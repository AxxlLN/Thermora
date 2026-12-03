package com.thermora.cli.command.handler

import com.thermora.calculation.api.validation.ValidationReport
import com.thermora.cli.command.CommandArguments
import com.thermora.cli.command.CommandHandler
import com.thermora.cli.diagnostics.PublicDiagnosticPolicy
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.error.ErrorMapper
import com.thermora.cli.execution.error.MappedError
import com.thermora.cli.execution.request.PreparedRequest
import com.thermora.cli.execution.request.RequestPreparationResult
import com.thermora.cli.execution.request.RequestPreparer
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.execution.validation.ValidationExecutor
import com.thermora.cli.execution.ProcessExecutionPhase
import com.thermora.cli.protocol.json.JsonDataBuildResult
import com.thermora.cli.protocol.json.JsonDataBuilder
import com.thermora.cli.protocol.response.ResponseEnvelope
import java.io.InputStream

/**
 * Executes physical validation of a single CLI request.
 *
 * Coordinates request preparation, model validation,
 * public diagnostic projection and response delivery.
 *
 * A completed validation report is represented as a
 * successful protocol response regardless of whether
 * the model input is physically valid.
 *
 * Reports command execution and response lifecycle phases
 * to the operation owner.
 *
 * Does not execute calculations, encode model output
 * or modify the prepared input.
 *
 * Does not own or close the supplied input stream.
 *
 * Unexpected exceptions are propagated to the
 * operation owner.
 *
 * This handler is operation-scoped and is not thread-safe.
 */
internal class ValidateCommandHandler(
    private val input: InputStream,
    private val requestPreparer: RequestPreparer,
    private val responseWriter: MachineResponseWriter,
    private val validationExecutor: ValidationExecutor =
        ValidationExecutor(),
    private val dataBuilder: JsonDataBuilder =
        JsonDataBuilder(),
    private val onPhaseChanged: (ProcessExecutionPhase) -> Unit = {}
) : CommandHandler {

    override fun execute(
        arguments: CommandArguments
    ): CliExitCode {

        check(arguments is CommandArguments.Validate) {
            "Unexpected arguments for validate command"
        }

        ensureNotInterrupted()

        check(responseWriter.canWriteResponse) {
            "Machine response delivery has already started"
        }

        try {

            val preparation = requestPreparer.prepare(input)

            ensureNotInterrupted()

            return when (preparation) {

                is RequestPreparationResult.Success ->
                    validate(preparation.request)

                is RequestPreparationResult.Failure ->
                    prepareFailure(
                        requestId = preparation.requestId,
                        failure = preparation.error
                    )
            }

        } catch (exception: InterruptedException) {

            Thread.currentThread().interrupt()

            throw exception
        }
    }

    /**
     * Executes physical validation of a prepared request.
     *
     * An invalid validation report is a completed
     * validation operation, not a protocol failure.
     */
    private fun validate(
        request: PreparedRequest<*, *>
    ): CliExitCode {

        enterPhase(
            ProcessExecutionPhase.COMMAND_EXECUTION
        )

        val report = validationExecutor.execute(request)

        ensureNotInterrupted()

        enterPhase(
            ProcessExecutionPhase.RESPONSE_PREPARATION
        )

        return prepareValidationReport(
            request = request,
            report = report
        )
    }

    /**
     * Constructs validation response data and projects
     * model diagnostics into their approved public form.
     */
    private fun prepareValidationReport(
        request: PreparedRequest<*, *>,
        report: ValidationReport
    ): CliExitCode {

        ensureNotInterrupted()

        val descriptor = request.binding.descriptor

        val result = dataBuilder.build {

            writeStringField(
                "modelId",
                descriptor.id.value
            )

            writeStringField(
                "modelVersion",
                descriptor.version
            )

            writeBooleanField(
                "isValid",
                report.isValid
            )

            writeBooleanField(
                "hasWarnings",
                report.hasWarnings
            )
        }

        ensureNotInterrupted()

        return when (result) {

            is JsonDataBuildResult.Success -> {

                val diagnostics =
                    PublicDiagnosticPolicy.project(
                        report.diagnostics
                    )

                ensureNotInterrupted()

                deliverResponse(
                    response = ResponseEnvelope.Success(
                        requestId = request.requestId,
                        data = result.json,
                        diagnostics = diagnostics
                    ),
                    intendedExit = CliExitCode.SUCCESS
                )
            }

            is JsonDataBuildResult.Failure ->

                deliverFailure(
                    requestId = request.requestId,
                    failure = ErrorMapper.fromResponseEncode(
                        result.error
                    )
                )
        }
    }

    /**
     * Prepares a failure response when request preparation
     * did not produce a valid typed request.
     *
     * Command execution is skipped in this case.
     */
    private fun prepareFailure(
        requestId: String?,
        failure: MappedError
    ): CliExitCode {

        enterPhase(
            ProcessExecutionPhase.RESPONSE_PREPARATION
        )

        return deliverFailure(
            requestId = requestId,
            failure = failure
        )
    }

    /**
     * Constructs a classified failure response while
     * preserving the trusted request identifier.
     *
     * Response preparation must already have started.
     */
    private fun deliverFailure(
        requestId: String?,
        failure: MappedError
    ): CliExitCode {

        ensureNotInterrupted()

        return deliverResponse(
            response = ResponseEnvelope.Failure(
                requestId = requestId,
                error = failure.error
            ),
            intendedExit = failure.exitCode
        )
    }

    /**
     * Transfers the prepared response to the response writer.
     *
     * The writer remains the sole authority on whether
     * response delivery may safely be attempted.
     */
    private fun deliverResponse(
        response: ResponseEnvelope,
        intendedExit: CliExitCode
    ): CliExitCode {

        enterPhase(
            ProcessExecutionPhase.RESPONSE_DELIVERY
        )

        return responseWriter.write(
            response = response,
            intendedExit = intendedExit
        )
    }

    /**
     * Reports a lifecycle transition and checks whether
     * execution was interrupted by the callback.
     */
    private fun enterPhase(
        phase: ProcessExecutionPhase
    ) {

        ensureNotInterrupted()

        onPhaseChanged(phase)

        ensureNotInterrupted()
    }

    private fun ensureNotInterrupted() {

        if (Thread.currentThread().isInterrupted) {

            throw InterruptedException(
                "CLI validation was interrupted"
            )
        }
    }
}