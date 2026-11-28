package com.thermora.cli.protocol.request

/**
 * Input snapshot supplied by a CLI client.
 *
 * The payload contains the original JSON object text.
 * Model-specific decoding is delegated to SnapshotCodec.
 */
internal data class RequestInput(
    val schemaId: String,
    val schemaVersion: Int,
    val payload: String
)