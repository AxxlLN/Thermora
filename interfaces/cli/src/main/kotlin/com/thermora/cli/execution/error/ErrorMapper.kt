package com.thermora.cli.execution.error

import com.thermora.application.ports.codec.SnapshotCodecError
import com.thermora.cli.command.CommandParseError
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.protocol.error.ProtocolError
import com.thermora.cli.protocol.error.ProtocolErrorCode
import com.thermora.cli.protocol.error.ProtocolErrorStage
import com.thermora.cli.protocol.request.RequestDecodeResult
import com.thermora.cli.protocol.response.ResponseEncodeError
import com.thermora.cli.transport.InputReadError
import com.thermora.cli.transport.OutputWriteError
import com.thermora.cli.transport.OutputWriteResult
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import com.thermora.foundation.common.result.CalculationResult

/**
 * Maps typed CLI and Core failures to stable protocol errors
 * and process exit codes.
 *
 * This component is stateless and deterministic.
 *
 * It does not perform I/O, execute calculations, handle
 * exceptions or manage response delivery.
 */
internal object ErrorMapper {

    /**
     * Reserved internal diagnostic codes of Thermora Core v1.0.0.
     *
     * Classification relies on the diagnostic code convention
     * of the built-in models, not on verified diagnostic provenance.
     */
    private val internalCalculationCodes = setOf(
        "CALCULATION_MODEL_NOT_FOUND",
        "CALCULATION_INPUT_TYPE_MISMATCH",
        "CALCULATION_OUTPUT_TYPE_MISMATCH",
        "CALCULATION_EXECUTION_FAILED",
        "CALCULATION_INVALID_OUTPUT",
        "CALCULATION_MODEL_ALREADY_REGISTERED"
    )

    /**
     * Maps command-line argument parsing failures.
     */
    fun fromCommandParse(
        error: CommandParseError
    ): MappedError = when (error) {

        CommandParseError.UNKNOWN_COMMAND -> mapped(
            ProtocolErrorStage.COMMAND,
            ProtocolErrorCode.UNKNOWN_COMMAND,
            "Unknown command",
            CliExitCode.INVALID_REQUEST
        )

        CommandParseError.INVALID_ARGUMENTS -> mapped(
            ProtocolErrorStage.COMMAND,
            ProtocolErrorCode.INVALID_ARGUMENTS,
            "Invalid command arguments",
            CliExitCode.INVALID_REQUEST
        )

        CommandParseError.INVALID_MODEL_ID -> mapped(
            ProtocolErrorStage.COMMAND,
            ProtocolErrorCode.INVALID_MODEL_ID,
            "Invalid model identifier",
            CliExitCode.INVALID_REQUEST
        )
    }

    /**
     * Maps failures encountered while reading a request.
     */
    fun fromInputRead(
        error: InputReadError
    ): MappedError = when (error) {

        InputReadError.EMPTY_REQUEST -> mapped(
            ProtocolErrorStage.TRANSPORT,
            ProtocolErrorCode.EMPTY_REQUEST,
            "Request is empty",
            CliExitCode.INVALID_REQUEST
        )

        InputReadError.INVALID_UTF8 -> mapped(
            ProtocolErrorStage.TRANSPORT,
            ProtocolErrorCode.INVALID_UTF8,
            "Request contains invalid UTF-8",
            CliExitCode.INVALID_REQUEST
        )

        InputReadError.UNEXPECTED_BOM -> mapped(
            ProtocolErrorStage.TRANSPORT,
            ProtocolErrorCode.UNEXPECTED_BOM,
            "UTF-8 BOM is not allowed",
            CliExitCode.INVALID_REQUEST
        )

        InputReadError.REQUEST_TOO_LARGE -> mapped(
            ProtocolErrorStage.TRANSPORT,
            ProtocolErrorCode.REQUEST_TOO_LARGE,
            "Request exceeds 2097152 bytes",
            CliExitCode.INVALID_REQUEST
        )

        InputReadError.INPUT_READ_FAILED -> mapped(
            ProtocolErrorStage.TRANSPORT,
            ProtocolErrorCode.INPUT_READ_FAILED,
            "Failed to read request from input stream",
            CliExitCode.INTERNAL_ERROR
        )
    }

    /**
     * Preserves the protocol error produced by the request decoder.
     *
     * The trusted request ID remains the responsibility
     * of the operation owner.
     */
    fun fromRequestDecode(
        failure: RequestDecodeResult.Failure
    ): MappedError = MappedError(
        error = failure.error,
        exitCode = CliExitCode.INVALID_REQUEST
    )

    /**
     * Maps model dispatch and schema resolution failures.
     */
    fun fromDispatch(
        error: DispatchFailure
    ): MappedError = when (error) {

        DispatchFailure.MODEL_NOT_FOUND -> mapped(
            ProtocolErrorStage.DISPATCH,
            ProtocolErrorCode.MODEL_NOT_FOUND,
            "Requested model is not registered",
            CliExitCode.INVALID_REQUEST
        )

        DispatchFailure.MODEL_VERSION_MISMATCH -> mapped(
            ProtocolErrorStage.DISPATCH,
            ProtocolErrorCode.MODEL_VERSION_MISMATCH,
            "Requested model version does not match",
            CliExitCode.INVALID_REQUEST
        )

        DispatchFailure.INPUT_SCHEMA_MISMATCH -> mapped(
            ProtocolErrorStage.DISPATCH,
            ProtocolErrorCode.INPUT_SCHEMA_MISMATCH,
            "Input schema ID does not match",
            CliExitCode.INVALID_REQUEST
        )

        DispatchFailure.UNSUPPORTED_INPUT_SCHEMA -> mapped(
            ProtocolErrorStage.DISPATCH,
            ProtocolErrorCode.UNSUPPORTED_INPUT_SCHEMA,
            "Input schema version is not supported",
            CliExitCode.INVALID_REQUEST
        )

        DispatchFailure.SCHEMA_RESOURCE_UNAVAILABLE -> mapped(
            ProtocolErrorStage.DISPATCH,
            ProtocolErrorCode.SCHEMA_RESOURCE_UNAVAILABLE,
            "Requested model schema is unavailable",
            CliExitCode.INTERNAL_ERROR
        )
    }

    /**
     * Maps failures encountered while decoding model input.
     */
    fun fromInputCodec(
        error: SnapshotCodecError
    ): MappedError = when (error) {

        SnapshotCodecError.SCHEMA_MISMATCH -> mapped(
            ProtocolErrorStage.INPUT,
            ProtocolErrorCode.INPUT_SCHEMA_MISMATCH,
            "Input schema ID does not match",
            CliExitCode.INVALID_REQUEST
        )

        SnapshotCodecError.UNSUPPORTED_SCHEMA -> mapped(
            ProtocolErrorStage.INPUT,
            ProtocolErrorCode.UNSUPPORTED_INPUT_SCHEMA,
            "Input schema version is not supported",
            CliExitCode.INVALID_REQUEST
        )

        SnapshotCodecError.INVALID_PAYLOAD -> mapped(
            ProtocolErrorStage.INPUT,
            ProtocolErrorCode.INVALID_INPUT_PAYLOAD,
            "Invalid model input payload",
            CliExitCode.INVALID_REQUEST
        )

        SnapshotCodecError.INVALID_VALUE -> mapped(
            ProtocolErrorStage.INPUT,
            ProtocolErrorCode.INVALID_INPUT_VALUE,
            "Model input contains an invalid value",
            CliExitCode.INVALID_REQUEST
        )

        SnapshotCodecError.INTERNAL_ERROR -> mapped(
            ProtocolErrorStage.INPUT,
            ProtocolErrorCode.INPUT_DECODING_FAILED,
            "Model input could not be decoded",
            CliExitCode.INTERNAL_ERROR
        )
    }

    /**
     * Maps failures encountered while encoding model output.
     */
    fun fromOutputCodec(
        error: SnapshotCodecError
    ): MappedError = when (error) {

        SnapshotCodecError.SCHEMA_MISMATCH,
        SnapshotCodecError.UNSUPPORTED_SCHEMA,
        SnapshotCodecError.INVALID_PAYLOAD,
        SnapshotCodecError.INVALID_VALUE,
        SnapshotCodecError.INTERNAL_ERROR -> outputEncodingFailed()
    }

    /**
     * Classifies a Core calculation failure after successful
     * CLI model dispatch.
     *
     * Classification must be performed on the original diagnostics,
     * before applying the public diagnostic policy.
     */
    fun fromCalculationFailure(
        failure: CalculationResult.Failure
    ): MappedError {

        val hasInternalError = failure.diagnostics.any { diagnostic ->
            diagnostic.severity == DiagnosticSeverity.ERROR &&
                    diagnostic.code in internalCalculationCodes
        }

        return if (hasInternalError) {
            internalError()
        } else {
            mapped(
                ProtocolErrorStage.CALCULATION,
                ProtocolErrorCode.CALCULATION_FAILED,
                "Calculation could not be completed",
                CliExitCode.CALCULATION_FAILED
            )
        }
    }

    /**
     * Maps failures encountered while encoding a response envelope.
     */
    fun fromResponseEncode(
        error: ResponseEncodeError
    ): MappedError = when (error) {

        ResponseEncodeError.INVALID_RESPONSE,
        ResponseEncodeError.RESPONSE_LIMIT_EXCEEDED ->
            outputEncodingFailed()

        ResponseEncodeError.RESPONSE_TOO_LARGE ->
            responseTooLarge()
    }

    /**
     * Maps output preparation failures that occurred before I/O.
     *
     * A failure after an attempted write must not be converted
     * into another protocol response.
     *
     * The caller remains responsible for tracking whether
     * output I/O has actually been attempted.
     */
    fun fromOutputPreparation(
        failure: OutputWriteResult.Failure
    ): MappedError {

        require(!failure.outputMayBePartial) {
            "Output preparation failure must precede output I/O"
        }

        return when (failure.error) {

            OutputWriteError.INVALID_UTF8,
            OutputWriteError.UNEXPECTED_BOM,
            OutputWriteError.EMPTY_RESPONSE ->
                outputEncodingFailed()

            OutputWriteError.RESPONSE_TOO_LARGE ->
                responseTooLarge()

            OutputWriteError.OUTPUT_WRITE_FAILED ->
                throw IllegalArgumentException(
                    "Output write failure cannot be mapped " +
                            "to a new protocol response"
                )
        }
    }

    /**
     * Represents an established CLI configuration failure.
     */
    fun invalidConfiguration(): MappedError = mapped(
        ProtocolErrorStage.INTERNAL,
        ProtocolErrorCode.INVALID_CONFIGURATION,
        "CLI configuration is invalid",
        CliExitCode.INTERNAL_ERROR
    )

    /**
     * Represents an established technical validation failure.
     *
     * A completed validation report with isValid=false
     * is not a technical validation failure.
     */
    fun validationFailed(): MappedError = mapped(
        ProtocolErrorStage.VALIDATION,
        ProtocolErrorCode.VALIDATION_FAILED,
        "Validation could not be performed",
        CliExitCode.INTERNAL_ERROR
    )

    /**
     * Represents an internal execution failure.
     */
    fun internalError(): MappedError = mapped(
        ProtocolErrorStage.INTERNAL,
        ProtocolErrorCode.INTERNAL_ERROR,
        "An internal error occurred",
        CliExitCode.INTERNAL_ERROR
    )

    private fun outputEncodingFailed(): MappedError = mapped(
        ProtocolErrorStage.OUTPUT,
        ProtocolErrorCode.OUTPUT_ENCODING_FAILED,
        "Response could not be encoded",
        CliExitCode.INTERNAL_ERROR
    )

    private fun responseTooLarge(): MappedError = mapped(
        ProtocolErrorStage.OUTPUT,
        ProtocolErrorCode.RESPONSE_TOO_LARGE,
        "Response exceeds the UTF-8 byte limit",
        CliExitCode.INTERNAL_ERROR
    )

    private fun mapped(
        stage: ProtocolErrorStage,
        code: ProtocolErrorCode,
        message: String,
        exitCode: CliExitCode
    ): MappedError = MappedError(
        error = ProtocolError(
            stage = stage,
            code = code,
            message = message
        ),
        exitCode = exitCode
    )
}
