package com.thermora.cli.execution.encoding

import com.thermora.application.ports.codec.SnapshotCodecError
import com.thermora.application.ports.codec.SnapshotCodecResult
import com.thermora.application.ports.snapshot.SnapshotPayload
import com.thermora.calculation.api.model.CalculationInput
import com.thermora.calculation.api.model.CalculationOutput
import com.thermora.cli.execution.calculation.CalculationExecutionResult
import com.thermora.cli.execution.failure.FailureScope
import com.thermora.cli.protocol.json.ProtocolJsonFactory
import com.thermora.cli.protocol.json.ResponseJsonObjectValidator
import com.thermora.cli.protocol.json.ResponseEncodeError
import com.thermora.foundation.common.diagnostic.Diagnostic

/**
 * Encodes successfully calculated model outputs using
 * their associated snapshot codecs.
 *
 * Verifies output schema compatibility, UTF-8 byte limits
 * and strict JSON object structure.
 *
 * Preserves original calculation diagnostics.
 *
 * Does not execute models, validate physical inputs,
 * classify protocol errors, construct response envelopes
 * or perform transport I/O.
 *
 * Unexpected exceptions and cancellation are propagated
 * to the operation owner.
 */
internal class CalculationOutputEncoder(
    private val maxBytes: Int =
        ProtocolJsonFactory.MAX_RESPONSE_JSON_BYTES,
    private val failures: FailureScope = FailureScope()
) {

    init {

        require(
            maxBytes in
                    1..ProtocolJsonFactory.MAX_RESPONSE_JSON_BYTES
        ) {
            "Output payload byte limit is outside " +
                    "the supported range"
        }
    }

    /**
     * Encodes a successful calculation result.
     *
     * Failed calculations cannot be passed to this method.
     */
    fun encode(
        result: CalculationExecutionResult.Success<*, *>
    ): CalculationOutputEncodingResult {

        return try {

            ensureNotInterrupted()

            val encoded = encodeTyped(result)

            ensureNotInterrupted()

            encoded

        } catch (exception: InterruptedException) {

            Thread.currentThread().interrupt()

            throw exception
        }
    }

    /**
     * Captures the relationship between the output value
     * and its corresponding snapshot codec.
     */
    private fun <
            I : CalculationInput,
            O : CalculationOutput
            > encodeTyped(
        result: CalculationExecutionResult.Success<I, O>
    ): CalculationOutputEncodingResult {

        val binding = result.binding
        val codec = binding.outputCodec
        val expectedSchema = binding.outputSchema

        ensureNotInterrupted()
        val encoded = codec.encode(result.output)

        ensureNotInterrupted()

        return when (encoded) {

            is SnapshotCodecResult.Success ->

                verifyPayload(
                    result = result,
                    payload = encoded.value,
                    expectedSchemaId = expectedSchema.id,
                    expectedSchemaVersion = expectedSchema.version
                )

            is SnapshotCodecResult.Failure ->

                codecFailure(
                    error = encoded.error,
                    diagnostics = result.diagnostics
                )
        }
    }

    /**
     * Verifies the encoded payload before exposing it
     * to the response mapping stage.
     */
    private fun verifyPayload(
        result: CalculationExecutionResult.Success<*, *>,
        payload: SnapshotPayload,
        expectedSchemaId: String,
        expectedSchemaVersion: Int
    ): CalculationOutputEncodingResult {

        if (payload.schema.id != expectedSchemaId) {

            return codecFailure(
                error = SnapshotCodecError.SCHEMA_MISMATCH,
                diagnostics = result.diagnostics
            )
        }

        if (payload.schema.version != expectedSchemaVersion) {

            return codecFailure(
                error = SnapshotCodecError.UNSUPPORTED_SCHEMA,
                diagnostics = result.diagnostics
            )
        }

        ensureNotInterrupted()

        val jsonError = ResponseJsonObjectValidator.validate(
            json = payload.content,
            maxBytes = maxBytes,
            failures = failures
        )

        if (jsonError != null) {

            return responseFailure(
                error = jsonError,
                diagnostics = result.diagnostics
            )
        }

        return CalculationOutputEncodingResult.Success(
            descriptor = result.binding.descriptor,
            payload = payload,
            diagnostics = result.diagnostics
        )
    }

    private fun codecFailure(
        error: SnapshotCodecError,
        diagnostics: List<Diagnostic>
    ): CalculationOutputEncodingResult.Failure =

        CalculationOutputEncodingResult.Failure(
            error = CalculationOutputEncodingError
                .CodecFailure(error),
            diagnostics = diagnostics
        )

    private fun responseFailure(
        error: ResponseEncodeError,
        diagnostics: List<Diagnostic>
    ): CalculationOutputEncodingResult.Failure =

        CalculationOutputEncodingResult.Failure(
            error = CalculationOutputEncodingError
                .ResponseFailure(error),
            diagnostics = diagnostics
        )

    private fun ensureNotInterrupted() {

        if (Thread.currentThread().isInterrupted) {

            throw InterruptedException(
                "Calculation output encoding was interrupted"
            )
        }
    }
}
