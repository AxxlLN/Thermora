package com.thermora.cli.protocol

/**
 * Structural and semantic limits of CLI Protocol v1.
 *
 * Transport byte limits are defined separately
 * in TransportLimits.
 */
internal object ProtocolLimits {

    const val MAX_JSON_DEPTH: Int = 40

    const val MAX_REQUEST_ID_LENGTH: Int = 128

    const val MAX_MODEL_ID_LENGTH: Int = 128

    const val MAX_MODEL_VERSION_LENGTH: Int = 128

    const val MAX_SCHEMA_ID_LENGTH: Int = 256

    const val MAX_PAYLOAD_BYTES: Int = 1024 * 1024

    const val MAX_PAYLOAD_DEPTH: Int = 32

    const val MAX_PAYLOAD_ARRAY_LENGTH: Int = 256

    const val MAX_PAYLOAD_STRING_LENGTH: Int = 256

    const val MAX_PAYLOAD_FIELD_NAME_LENGTH: Int = 256

    const val MAX_NUMBER_LENGTH: Int = 64

    const val MAX_DIAGNOSTICS: Int = 256

    const val MAX_DIAGNOSTIC_DETAILS: Int = 256

    const val MAX_MESSAGE_LENGTH: Int = 8192
}