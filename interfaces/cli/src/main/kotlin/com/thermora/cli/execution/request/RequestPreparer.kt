package com.thermora.cli.execution.request

import com.thermora.application.ports.codec.SnapshotCodecResult
import com.thermora.application.ports.snapshot.SnapshotPayload
import com.thermora.application.ports.snapshot.SnapshotSchema
import com.thermora.calculation.api.metadata.CalculationModelId
import com.thermora.calculation.api.model.CalculationInput
import com.thermora.calculation.api.model.CalculationOutput
import com.thermora.cli.binding.ModelBinding
import com.thermora.cli.binding.ModelBindingRegistry
import com.thermora.cli.execution.error.DispatchFailure
import com.thermora.cli.execution.error.ErrorMapper
import com.thermora.cli.execution.error.MappedError
import com.thermora.cli.protocol.request.RequestDecodeResult
import com.thermora.cli.protocol.request.RequestEnvelope
import com.thermora.cli.protocol.request.StrictJsonRequestDecoder
import com.thermora.cli.transport.BoundedInputReader
import com.thermora.cli.transport.InputReadResult
import java.io.InputStream

/**
 * Prepares a CLI request for typed model execution.
 *
 * Performs bounded transport reading, protocol decoding,
 * model resolution, compatibility checks and input decoding.
 *
 * Does not perform physical validation, execute calculations,
 * project diagnostics or write protocol responses.
 *
 * Reports a trusted request identifier as soon as
 * protocol decoding establishes it.
 *
 * The identifier is reported before model resolution,
 * input decoding or protocol failure mapping.
 *
 * No identifier is reported when transport reading fails
 * or protocol decoding cannot establish a trusted identifier.
 *
 * Exceptions thrown by the identifier callback
 * are propagated to the caller.
 *
 * The caller retains ownership of the input stream.
 */
internal class RequestPreparer(
    private val bindings: ModelBindingRegistry,
    private val inputReader: BoundedInputReader =
        BoundedInputReader(),
    private val requestDecoder: StrictJsonRequestDecoder =
        StrictJsonRequestDecoder(),
    private val onTrustedRequestId: (String) -> Unit = {}
) {

    /**
     * Reads and prepares a single request.
     *
     * Expected failures are returned as typed results.
     * Unexpected exceptions are propagated to the caller.
     */
    fun prepare(
        input: InputStream
    ): RequestPreparationResult {

        try {

            ensureNotInterrupted()

            val readResult = inputReader.read(input)

            ensureNotInterrupted()

            val json = when (readResult) {

                is InputReadResult.Success ->
                    readResult.text

                is InputReadResult.Failure ->
                    return failure(
                        requestId = null,
                        error = ErrorMapper.fromInputRead(
                            readResult.error
                        )
                    )
            }

            val decodeResult = requestDecoder.decode(json)

            ensureNotInterrupted()

            val trustedRequestId = when (decodeResult) {

                is RequestDecodeResult.Success ->
                    decodeResult.request.requestId

                is RequestDecodeResult.Failure ->
                    decodeResult.requestId
            }

            if (trustedRequestId != null) {

                onTrustedRequestId(trustedRequestId)

                ensureNotInterrupted()
            }

            val request = when (decodeResult) {

                is RequestDecodeResult.Success ->
                    decodeResult.request

                is RequestDecodeResult.Failure ->
                    return failure(
                        requestId = decodeResult.requestId,
                        error = ErrorMapper.fromRequestDecode(
                            decodeResult
                        )
                    )
            }

            return resolve(request)

        } catch (exception: InterruptedException) {

            Thread.currentThread().interrupt()

            throw exception
        }
    }

    /**
     * Resolves the requested model and verifies compatibility
     * before invoking its input codec.
     */
    private fun resolve(
        request: RequestEnvelope
    ): RequestPreparationResult {

        ensureNotInterrupted()

        val modelId = CalculationModelId(
            request.modelId
        )

        val binding = bindings.find(modelId)
            ?: return dispatchFailure(
                request,
                DispatchFailure.MODEL_NOT_FOUND
            )

        val modelVersion = binding.descriptor.version
        ensureNotInterrupted()

        if (request.modelVersion != modelVersion) {
            return dispatchFailure(
                request,
                DispatchFailure.MODEL_VERSION_MISMATCH
            )
        }

        val schema = binding.inputSchema
        ensureNotInterrupted()

        if (request.input.schemaId != schema.id) {

            return dispatchFailure(
                request,
                DispatchFailure.INPUT_SCHEMA_MISMATCH
            )
        }

        if (
            request.input.schemaVersion !=
            schema.version
        ) {
            return dispatchFailure(
                request,
                DispatchFailure.UNSUPPORTED_INPUT_SCHEMA
            )
        }

        return decodeInput(
            request = request,
            binding = binding
        )
    }

    /**
     * Captures the binding's generic types and decodes
     * the original model input payload.
     */
    private fun <
            I : CalculationInput,
            O : CalculationOutput
            > decodeInput(
        request: RequestEnvelope,
        binding: ModelBinding<I, O>
    ): RequestPreparationResult {

        ensureNotInterrupted()

        val payload = SnapshotPayload(
            schema = SnapshotSchema(
                id = request.input.schemaId,
                version = request.input.schemaVersion
            ),
            content = request.input.payload
        )

        val result = binding.inputCodec.decode(payload)

        ensureNotInterrupted()

        return when (result) {

            is SnapshotCodecResult.Success -> {

                val value = result.value

                if (!binding.model.inputType.isInstance(value)) {

                    failure(
                        requestId = request.requestId,
                        error = ErrorMapper.internalError()
                    )

                } else {

                    RequestPreparationResult.Success(
                        PreparedRequest(
                            requestId = request.requestId,
                            binding = binding,
                            input = value
                        )
                    )
                }
            }

            is SnapshotCodecResult.Failure ->

                failure(
                    requestId = request.requestId,
                    error = ErrorMapper.fromInputCodec(
                        result.error
                    )
                )
        }
    }

    private fun dispatchFailure(
        request: RequestEnvelope,
        error: DispatchFailure
    ): RequestPreparationResult.Failure =
        failure(
            requestId = request.requestId,
            error = ErrorMapper.fromDispatch(error)
        )

    private fun failure(
        requestId: String?,
        error: MappedError
    ): RequestPreparationResult.Failure =
        RequestPreparationResult.Failure(
            requestId = requestId,
            error = error
        )

    private fun ensureNotInterrupted() {

        if (Thread.currentThread().isInterrupted) {

            throw InterruptedException(
                "CLI request preparation was interrupted"
            )
        }
    }
}
