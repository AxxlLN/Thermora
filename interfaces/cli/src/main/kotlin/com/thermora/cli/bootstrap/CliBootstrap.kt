package com.thermora.cli.bootstrap

import com.thermora.application.core.ThermoraCoreFactory
import com.thermora.cli.binding.DefaultModelBindings
import com.thermora.cli.binding.ModelBinding
import com.thermora.cli.binding.ModelBindingRegistry
import com.thermora.cli.execution.calculation.CalculationExecutor
import com.thermora.cli.execution.calculation.InterruptibleCalculationModel

/** Keeps registered model bindings and their interruption-aware calculation entry point together. */
internal class CliRuntime private constructor(
    val bindings: ModelBindingRegistry
) {
    val calculations = CalculationExecutor(
        ThermoraCoreFactory.create(
            bindings.all().map { InterruptibleCalculationModel(it.model) }
        )
    )

    companion object {
        fun create(bindings: Collection<ModelBinding<*, *>>): CliRuntime =
            CliRuntime(ModelBindingRegistry(bindings))
    }
}

/**
 * Composition root for the Thermora CLI.
 *
 * Ensures that the calculation core and the binding registry
 * operate on the same underlying calculation models.
 */
internal object CliBootstrap {

    /**
     * Creates the default CLI runtime configuration.
     */
    fun createDefault(): CliRuntime =
        create(DefaultModelBindings.create())

    /**
     * Creates a CLI runtime using the specified model bindings.
     *
     * Supports custom configurations and isolated testing.
     */
    fun create(bindings: Collection<ModelBinding<*, *>>): CliRuntime =
        CliRuntime.create(bindings)
}
