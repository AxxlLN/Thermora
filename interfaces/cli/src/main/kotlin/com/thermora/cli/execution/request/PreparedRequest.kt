package com.thermora.cli.execution.request

import com.thermora.calculation.api.model.CalculationInput
import com.thermora.calculation.api.model.CalculationOutput
import com.thermora.cli.binding.ModelBinding

/**
 * A decoded request associated with its compatible
 * calculation model and snapshot codecs.
 *
 * Preserves the relationship between the model,
 * input value and output type.
 *
 * Preparation does not imply successful physical validation.
 */
internal class PreparedRequest<
        I : CalculationInput,
        O : CalculationOutput
        >(
    val requestId: String,
    val binding: ModelBinding<I, O>,
    val input: I
)