package com.thermora.cli.execution

/**
 * Identifies the current phase of a CLI operation.
 *
 * Phases provide context for exception classification.
 * They do not determine whether response delivery is safe.
 *
 * Commands may skip phases that are not applicable
 * to their execution.
 */
internal enum class ProcessExecutionPhase {

    STARTUP,

    COMMAND_PARSING,

    BOOTSTRAP,

    REQUEST_PREPARATION,

    COMMAND_EXECUTION,

    RESPONSE_PREPARATION,

    RESPONSE_DELIVERY,

    COMPLETED
}
