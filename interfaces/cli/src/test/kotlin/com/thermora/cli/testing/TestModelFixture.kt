package com.thermora.cli.testing

import com.thermora.application.ports.codec.SnapshotCodec
import com.thermora.application.ports.codec.SnapshotCodecResult
import com.thermora.application.ports.snapshot.SnapshotPayload
import com.thermora.application.ports.snapshot.SnapshotSchema
import com.thermora.calculation.api.metadata.CalculationModelDescriptor
import com.thermora.calculation.api.metadata.CalculationModelId
import com.thermora.calculation.api.model.CalculationInput
import com.thermora.calculation.api.model.CalculationModel
import com.thermora.calculation.api.model.CalculationOutput
import com.thermora.calculation.api.validation.ValidationReport
import com.thermora.cli.binding.ModelBinding
import com.thermora.cli.binding.ModelBindingRegistry
import com.thermora.foundation.common.result.CalculationResult
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.reflect.KClass

/**
 * Minimal input used by CLI execution tests.
 */
internal data class TestInput(
    val value: Double = 42.0
) : CalculationInput

/**
 * Minimal output used by CLI execution tests.
 */
internal data class TestOutput(
    val value: Double = 84.0
) : CalculationOutput

/**
 * Records calls to a snapshot codec and delegates
 * their behavior to configurable functions.
 *
 * Call recording supports concurrent invocations.
 * Behavior must be configured before execution.
 */
internal class RecordingSnapshotCodec<T : Any>(
    override val schema: SnapshotSchema,
    override val valueType: KClass<T>,
    private val decodeBehavior:
        (SnapshotPayload) -> SnapshotCodecResult<T>,
    private val encodeBehavior:
        (T) -> SnapshotCodecResult<SnapshotPayload>
) : SnapshotCodec<T> {

    private val decodedPayloads =
        ConcurrentLinkedQueue<SnapshotPayload>()

    private val encodedValues =
        ConcurrentLinkedQueue<T>()

    val decodeCalls: Int
        get() = decodedPayloads.size

    val encodeCalls: Int
        get() = encodedValues.size

    val decodeArguments: List<SnapshotPayload>
        get() = decodedPayloads.toList()

    val encodeArguments: List<T>
        get() = encodedValues.toList()

    override fun decode(
        payload: SnapshotPayload
    ): SnapshotCodecResult<T> {

        decodedPayloads.add(payload)

        return decodeBehavior(payload)
    }

    override fun encode(
        value: T
    ): SnapshotCodecResult<SnapshotPayload> {

        encodedValues.add(value)

        return encodeBehavior(value)
    }
}

/**
 * Records physical validation and calculation calls.
 *
 * Does not perform actual thermal calculations.
 */
internal class RecordingCalculationModel(
    override val descriptor: CalculationModelDescriptor,
    private val validateBehavior:
        (TestInput) -> ValidationReport,
    private val calculateBehavior:
        (TestInput) -> CalculationResult<TestOutput>
) : CalculationModel<TestInput, TestOutput> {

    override val inputType: KClass<TestInput> =
        TestInput::class

    override val outputType: KClass<TestOutput> =
        TestOutput::class

    private val validatedInputs =
        ConcurrentLinkedQueue<TestInput>()

    private val calculatedInputs =
        ConcurrentLinkedQueue<TestInput>()

    val validateCalls: Int
        get() = validatedInputs.size

    val calculateCalls: Int
        get() = calculatedInputs.size

    val validateArguments: List<TestInput>
        get() = validatedInputs.toList()

    val calculateArguments: List<TestInput>
        get() = calculatedInputs.toList()

    override fun validate(
        input: TestInput
    ): ValidationReport {

        validatedInputs.add(input)

        return validateBehavior(input)
    }

    override fun calculate(
        input: TestInput
    ): CalculationResult<TestOutput> {

        calculatedInputs.add(input)

        return calculateBehavior(input)
    }
}

/**
 * Reusable model fixture for CLI execution tests.
 *
 * Each instance owns an independent model, input codec,
 * output codec, binding and binding registry.
 *
 * No production model is executed by this fixture.
 */
internal class TestModelFixture(
    modelId: String = MODEL_ID,
    modelVersion: String = MODEL_VERSION,

    val inputSchema: SnapshotSchema =
        SnapshotSchema(INPUT_SCHEMA_ID, SCHEMA_VERSION),

    val outputSchema: SnapshotSchema =
        SnapshotSchema(OUTPUT_SCHEMA_ID, SCHEMA_VERSION),

    decodeInput:
        (SnapshotPayload) -> SnapshotCodecResult<TestInput> =
        {
            SnapshotCodecResult.Success(TestInput())
        },

    encodeInput:
        (TestInput) -> SnapshotCodecResult<SnapshotPayload> =
        { value ->
            SnapshotCodecResult.Success(
                SnapshotPayload(
                    schema = inputSchema,
                    content = """{"value":${value.value}}"""
                )
            )
        },

    decodeOutput:
        (SnapshotPayload) -> SnapshotCodecResult<TestOutput> =
        {
            SnapshotCodecResult.Success(TestOutput())
        },

    encodeOutput:
        (TestOutput) -> SnapshotCodecResult<SnapshotPayload> =
        { value ->
            SnapshotCodecResult.Success(
                SnapshotPayload(
                    schema = outputSchema,
                    content = """{"value":${value.value}}"""
                )
            )
        },

    validate:
        (TestInput) -> ValidationReport =
        {
            ValidationReport.valid()
        },

    calculate:
        (TestInput) -> CalculationResult<TestOutput> =
        {
            CalculationResult.Success(TestOutput())
        }
) {

    companion object {

        const val MODEL_ID =
            "test-model"

        const val MODEL_VERSION =
            "1.0.0"

        const val INPUT_SCHEMA_ID =
            "thermora.test.input"

        const val OUTPUT_SCHEMA_ID =
            "thermora.test.output"

        const val SCHEMA_VERSION =
            1

        const val REQUEST_ID =
            "test-request-001"
    }

    val descriptor = CalculationModelDescriptor(
        id = CalculationModelId(modelId),
        name = "CLI Test Model",
        version = modelVersion,
        description = "Controlled model for CLI execution tests"
    )

    val model = RecordingCalculationModel(
        descriptor = descriptor,
        validateBehavior = validate,
        calculateBehavior = calculate
    )

    val inputCodec = RecordingSnapshotCodec(
        schema = inputSchema,
        valueType = TestInput::class,
        decodeBehavior = decodeInput,
        encodeBehavior = encodeInput
    )

    val outputCodec = RecordingSnapshotCodec(
        schema = outputSchema,
        valueType = TestOutput::class,
        decodeBehavior = decodeOutput,
        encodeBehavior = encodeOutput
    )

    val binding = ModelBinding(
        model = model,
        inputCodec = inputCodec,
        outputCodec = outputCodec
    )

    val registry = ModelBindingRegistry(
        listOf(binding)
    )
}