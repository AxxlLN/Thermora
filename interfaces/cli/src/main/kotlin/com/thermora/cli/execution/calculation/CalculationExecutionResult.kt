package com.thermora.cli.execution.calculation

import com.thermora.calculation.api.model.CalculationInput
import com.thermora.calculation.api.model.CalculationOutput
import com.thermora.cli.binding.ModelBinding
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.result.CalculationResult
import java.util.Collections

/**
 * Result of executing a prepared calculation request.
 *
 * A successful result preserves the relationship between
 * the calculation model, its output codec and the
 * calculated output value.
 *
 * A failed result preserves the original Core failure
 * for subsequent error classification.
 *
 * Diagnostics are not projected into their public form
 * at this stage.
 *
 * This contract does not perform serialization,
 * error mapping or response delivery.
 */
internal sealed interface CalculationExecutionResult {

    val diagnostics: List<Diagnostic>

    /**
     * Represents a successfully completed calculation.
     *
     * The output value remains associated with its
     * compatible model binding.
     */
    class Success<
            I : CalculationInput,
            O : CalculationOutput
            >(
        val binding: ModelBinding<I, O>,
        val output: O,
        diagnostics: List<Diagnostic> = emptyList()
    ) : CalculationExecutionResult {

        override val diagnostics: List<Diagnostic> =
            Collections.unmodifiableList(
                ArrayList(diagnostics)
            )

        init {
            require(binding.model.outputType.isInstance(output)) {
                "Calculation output type does not match model binding"
            }
        }
    }

    /**
     * Represents a calculation failure reported by Core.
     *
     * Original diagnostics must remain available until
     * the failure has been classified by ErrorMapper.
     */
    class Failure(
        val failure: CalculationResult.Failure
    ) : CalculationExecutionResult {

        override val diagnostics: List<Diagnostic>
            get() = failure.diagnostics
    }
}
