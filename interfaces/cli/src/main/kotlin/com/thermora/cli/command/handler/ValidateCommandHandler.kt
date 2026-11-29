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
        JsonDataBuilder()
) : CommandHandler {

    override fun execute(
        arguments: CommandArguments
    ): CliExitCode {

        check(arguments is CommandArguments.Validate) {
            "Unexpected arguments for validate command"
        }

        check(responseWriter.canWriteResponse) {
            "Machine response delivery has already started"
        }

        return when (
            val preparation = requestPreparer.prepare(input)
        ) {

            is RequestPreparationResult.Success ->
                validate(preparation.request)

            is RequestPreparationResult.Failure ->
                writeFailure(
                    requestId = preparation.requestId,
                    failure = preparation.error
                )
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

        val report = validationExecutor.execute(request)

        return writeValidationReport(
            request = request,
            report = report
        )
    }

    /**
     * Constructs the validation response data and projects
     * model diagnostics into their approved public form.
     */
    private fun writeValidationReport(
        request: PreparedRequest<*, *>,
        report: ValidationReport
    ): CliExitCode {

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

        return when (result) {

            is JsonDataBuildResult.Success -> {

                val diagnostics =
                    PublicDiagnosticPolicy.project(
                        report.diagnostics
                    )

                responseWriter.write(
                    response = ResponseEnvelope.Success(
                        requestId = request.requestId,
                        data = result.json,
                        diagnostics = diagnostics
                    ),
                    intendedExit = CliExitCode.SUCCESS
                )
            }

            is JsonDataBuildResult.Failure ->
                writeFailure(
                    requestId = request.requestId,
                    failure = ErrorMapper.fromResponseEncode(
                        result.error
                    )
                )
        }
    }

    /**
     * Delivers a classified protocol failure while
     * preserving the trusted request identifier.
     */
    private fun writeFailure(
        requestId: String?,
        failure: MappedError
    ): CliExitCode =
        responseWriter.write(
            response = ResponseEnvelope.Failure(
                requestId = requestId,
                error = failure.error
            ),
            intendedExit = failure.exitCode
        )
}