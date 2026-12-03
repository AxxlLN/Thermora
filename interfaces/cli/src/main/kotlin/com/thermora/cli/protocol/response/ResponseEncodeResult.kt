package com.thermora.cli.protocol.response

import com.thermora.cli.protocol.json.ResponseEncodeError

internal sealed interface ResponseEncodeResult {
    data class Success(val json: String) : ResponseEncodeResult

    data class Failure(
        val error: ResponseEncodeError,
        val message: String
    ) : ResponseEncodeResult
}
