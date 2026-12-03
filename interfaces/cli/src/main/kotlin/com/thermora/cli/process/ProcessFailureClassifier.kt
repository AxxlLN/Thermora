package com.thermora.cli.process

import com.thermora.cli.execution.error.ErrorMapper
import com.thermora.cli.execution.failure.ClassifiedFailure
import com.thermora.cli.execution.failure.FailureDisposition
import com.thermora.cli.execution.failure.FailurePolicy

/** Maps the shared classification into a CLI process outcome. */
internal object ProcessFailureClassifier {
    fun classify(exception: Exception, interrupted: Boolean): ProcessFailure =
        map(FailurePolicy.inspect(exception, interrupted))

    fun map(decision: ClassifiedFailure): ProcessFailure =
        when (decision.disposition) {
            FailureDisposition.RECOVERABLE -> ProcessFailure.Recoverable(ErrorMapper.internalError())
            FailureDisposition.INTERRUPTED -> ProcessFailure.Interrupted
            FailureDisposition.CANCELLED -> ProcessFailure.Cancelled
            FailureDisposition.REJECTED -> throw decision.original
        }
}
