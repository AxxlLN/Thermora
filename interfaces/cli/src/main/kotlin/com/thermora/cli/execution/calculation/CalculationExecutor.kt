package com.thermora.cli.execution.calculation

import com.thermora.application.core.ThermoraCore
import com.thermora.calculation.api.model.CalculationInput
import com.thermora.calculation.api.model.CalculationOutput
import com.thermora.cli.execution.request.PreparedRequest
import com.thermora.foundation.common.result.CalculationResult

/**
 * Executes prepared calculation requests through Thermora Core.
 *
 * Preserves the relationship between the calculation model,
 * its input type, output type and compatible snapshot codecs.
 *
 * Physical validation is performed by the calculation engine.
 * This executor does not validate the model input separately.
 *
 * Original Core diagnostics are preserved without modification.
 *
 * Does not perform serialization, error classification,
 * public diagnostic projection or response delivery.
 *
 * Unexpected exceptions and cancellation are propagated
 * to the operation owner.
 */
internal class CalculationExecutor(
    private val core: ThermoraCore
) {

    /**
     * Executes a prepared calculation request.
     */
    fun execute(
        request: PreparedRequest<*, *>
    ): CalculationExecutionResult {

        return try {

            ensureNotInterrupted()

            val result = executeTyped(request)

            ensureNotInterrupted()

            result

        } catch (exception: InterruptedException) {

            Thread.currentThread().interrupt()

            throw exception
        }
    }

    /**
     * Captures the generic request types and executes
     * the corresponding model through the public Core API.
     */
    private fun <
            I : CalculationInput,
            O : CalculationOutput
            > executeTyped(
        request: PreparedRequest<I, O>
    ): CalculationExecutionResult {

        val binding = request.binding

        val result = core.calculate(
            modelId = binding.descriptor.id,
            input = request.input,
            expectedOutputType = binding.model.outputType
        )

        return when (result) {

            is CalculationResult.Success ->
                CalculationExecutionResult.Success(
                    binding = binding,
                    output = result.value,
                    diagnostics = result.diagnostics
                )

            is CalculationResult.Failure ->
                CalculationExecutionResult.Failure(
                    failure = result
                )
        }
    }

    /**
     * Prevents interrupted operations from starting
     * or returning a completed calculation result.
     *
     * Does not clear the thread interruption flag.
     */
    private fun ensureNotInterrupted() {

        if (Thread.currentThread().isInterrupted) {

            throw InterruptedException(
                "Calculation execution was interrupted"
            )
        }
    }
}
