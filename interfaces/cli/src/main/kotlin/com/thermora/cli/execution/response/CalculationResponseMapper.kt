package com.thermora.cli.execution.response

import com.thermora.cli.diagnostics.PublicDiagnosticPolicy
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.calculation.CalculationExecutionResult
import com.thermora.cli.execution.encoding.CalculationOutputEncodingError
import com.thermora.cli.execution.encoding.CalculationOutputEncodingResult
import com.thermora.cli.execution.error.ErrorMapper
import com.thermora.cli.execution.error.MappedError
import com.thermora.cli.execution.failure.FailureScope
import com.thermora.cli.protocol.json.JsonDataBuildResult
import com.thermora.cli.protocol.json.JsonDataBuilder
import com.thermora.cli.protocol.json.ResponseJsonObjectValidator
import com.thermora.cli.protocol.response.ResponseEnvelope
import com.thermora.foundation.common.diagnostic.Diagnostic

/**
 * Maps calculation outcomes to CLI protocol responses.
 *
 * Classifies failures using the existing ErrorMapper
 * before projecting diagnostics into their public form.
 *
 * Independently verifies encoded JSON payloads before
 * embedding them into response data.
 *
 * Does not execute calculations, invoke model codecs,
 * perform transport I/O or manage response delivery.
 *
 * Unexpected exceptions and cancellation are propagated
 * to the operation owner.
 */
internal class CalculationResponseMapper(
    private val dataBuilder: JsonDataBuilder =
        JsonDataBuilder(),
    private val failures: FailureScope = FailureScope()
) {

    /**
     * Maps successfully encoded calculation output.
     */
    fun mapSuccess(
        requestId: String,
        result: CalculationOutputEncodingResult.Success
    ): MappedCalculationResponse = mapInterruptibly {

        buildSuccess(
            requestId = requestId,
            result = result
        )
    }

    /**
     * Classifies an original Core calculation failure.
     *
     * Classification must occur before public diagnostic
     * projection because projection may replace internal
     * diagnostic codes.
     */
    fun mapCalculationFailure(
        requestId: String,
        result: CalculationExecutionResult.Failure
    ): MappedCalculationResponse = mapInterruptibly {

        val failure = ErrorMapper.fromCalculationFailure(
            result.failure
        )

        buildFailure(
            requestId = requestId,
            failure = failure,
            diagnostics = result.diagnostics
        )
    }

    /**
     * Classifies a typed output encoding failure.
     *
     * Codec failures and response encoding failures
     * retain their respective classification rules.
     */
    fun mapEncodingFailure(
        requestId: String,
        result: CalculationOutputEncodingResult.Failure
    ): MappedCalculationResponse = mapInterruptibly {

        val failure = when (val error = result.error) {

            is CalculationOutputEncodingError.CodecFailure ->

                ErrorMapper.fromOutputCodec(
                    error.error
                )

            is CalculationOutputEncodingError.ResponseFailure ->

                ErrorMapper.fromResponseEncode(
                    error.error
                )
        }

        buildFailure(
            requestId = requestId,
            failure = failure,
            diagnostics = result.diagnostics
        )
    }

    /**
     * Maps an already classified failure.
     *
     * A null request ID is permitted when the request
     * identifier could not be established reliably.
     */
    fun mapFailure(
        requestId: String?,
        failure: MappedError,
        diagnostics: List<Diagnostic> = emptyList()
    ): MappedCalculationResponse = mapInterruptibly {

        buildFailure(
            requestId = requestId,
            failure = failure,
            diagnostics = diagnostics
        )
    }

    /**
     * Constructs the successful calculation data object.
     *
     * Raw JSON insertion is permitted only after an
     * independent standalone object validation.
     */
    private fun buildSuccess(
        requestId: String,
        result: CalculationOutputEncodingResult.Success
    ): MappedCalculationResponse {

        val descriptor = result.descriptor
        val payload = result.payload

        val payloadError = ResponseJsonObjectValidator.validate(
            json = payload.content,
            failures = failures
        )

        if (payloadError != null) {

            return buildFailure(
                requestId = requestId,
                failure = ErrorMapper.fromResponseEncode(
                    payloadError
                ),
                diagnostics = result.diagnostics
            )
        }

        ensureNotInterrupted()

        val data = dataBuilder.build {

            writeStringField(
                "modelId",
                descriptor.id.value
            )

            writeStringField(
                "modelVersion",
                descriptor.version
            )

            writeObjectFieldStart("output")

            writeStringField(
                "schemaId",
                payload.schema.id
            )

            writeNumberField(
                "schemaVersion",
                payload.schema.version
            )

            writeFieldName("payload")

            writeRawValue(payload.content)

            writeEndObject()
        }

        return when (data) {

            is JsonDataBuildResult.Success ->

                MappedCalculationResponse(
                    response = ResponseEnvelope.Success(
                        requestId = requestId,
                        data = data.json,
                        diagnostics =
                            PublicDiagnosticPolicy.project(
                                result.diagnostics
                            )
                    ),
                    intendedExit = CliExitCode.SUCCESS
                )

            is JsonDataBuildResult.Failure ->

                buildFailure(
                    requestId = requestId,
                    failure = ErrorMapper.fromResponseEncode(
                        data.error
                    ),
                    diagnostics = result.diagnostics
                )
        }
    }

    /**
     * Constructs a failure response using an already
     * classified protocol error.
     */
    private fun buildFailure(
        requestId: String?,
        failure: MappedError,
        diagnostics: List<Diagnostic> = emptyList()
    ): MappedCalculationResponse =

        MappedCalculationResponse(
            response = ResponseEnvelope.Failure(
                requestId = requestId,
                error = failure.error,
                diagnostics =
                    PublicDiagnosticPolicy.project(
                        diagnostics
                    )
            ),
            intendedExit = failure.exitCode
        )

    /**
     * Applies consistent interruption semantics to every
     * public mapping operation.
     */
    private inline fun mapInterruptibly(
        operation: () -> MappedCalculationResponse
    ): MappedCalculationResponse {

        return try {

            ensureNotInterrupted()

            val mapped = operation()

            ensureNotInterrupted()

            mapped

        } catch (exception: InterruptedException) {

            Thread.currentThread().interrupt()

            throw exception
        }
    }

    private fun ensureNotInterrupted() {

        if (Thread.currentThread().isInterrupted) {

            throw InterruptedException(
                "Calculation response mapping was interrupted"
            )
        }
    }
}
