package com.thermora.cli.process

import com.thermora.cli.execution.error.MappedError

/**
 * Represents a classified CLI process failure.
 *
 * Raw exceptions, stack traces and exception messages
 * are intentionally excluded from this representation.
 *
 * Fatal failures are not represented because they must
 * not enter the normal process recovery path.
 */
internal sealed interface ProcessFailure {

    /**
     * An unexpected failure that can be reported
     * through the existing public error contract.
     */
    data class Recoverable(
        val error: MappedError
    ) : ProcessFailure

    /**
     * Execution was interrupted.
     *
     * The process boundary is responsible for preserving
     * or restoring the thread interruption flag.
     */
    data object Interrupted : ProcessFailure

    /**
     * Execution was cancelled.
     */
    data object Cancelled : ProcessFailure
}