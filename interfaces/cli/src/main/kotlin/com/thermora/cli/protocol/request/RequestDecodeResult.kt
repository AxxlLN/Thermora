package com.thermora.cli.protocol.request

import com.thermora.cli.protocol.error.ProtocolError

/**
 * Result of decoding a CLI request envelope.
 */
internal sealed interface RequestDecodeResult {

    data class Success(
        val request: RequestEnvelope
    ) : RequestDecodeResult

    data class Failure(
        val requestId: String?,
        val error: ProtocolError
    ) : RequestDecodeResult
}