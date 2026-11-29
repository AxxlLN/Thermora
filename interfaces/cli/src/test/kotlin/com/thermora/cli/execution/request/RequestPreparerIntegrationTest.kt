package com.thermora.cli.execution.request

import com.thermora.application.ports.codec.SnapshotCodecResult
import com.thermora.application.ports.snapshot.SnapshotPayload
import com.thermora.calculation.api.metadata.CalculationModelId
import com.thermora.calculation.api.model.CalculationInput
import com.thermora.calculation.api.model.CalculationOutput
import com.thermora.cli.binding.DefaultModelBindings
import com.thermora.cli.binding.ModelBinding
import com.thermora.cli.binding.ModelBindingRegistry
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.protocol.error.ProtocolErrorCode
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RequestPreparerIntegrationTest {

    private val registry = ModelBindingRegistry(
        DefaultModelBindings.create()
    )

    private val preparer = RequestPreparer(
        bindings = registry
    )

    // ---------------------------------------------------------
    // External cooling
    // ---------------------------------------------------------

    @Test
    fun `prepare should decode external cooling full input`() {
        verifyFixture(EXTERNAL_COOLING, "Full")
    }

    @Test
    fun `prepare should decode external cooling minimal input`() {
        verifyFixture(EXTERNAL_COOLING, "Minimal")
    }

    @Test
    fun `prepare should decode external cooling reversed input`() {
        verifyFixture(EXTERNAL_COOLING, "Reversed")
    }

    // ---------------------------------------------------------
    // Finned housing
    // ---------------------------------------------------------

    @Test
    fun `prepare should decode finned housing full input`() {
        verifyFixture(FINNED_HOUSING, "Full")
    }

    @Test
    fun `prepare should decode finned housing minimal input`() {
        verifyFixture(FINNED_HOUSING, "Minimal")
    }

    @Test
    fun `prepare should decode finned housing reversed input`() {
        verifyFixture(FINNED_HOUSING, "Reversed")
    }

    // ---------------------------------------------------------
    // Forced cooling
    // ---------------------------------------------------------

    @Test
    fun `prepare should decode forced cooling full input`() {
        verifyFixture(FORCED_COOLING, "Full")
    }

    @Test
    fun `prepare should decode forced cooling minimal input`() {
        verifyFixture(FORCED_COOLING, "Minimal")
    }

    @Test
    fun `prepare should decode forced cooling reversed input`() {
        verifyFixture(FORCED_COOLING, "Reversed")
    }

    // ---------------------------------------------------------
    // Internal mixing
    // ---------------------------------------------------------

    @Test
    fun `prepare should decode internal mixing full input`() {
        verifyFixture(INTERNAL_MIXING, "Full")
    }

    @Test
    fun `prepare should decode internal mixing minimal input`() {
        verifyFixture(INTERNAL_MIXING, "Minimal")
    }

    @Test
    fun `prepare should decode internal mixing reversed input`() {
        verifyFixture(INTERNAL_MIXING, "Reversed")
    }

    // ---------------------------------------------------------
    // Perforated housing
    // ---------------------------------------------------------

    @Test
    fun `prepare should decode perforated housing full input`() {
        verifyFixture(PERFORATED_HOUSING, "Full")
    }

    @Test
    fun `prepare should decode perforated housing minimal input`() {
        verifyFixture(PERFORATED_HOUSING, "Minimal")
    }

    @Test
    fun `prepare should decode perforated housing reversed input`() {
        verifyFixture(PERFORATED_HOUSING, "Reversed")
    }

    // ---------------------------------------------------------
    // Sealed housing
    // ---------------------------------------------------------

    @Test
    fun `prepare should decode sealed housing full input`() {
        verifyFixture(SEALED_HOUSING, "Full")
    }

    @Test
    fun `prepare should decode sealed housing minimal input`() {
        verifyFixture(SEALED_HOUSING, "Minimal")
    }

    @Test
    fun `prepare should decode sealed housing reversed input`() {
        verifyFixture(SEALED_HOUSING, "Reversed")
    }

    // ---------------------------------------------------------
    // Registry completeness
    // ---------------------------------------------------------

    @Test
    fun `registry should contain all expected legacy models`() {

        assertEquals(
            6,
            registry.size
        )

        assertEquals(
            MODELS.map { it.modelId }.toSet(),
            registry.all()
                .map { it.descriptor.id.value }
                .toSet()
        )

        for (model in MODELS) {

            val binding = bindingFor(model)

            assertEquals(
                "1.0.0",
                binding.descriptor.version
            )

            assertEquals(
                1,
                binding.inputSchema.version
            )

            assertEquals(
                1,
                binding.outputSchema.version
            )

            assertEquals(
                model.resourcePrefix + "Input",
                binding.model.inputType.simpleName
            )

            assertEquals(
                model.resourcePrefix + "Output",
                binding.model.outputType.simpleName
            )
        }
    }

    // ---------------------------------------------------------
    // Model-specific decoding
    // ---------------------------------------------------------

    @Test
    fun `prepare should reject empty payload for every model`() {

        for (model in MODELS) {

            val binding = bindingFor(model)

            val requestId = "${model.modelId}-empty"

            val result = prepare(
                binding = binding,
                requestId = requestId,
                payload = "{}"
            )

            assertFailure(
                result = result,
                requestId = requestId,
                code = ProtocolErrorCode.INVALID_INPUT_PAYLOAD
            )
        }
    }

    @Test
    fun `prepare should reject unknown payload field for every model`() {

        for (model in MODELS) {

            val binding = bindingFor(model)

            val original = loadFixture(
                model = model,
                variant = "Full"
            ).trim()

            assertTrue(original.startsWith("{"))

            val payload =
                """{"__unexpected_cli_test_field__":true,""" +
                        original.substring(1)

            val requestId = "${model.modelId}-unknown-field"

            val result = prepare(
                binding = binding,
                requestId = requestId,
                payload = payload
            )

            assertFailure(
                result = result,
                requestId = requestId,
                code = ProtocolErrorCode.INVALID_INPUT_PAYLOAD
            )
        }
    }

    // ---------------------------------------------------------
    // Schema compatibility
    // ---------------------------------------------------------

    @Test
    fun `prepare should reject foreign input schemas`() {

        for (model in MODELS) {

            val binding = bindingFor(model)

            val payload = loadFixture(
                model = model,
                variant = "Full"
            )

            for (foreignModel in MODELS) {

                if (foreignModel == model) {
                    continue
                }

                val foreignBinding =
                    bindingFor(foreignModel)

                val requestId =
                    "${model.modelId}-foreign-schema"

                val result = prepare(
                    binding = binding,
                    requestId = requestId,
                    payload = payload,
                    schemaId = foreignBinding.inputSchema.id
                )

                assertFailure(
                    result = result,
                    requestId = requestId,
                    code = ProtocolErrorCode.INPUT_SCHEMA_MISMATCH
                )
            }
        }
    }

    @Test
    fun `prepare should reject output schema used as input`() {

        for (model in MODELS) {

            val binding = bindingFor(model)

            val requestId =
                "${model.modelId}-output-schema"

            val result = prepare(
                binding = binding,
                requestId = requestId,
                payload = loadFixture(model, "Full"),
                schemaId = binding.outputSchema.id,
                schemaVersion = binding.outputSchema.version
            )

            assertFailure(
                result = result,
                requestId = requestId,
                code = ProtocolErrorCode.INPUT_SCHEMA_MISMATCH
            )
        }
    }

    @Test
    fun `prepare should reject unsupported schema versions`() {

        for (model in MODELS) {

            val binding = bindingFor(model)

            val requestId =
                "${model.modelId}-unsupported-schema"

            val result = prepare(
                binding = binding,
                requestId = requestId,
                payload = loadFixture(model, "Full"),
                schemaVersion = binding.inputSchema.version + 1
            )

            assertFailure(
                result = result,
                requestId = requestId,
                code = ProtocolErrorCode.UNSUPPORTED_INPUT_SCHEMA
            )
        }
    }

    @Test
    fun `prepare should reject incompatible model versions`() {

        for (model in MODELS) {

            val binding = bindingFor(model)

            val requestId =
                "${model.modelId}-unsupported-version"

            val result = prepare(
                binding = binding,
                requestId = requestId,
                payload = loadFixture(model, "Full"),
                modelVersion = "999.0.0"
            )

            assertFailure(
                result = result,
                requestId = requestId,
                code = ProtocolErrorCode.MODEL_VERSION_MISMATCH
            )
        }
    }

    // ---------------------------------------------------------
    // Sequential isolation
    // ---------------------------------------------------------

    @Test
    fun `prepare should remain reusable across all real models`() {

        repeat(3) { iteration ->

            for (model in MODELS) {

                val binding = bindingFor(model)

                val requestId =
                    "${model.modelId}-invalid-$iteration"

                val result = prepare(
                    binding = binding,
                    requestId = requestId,
                    payload = "{}"
                )

                assertFailure(
                    result = result,
                    requestId = requestId,
                    code = ProtocolErrorCode.INVALID_INPUT_PAYLOAD
                )

                for (variant in VARIANTS) {

                    verifyFixture(
                        model = model,
                        variant = variant,
                        requestId =
                            "${model.modelId}-$variant-$iteration"
                    )
                }
            }
        }
    }

    // ---------------------------------------------------------
    // Concurrent preparation
    // ---------------------------------------------------------

    @Test
    fun `prepare should decode real model fixtures concurrently`() {

        val cases = MODELS.flatMap { model ->

            VARIANTS.map { variant ->

                val binding = bindingFor(model)

                val payload = loadFixture(
                    model,
                    variant
                )

                ConcurrentCase(
                    binding = binding,
                    payload = payload,
                    expectedInput = decodeDirectly(
                        binding,
                        payload
                    )
                )
            }
        }

        val executor =
            Executors.newFixedThreadPool(8)

        val start = CountDownLatch(1)

        try {

            val futures = (0 until 108).map { index ->

                val case = cases[index % cases.size]

                executor.submit(
                    Callable {

                        check(
                            start.await(
                                10,
                                TimeUnit.SECONDS
                            )
                        )

                        prepare(
                            binding = case.binding,
                            requestId = "concurrent-$index",
                            payload = case.payload
                        )
                    }
                )
            }

            start.countDown()

            futures.forEachIndexed { index, future ->

                val case = cases[index % cases.size]

                val result = future.get(
                    10,
                    TimeUnit.SECONDS
                )

                val success =
                    assertIs<RequestPreparationResult.Success>(
                        result
                    )

                assertEquals(
                    "concurrent-$index",
                    success.request.requestId
                )

                assertSame<Any>(
                    case.binding,
                    success.request.binding
                )

                assertTrue(
                    case.binding.model.inputType.isInstance(
                        success.request.input
                    )
                )

                assertEquals<CalculationInput>(
                    case.expectedInput,
                    success.request.input
                )
            }

        } finally {

            start.countDown()

            executor.shutdownNow()

            assertTrue(
                executor.awaitTermination(
                    10,
                    TimeUnit.SECONDS
                )
            )
        }
    }

    // ---------------------------------------------------------
    // Test helpers
    // ---------------------------------------------------------

    private fun verifyFixture(
        model: ModelFixture,
        variant: String,
        requestId: String =
            "${model.modelId}-$variant"
    ) {

        val binding = bindingFor(model)

        val payload = loadFixture(
            model = model,
            variant = variant
        )

        val expectedInput = decodeDirectly(
            binding = binding,
            payload = payload
        )

        val result = prepare(
            binding = binding,
            requestId = requestId,
            payload = payload
        )

        val success =
            assertIs<RequestPreparationResult.Success>(
                result,
                "${model.modelId}: $variant"
            )

        val prepared = success.request

        assertEquals(
            requestId,
            prepared.requestId
        )

        assertSame<Any>(
            binding,
            prepared.binding
        )

        assertTrue(
            binding.model.inputType.isInstance(
                prepared.input
            )
        )

        assertEquals(
            model.resourcePrefix + "Input",
            prepared.input::class.simpleName
        )

        assertEquals<CalculationInput>(
            expectedInput,
            prepared.input
        )
    }

    private fun bindingFor(
        model: ModelFixture
    ): ModelBinding<*, *> =
        assertNotNull(
            registry.find(
                CalculationModelId(model.modelId)
            ),
            "Missing binding for ${model.modelId}"
        )

    private fun loadFixture(
        model: ModelFixture,
        variant: String
    ): String {

        val path =
            "/model-v1/${model.resourcePrefix}Input$variant.json"

        val resource = assertNotNull(
            javaClass.getResource(path),
            "Missing test fixture: $path"
        )

        return resource.readText(Charsets.UTF_8)
    }

    private fun <
            I : CalculationInput,
            O : CalculationOutput
            > decodeDirectly(
        binding: ModelBinding<I, O>,
        payload: String
    ): CalculationInput {

        val result = binding.inputCodec.decode(
            SnapshotPayload(
                schema = binding.inputSchema,
                content = payload
            )
        )

        val success =
            assertIs<SnapshotCodecResult.Success<I>>(
                result,
                "Direct codec failed for " +
                        binding.descriptor.id.value
            )

        return success.value
    }

    private fun prepare(
        binding: ModelBinding<*, *>,
        requestId: String,
        payload: String,
        modelVersion: String =
            binding.descriptor.version,
        schemaId: String =
            binding.inputSchema.id,
        schemaVersion: Int =
            binding.inputSchema.version
    ): RequestPreparationResult {

        val request =
            """
            {
                "protocolVersion":1,
                "requestId":"$requestId",
                "modelId":"${binding.descriptor.id.value}",
                "modelVersion":"$modelVersion",
                "input":{
                    "schemaId":"$schemaId",
                    "schemaVersion":$schemaVersion,
                    "payload":$payload
                }
            }
            """.trimIndent()

        return preparer.prepare(
            request.byteInputStream(Charsets.UTF_8)
        )
    }

    private fun assertFailure(
        result: RequestPreparationResult,
        requestId: String,
        code: ProtocolErrorCode
    ) {

        val failure =
            assertIs<RequestPreparationResult.Failure>(
                result
            )

        assertEquals(
            requestId,
            failure.requestId
        )

        assertEquals(
            code,
            failure.error.error.code
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            failure.error.exitCode
        )
    }

    private data class ModelFixture(
        val modelId: String,
        val resourcePrefix: String
    )

    private data class ConcurrentCase(
        val binding: ModelBinding<*, *>,
        val payload: String,
        val expectedInput: CalculationInput
    )

    private companion object {

        val EXTERNAL_COOLING = ModelFixture(
            modelId = "external-cooling-legacy",
            resourcePrefix = "ExternalCoolingLegacy"
        )

        val FINNED_HOUSING = ModelFixture(
            modelId = "finned-housing-legacy",
            resourcePrefix = "FinnedHousingLegacy"
        )

        val FORCED_COOLING = ModelFixture(
            modelId = "forced-cooling-legacy",
            resourcePrefix = "ForcedCoolingLegacy"
        )

        val INTERNAL_MIXING = ModelFixture(
            modelId = "internal-mixing-legacy",
            resourcePrefix = "InternalMixingLegacy"
        )

        val PERFORATED_HOUSING = ModelFixture(
            modelId = "perforated-housing-legacy",
            resourcePrefix = "PerforatedHousingLegacy"
        )

        val SEALED_HOUSING = ModelFixture(
            modelId = "sealed-housing-legacy",
            resourcePrefix = "SealedHousingLegacy"
        )

        val MODELS = listOf(
            EXTERNAL_COOLING,
            FINNED_HOUSING,
            FORCED_COOLING,
            INTERNAL_MIXING,
            PERFORATED_HOUSING,
            SEALED_HOUSING
        )

        val VARIANTS = listOf(
            "Full",
            "Minimal",
            "Reversed"
        )
    }
}