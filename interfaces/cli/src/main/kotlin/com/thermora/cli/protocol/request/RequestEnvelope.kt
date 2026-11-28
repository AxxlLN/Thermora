package com.thermora.cli.protocol.request

/**
 * Request envelope shared by validate and calculate.
 *
 * Instances are created after protocol-level decoding
 * and validation.
 */
internal data class RequestEnvelope(
    val protocolVersion: Int,
    val requestId: String,
    val modelId: String,
    val modelVersion: String,
    val input: RequestInput
)