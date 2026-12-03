package com.thermora.cli.process

/**
 * Defines the output mode of a CLI operation.
 */
internal enum class ProcessOutputMode {

    /**
     * No command has been successfully resolved.
     */
    UNRESOLVED,

    /**
     * Human-readable command output.
     */
    HUMAN,

    /**
     * Machine-readable protocol response.
     */
    MACHINE
}