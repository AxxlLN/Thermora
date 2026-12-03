package com.thermora.cli.protocol.json

/** Failures while constructing or validating JSON for a CLI response. */
internal enum class ResponseEncodeError {
    INVALID_RESPONSE,
    RESPONSE_LIMIT_EXCEEDED,
    RESPONSE_TOO_LARGE
}
