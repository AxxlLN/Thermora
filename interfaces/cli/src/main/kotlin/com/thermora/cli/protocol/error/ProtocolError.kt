package com.thermora.cli.protocol.error

/**
 * Machine-readable error returned by the CLI.
 *
 * Messages are intended for presentation and logging.
 * Clients must use the error code for programmatic
 * error handling.
 */
internal data class ProtocolError(
    val stage: ProtocolErrorStage,
    val code: ProtocolErrorCode,
    val message: String
)