package com.thermora.cli.protocol.error

/**
 * Machine-readable error codes of CLI Protocol v1.
 */
internal enum class ProtocolErrorCode {

    // Command
    UNKNOWN_COMMAND,
    INVALID_ARGUMENTS,

    // Transport
    EMPTY_REQUEST,
    INVALID_UTF8,
    UNEXPECTED_BOM,
    REQUEST_TOO_LARGE,
    INPUT_READ_FAILED,

    // Protocol
    INVALID_JSON,
    INVALID_REQUEST,
    UNSUPPORTED_PROTOCOL_VERSION,
    INVALID_REQUEST_ID,
    INVALID_MODEL_ID,

    // Dispatch
    MODEL_NOT_FOUND,
    MODEL_VERSION_MISMATCH,

    // Input
    INPUT_SCHEMA_MISMATCH,
    UNSUPPORTED_INPUT_SCHEMA,
    INVALID_INPUT_PAYLOAD,
    INVALID_INPUT_VALUE,
    INPUT_DECODING_FAILED,

    // Validation
    VALIDATION_FAILED,

    // Calculation
    CALCULATION_FAILED,

    // Output
    OUTPUT_ENCODING_FAILED,
    RESPONSE_TOO_LARGE,

    // Configuration
    SCHEMA_RESOURCE_UNAVAILABLE,
    INVALID_CONFIGURATION,

    // Internal
    INTERNAL_ERROR
}