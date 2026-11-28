package com.thermora.cli.protocol.response

internal sealed interface ResponseEncodeResult {
    data class Success(val json: String) : ResponseEncodeResult

    data class Failure(
        val error: ResponseEncodeError,
        val message: String
    ) : ResponseEncodeResult
}

internal enum class ResponseEncodeError {
    INVALID_RESPONSE,
    RESPONSE_LIMIT_EXCEEDED,
    RESPONSE_TOO_LARGE
}
