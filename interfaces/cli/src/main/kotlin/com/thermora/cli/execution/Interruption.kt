package com.thermora.cli.execution

internal fun ensureExecutionNotInterrupted() {
    if (Thread.currentThread().isInterrupted) {
        throw InterruptedException("CLI execution was interrupted")
    }
}
