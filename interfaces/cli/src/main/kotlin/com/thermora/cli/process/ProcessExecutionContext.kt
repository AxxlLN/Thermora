package com.thermora.cli.process

import com.thermora.cli.execution.ProcessExecutionPhase

/**
 * Holds execution metadata for a single CLI operation.
 *
 * This context is operation-scoped and is not thread-safe.
 *
 * It does not own streams, execute commands, classify
 * exceptions or manage response delivery.
 */
internal class ProcessExecutionContext {

    var phase: ProcessExecutionPhase =
        ProcessExecutionPhase.STARTUP
        private set

    var outputMode: ProcessOutputMode =
        ProcessOutputMode.UNRESOLVED
        private set

    var trustedRequestId: String? = null
        private set

    /**
     * Advances the operation to the specified phase.
     *
     * Commands may skip phases but cannot return
     * to an earlier phase.
     */
    fun enterPhase(next: ProcessExecutionPhase) {

        ensureActive()

        check(next.ordinal >= phase.ordinal) {
            "Cannot return to an earlier execution phase"
        }

        phase = next
    }

    /**
     * Selects the output mode after command resolution.
     *
     * Once selected, the mode cannot be changed.
     */
    fun selectOutputMode(mode: ProcessOutputMode) {

        ensureActive()

        require(mode != ProcessOutputMode.UNRESOLVED) {
            "Cannot select an unresolved output mode"
        }

        check(
            outputMode == ProcessOutputMode.UNRESOLVED ||
                    outputMode == mode
        ) {
            "Process output mode has already been selected"
        }

        outputMode = mode
    }

    /**
     * Records a request identifier already validated
     * by the protocol decoder.
     *
     * This method does not establish protocol-level trust.
     * The caller must supply an already trusted identifier.
     */
    fun acceptTrustedRequestId(requestId: String) {

        ensureActive()

        check(outputMode == ProcessOutputMode.MACHINE) {
            "Trusted request ID requires machine output mode"
        }

        check(
            phase == ProcessExecutionPhase.REQUEST_PREPARATION
        ) {
            "Trusted request ID requires request preparation"
        }

        check(
            trustedRequestId == null ||
                    trustedRequestId == requestId
        ) {
            "Trusted request ID has already been established"
        }

        trustedRequestId = requestId
    }

    private fun ensureActive() {

        check(phase != ProcessExecutionPhase.COMPLETED) {
            "CLI operation has already completed"
        }
    }
}