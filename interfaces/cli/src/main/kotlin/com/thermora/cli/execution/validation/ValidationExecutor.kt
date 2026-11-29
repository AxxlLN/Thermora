package com.thermora.cli.execution.validation

import com.thermora.calculation.api.model.CalculationInput
import com.thermora.calculation.api.model.CalculationOutput
import com.thermora.calculation.api.validation.ValidationReport
import com.thermora.cli.execution.request.PreparedRequest

/**
 * Executes physical validation of a prepared calculation request.
 *
 * Preserves the relationship between the calculation model
 * and its decoded input without unchecked casts.
 *
 * A completed validation report is a successful execution,
 * regardless of whether the input is physically valid.
 *
 * Does not perform calculations, serialization, diagnostic
 * projection, protocol error mapping or transport I/O.
 *
 * Unexpected exceptions are propagated to the operation owner.
 */
internal class ValidationExecutor {

    /**
     * Validates the prepared input using its associated model.
     *
     * Returns the original validation report without modification.
     *
     * Interruption is checked before and after model execution.
     */
    fun execute(
        request: PreparedRequest<*, *>
    ): ValidationReport = try {

        ensureNotInterrupted()

        val report = validate(request)

        ensureNotInterrupted()

        report

    } catch (exception: InterruptedException) {

        Thread.currentThread().interrupt()

        throw exception
    }

    /**
     * Captures the generic relationship between the model
     * and the prepared input.
     */
    private fun <
            I : CalculationInput,
            O : CalculationOutput
            > validate(
        request: PreparedRequest<I, O>
    ): ValidationReport =
        request.binding.model.validate(request.input)

    /**
     * Prevents interrupted operations from producing
     * successful validation results.
     */
    private fun ensureNotInterrupted() {

        if (Thread.currentThread().isInterrupted) {

            throw InterruptedException(
                "Validation execution interrupted"
            )
        }
    }
}