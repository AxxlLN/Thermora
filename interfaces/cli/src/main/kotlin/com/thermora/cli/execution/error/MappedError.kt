package com.thermora.cli.execution.error

import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.protocol.error.ProtocolError

/**
 * Represents a classified CLI failure together with
 * its corresponding process exit code.
 *
 * Does not contain request context, diagnostics
 * or response delivery state.
 */
internal data class MappedError(
    val error: ProtocolError,
    val exitCode: CliExitCode
)
