package com.thermora.cli.execution.calculation

import com.thermora.application.core.ThermoraCore
import com.thermora.calculation.api.metadata.CalculationModelId
import com.thermora.calculation.api.model.CalculationInput
import com.thermora.calculation.api.model.CalculationModel
import com.thermora.calculation.api.model.CalculationOutput
import com.thermora.calculation.api.validation.ValidationReport
import com.thermora.cli.execution.ensureExecutionNotInterrupted
import com.thermora.cli.execution.failure.ClassifiedFailure
import com.thermora.cli.execution.failure.FailureDisposition
import com.thermora.cli.execution.failure.FailureScope
import com.thermora.cli.execution.failure.inspectPreservingInterrupt
import com.thermora.foundation.common.result.CalculationResult
import java.util.concurrent.CancellationException
import kotlin.reflect.KClass

internal class InterruptibleCalculationModel<I : CalculationInput, O : CalculationOutput>(
    private val delegate: CalculationModel<I, O>
) : CalculationModel<I, O> by delegate {

    init {
        require(delegate !is InterruptibleCalculationModel<*, *>) {
            "A calculation model cannot be decorated twice"
        }
    }

    override fun validate(input: I): ValidationReport =
        execute { delegate.validate(input) }

    override fun calculate(input: I): CalculationResult<O> =
        execute { delegate.calculate(input) }

    private inline fun <R> execute(operation: () -> R): R {
        ensureExecutionNotInterrupted()
        val result = try {
            operation()
        } catch (exception: Exception) {
            val decision = inspectPreservingInterrupt(exception)
            if (decision.disposition == FailureDisposition.RECOVERABLE) throw exception
            throw CoreModelAbort(decision)
        }
        ensureExecutionNotInterrupted()
        return result
    }
}

// Both Core 1.0.0 execution layers pass cancellation through unchanged.
// This signal travels only between the registered model and the CLI Core call.
private class CoreModelAbort(val decision: ClassifiedFailure) : CancellationException()

internal fun <O : CalculationOutput> ThermoraCore.calculateWithFailureScope(
    modelId: CalculationModelId,
    input: CalculationInput,
    expectedOutputType: KClass<O>,
    failures: FailureScope
): CalculationResult<O> =
    try {
        calculate(modelId, input, expectedOutputType)
    } catch (abort: CoreModelAbort) {
        failures.propagate(abort.decision)
    }
