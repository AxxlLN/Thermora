package com.thermora.cli.bootstrap

import com.thermora.application.core.ThermoraCore
import com.thermora.cli.binding.ModelBindingRegistry
import com.thermora.cli.execution.calculation.CalculationExecutor
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertTrue

class CliRuntimeApiSurfaceTest {
    @Test
    fun jvmSurfaceKeepsRuntimeConstructionControlled() {
        val runtime = CliRuntime::class.java
        val core = ThermoraCore::class.java
        val executor = CalculationExecutor::class.java
        val historicalParameters = listOf(core, ModelBindingRegistry::class.java)
        val violations = mutableListOf<String>()

        for (method in runtime.declaredMethods) {
            if (!Modifier.isPrivate(method.modifiers) &&
                (core.isAssignableFrom(method.returnType) || method.name == "getCore" && method.parameterCount == 0)
            ) {
                violations += "Raw Core accessor: ${method.toGenericString()}"
            }
        }

        for (constructor in runtime.declaredConstructors) {
            val parameters = constructor.parameterTypes.toList()
            // The synthetic registry/marker bridge is allowed. Its behavior is checked by the runtime probe.
            if (parameters == historicalParameters ||
                !Modifier.isPrivate(constructor.modifiers) && parameters.any { bypassesRegistration(it, core, executor) }
            ) {
                val kind = if (constructor.isSynthetic) "synthetic" else "ordinary"
                violations += "Uncontrolled $kind constructor: ${constructor.toGenericString()}"
            }
        }

        for (owner in listOf(runtime, CliBootstrap::class.java) + runtime.declaredClasses) {
            for (method in owner.declaredMethods) {
                if (!Modifier.isPrivate(method.modifiers) && method.returnType == runtime &&
                    method.parameterTypes.any { bypassesRegistration(it, core, executor) }
                ) {
                    violations += "Uncontrolled runtime factory: ${method.toGenericString()}"
                }
            }
        }

        assertTrue(violations.isEmpty(), violations.joinToString("\n"))
    }

    private fun bypassesRegistration(type: Class<*>, core: Class<*>, executor: Class<*>): Boolean =
        core.isAssignableFrom(type) || executor.isAssignableFrom(type)
}
