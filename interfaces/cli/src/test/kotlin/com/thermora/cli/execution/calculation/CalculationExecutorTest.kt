package com.thermora.cli.execution.calculation

import com.thermora.application.core.ThermoraCoreFactory
import com.thermora.application.ports.snapshot.SnapshotSchema
import com.thermora.calculation.api.metadata.CalculationModelDescriptor
import com.thermora.calculation.api.model.CalculationInput
import com.thermora.calculation.api.model.CalculationModel
import com.thermora.calculation.api.model.CalculationOutput
import com.thermora.calculation.api.validation.ValidationReport
import com.thermora.cli.binding.ModelBinding
import com.thermora.cli.execution.request.PreparedRequest
import com.thermora.cli.testing.RecordingSnapshotCodec
import com.thermora.cli.testing.TestInput
import com.thermora.cli.testing.TestModelFixture
import com.thermora.cli.testing.TestOutput
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import com.thermora.foundation.common.result.CalculationResult
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CalculationExecutorTest {

    // ---------------------------------------------------------
    // Basic execution
    // ---------------------------------------------------------

    @Test
    fun `execute should return successful calculation result`() {

        val fixture = TestModelFixture()

        val result = success(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertEquals(TestOutput(), result.output)
        assertTrue(result.diagnostics.isEmpty())
    }

    @Test
    fun `execute should preserve original output instance`() {

        val output = TestOutput(value = 123.45)

        val fixture = TestModelFixture(
            calculate = {
                CalculationResult.Success(output)
            }
        )

        val result = success(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertSame(output, result.output)
    }

    @Test
    fun `execute should preserve original model binding`() {

        val fixture = TestModelFixture()

        val result = success(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertSame(fixture.binding, result.binding)
    }

    @Test
    fun `execute should invoke calculation exactly once`() {

        val fixture = TestModelFixture()

        executor(fixture).execute(
            preparedRequest(fixture)
        )

        assertEquals(1, fixture.model.calculateCalls)
    }

    @Test
    fun `execute should invoke validation exactly once`() {

        val fixture = TestModelFixture()

        executor(fixture).execute(
            preparedRequest(fixture)
        )

        assertEquals(1, fixture.model.validateCalls)
    }

    @Test
    fun `execute should pass original input instance`() {

        val fixture = TestModelFixture()
        val input = TestInput(value = 123.45)

        executor(fixture).execute(
            preparedRequest(fixture, input)
        )

        assertSame(
            input,
            fixture.model.validateArguments.single()
        )

        assertSame(
            input,
            fixture.model.calculateArguments.single()
        )
    }

    @Test
    fun `execute should validate before calculation`() {

        val calls = mutableListOf<String>()

        val fixture = TestModelFixture(
            validate = {
                calls.add("validate")
                ValidationReport.valid()
            },
            calculate = {
                calls.add("calculate")
                CalculationResult.Success(TestOutput())
            }
        )

        executor(fixture).execute(
            preparedRequest(fixture)
        )

        assertEquals(
            listOf("validate", "calculate"),
            calls
        )
    }

    // ---------------------------------------------------------
    // Physical validation
    // ---------------------------------------------------------

    @Test
    fun `execute should not calculate physically invalid input`() {

        val error = diagnostic(
            code = "INVALID_PHYSICAL_INPUT",
            severity = DiagnosticSeverity.ERROR
        )

        val fixture = TestModelFixture(
            validate = {
                ValidationReport.of(error)
            },
            calculate = {
                kotlin.error("Calculation must not be invoked")
            }
        )

        val result = failure(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertSame(error, result.diagnostics.single())

        assertEquals(1, fixture.model.validateCalls)
        assertEquals(0, fixture.model.calculateCalls)

        assertNoCodecCalls(fixture)
    }

    @Test
    fun `execute should calculate input with validation warnings`() {

        val warning = diagnostic("VALIDATION_WARNING")

        val fixture = TestModelFixture(
            validate = {
                ValidationReport.of(warning)
            }
        )

        val result = success(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertSame(warning, result.diagnostics.single())

        assertEquals(1, fixture.model.validateCalls)
        assertEquals(1, fixture.model.calculateCalls)
    }

    // ---------------------------------------------------------
    // Diagnostics
    // ---------------------------------------------------------

    @Test
    fun `execute should preserve calculation diagnostics`() {

        val diagnostic = diagnostic("CALCULATION_WARNING")

        val fixture = TestModelFixture(
            calculate = {
                CalculationResult.Success(
                    TestOutput(),
                    listOf(diagnostic)
                )
            }
        )

        val result = success(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertSame(
            diagnostic,
            result.diagnostics.single()
        )
    }

    @Test
    fun `execute should preserve validation and calculation diagnostic order`() {

        val first = diagnostic("VALIDATION_FIRST")
        val second = diagnostic("VALIDATION_SECOND")
        val third = diagnostic("CALCULATION_FIRST")
        val fourth = diagnostic("CALCULATION_SECOND")

        val fixture = TestModelFixture(
            validate = {
                ValidationReport.of(first, second)
            },
            calculate = {
                CalculationResult.Success(
                    TestOutput(),
                    listOf(third, fourth)
                )
            }
        )

        val result = success(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        val expected = listOf(
            first, second, third, fourth
        )

        assertEquals(expected.size, result.diagnostics.size)

        expected.forEachIndexed { index, diagnostic ->

            assertSame(
                diagnostic,
                result.diagnostics[index]
            )
        }
    }

    @Test
    fun `execute should preserve duplicate diagnostics`() {

        val warning = diagnostic("DUPLICATE_WARNING")

        val fixture = TestModelFixture(
            validate = {
                ValidationReport.of(warning)
            },
            calculate = {
                CalculationResult.Success(
                    TestOutput(),
                    listOf(warning, warning)
                )
            }
        )

        val result = success(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertEquals(3, result.diagnostics.size)

        result.diagnostics.forEach {

            assertSame(warning, it)
        }
    }

    @Test
    fun `execute should not project raw Core diagnostics`() {

        val original = Diagnostic(
            code = "PRIVATE_TEST_DIAGNOSTIC",
            message = "Original internal diagnostic",
            severity = DiagnosticSeverity.WARNING,
            source = "internal.calculation",
            details = mapOf(
                "temperature" to "337.15",
                "unit" to "K"
            )
        )

        val fixture = TestModelFixture(
            calculate = {
                CalculationResult.Success(
                    TestOutput(),
                    listOf(original)
                )
            }
        )

        val result = success(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        val actual = result.diagnostics.single()

        assertSame(original, actual)

        assertEquals(original.code, actual.code)
        assertEquals(original.message, actual.message)
        assertEquals(original.severity, actual.severity)
        assertEquals(original.source, actual.source)
        assertEquals(original.details, actual.details)
    }

    // ---------------------------------------------------------
    // Calculation failures
    // ---------------------------------------------------------

    @Test
    fun `execute should preserve physical calculation failure`() {

        val error = diagnostic(
            code = "PHYSICAL_CALCULATION_FAILED",
            severity = DiagnosticSeverity.ERROR
        )

        val fixture = TestModelFixture(
            calculate = {
                CalculationResult.Failure(
                    listOf(error)
                )
            }
        )

        val result = failure(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertSame(error, result.diagnostics.single())

        assertEquals(1, fixture.model.validateCalls)
        assertEquals(1, fixture.model.calculateCalls)

        assertNoCodecCalls(fixture)
    }

    @Test
    fun `execute should preserve numerical calculation failure`() {

        val error = diagnostic(
            code = "NUMERICAL_NON_CONVERGENCE",
            severity = DiagnosticSeverity.ERROR
        )

        val fixture = TestModelFixture(
            calculate = {
                CalculationResult.Failure(
                    listOf(error)
                )
            }
        )

        val result = failure(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertSame(error, result.diagnostics.single())
    }

    @Test
    fun `execute should preserve validation diagnostics on calculation failure`() {

        val warning = diagnostic("VALIDATION_WARNING")

        val error = diagnostic(
            code = "CALCULATION_FAILURE",
            severity = DiagnosticSeverity.ERROR
        )

        val fixture = TestModelFixture(
            validate = {
                ValidationReport.of(warning)
            },
            calculate = {
                CalculationResult.Failure(
                    listOf(error)
                )
            }
        )

        val result = failure(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertEquals(2, result.diagnostics.size)

        assertSame(warning, result.diagnostics[0])
        assertSame(error, result.diagnostics[1])
    }

    @Test
    fun `execute should preserve failure without diagnostics`() {

        val fixture = TestModelFixture(
            calculate = {
                CalculationResult.Failure(emptyList())
            }
        )

        val result = failure(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertTrue(result.diagnostics.isEmpty())
    }

    // ---------------------------------------------------------
    // Core integration and dispatch
    // ---------------------------------------------------------

    @Test
    fun `execute should return failure when model is absent from Core`() {

        val registered = TestModelFixture(
            modelId = "registered-model"
        )

        val missing = TestModelFixture(
            modelId = "missing-model"
        )

        val result = failure(
            executor(registered).execute(
                preparedRequest(missing)
            )
        )

        assertCoreFailure(
            result,
            "CALCULATION_MODEL_NOT_FOUND"
        )

        assertEquals(0, registered.model.validateCalls)
        assertEquals(0, registered.model.calculateCalls)

        assertEquals(0, missing.model.validateCalls)
        assertEquals(0, missing.model.calculateCalls)
    }

    @Test
    fun `execute should return failure for incompatible Core input type`() {

        val fixture = TestModelFixture()

        val incompatibleModel = AlternativeModel(
            descriptor = fixture.descriptor
        )

        val executor = CalculationExecutor(
            ThermoraCoreFactory.create(
                listOf(incompatibleModel)
            )
        )

        val result = failure(
            executor.execute(
                preparedRequest(fixture)
            )
        )

        assertCoreFailure(
            result,
            "CALCULATION_INPUT_TYPE_MISMATCH"
        )

        assertEquals(0, incompatibleModel.validateCalls)
        assertEquals(0, incompatibleModel.calculateCalls)

        assertEquals(0, fixture.model.validateCalls)
        assertEquals(0, fixture.model.calculateCalls)
    }

    @Test
    fun `execute should return failure for incompatible Core output type`() {

        val fixture = TestModelFixture()

        val incompatibleModel =
            object : CalculationModel<TestInput, AlternativeOutput> {

                override val descriptor =
                    fixture.descriptor

                override val inputType =
                    TestInput::class

                override val outputType =
                    AlternativeOutput::class

                override fun validate(
                    input: TestInput
                ): ValidationReport =
                    error("Validation must not be invoked")

                override fun calculate(
                    input: TestInput
                ): CalculationResult<AlternativeOutput> =
                    error("Calculation must not be invoked")
            }

        val executor = CalculationExecutor(
            ThermoraCoreFactory.create(
                listOf(incompatibleModel)
            )
        )

        val result = failure(
            executor.execute(
                preparedRequest(fixture)
            )
        )

        assertCoreFailure(
            result,
            "CALCULATION_OUTPUT_TYPE_MISMATCH"
        )

        assertEquals(0, fixture.model.validateCalls)
        assertEquals(0, fixture.model.calculateCalls)
    }

    @Test
    fun `execute should route requests to corresponding Core models`() {

        val firstOutput = TestOutput(value = 100.0)
        val secondOutput = TestOutput(value = 200.0)

        val first = TestModelFixture(
            modelId = "first-model",
            calculate = {
                CalculationResult.Success(firstOutput)
            }
        )

        val second = TestModelFixture(
            modelId = "second-model",
            calculate = {
                CalculationResult.Success(secondOutput)
            }
        )

        val executor = executor(first, second)

        val firstResult = success(
            executor.execute(
                preparedRequest(first)
            )
        )

        val secondResult = success(
            executor.execute(
                preparedRequest(second)
            )
        )

        assertSame(first.binding, firstResult.binding)
        assertSame(second.binding, secondResult.binding)

        assertSame(firstOutput, firstResult.output)
        assertSame(secondOutput, secondResult.output)

        assertEquals(1, first.model.validateCalls)
        assertEquals(1, first.model.calculateCalls)

        assertEquals(1, second.model.validateCalls)
        assertEquals(1, second.model.calculateCalls)
    }

    // ---------------------------------------------------------
    // Exception semantics
    // ---------------------------------------------------------

    @Test
    fun `execute should preserve Core failure for calculation exception`() {

        val fixture = TestModelFixture(
            calculate = {
                throw IllegalStateException(
                    "Unexpected calculation failure"
                )
            }
        )

        val result = failure(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertCoreFailure(
            result,
            "CALCULATION_EXECUTION_FAILED"
        )

        assertEquals(1, fixture.model.validateCalls)
        assertEquals(1, fixture.model.calculateCalls)
    }

    @Test
    fun `execute should preserve Core failure for validation exception`() {

        val fixture = TestModelFixture(
            validate = {
                throw IllegalStateException(
                    "Unexpected validation failure"
                )
            }
        )

        val result = failure(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertCoreFailure(
            result,
            "CALCULATION_EXECUTION_FAILED"
        )

        assertEquals(1, fixture.model.validateCalls)
        assertEquals(0, fixture.model.calculateCalls)
    }

    @Test
    fun `execute should preserve validation diagnostics when calculation throws`() {

        val warning = diagnostic("VALIDATION_WARNING")

        val fixture = TestModelFixture(
            validate = {
                ValidationReport.of(warning)
            },
            calculate = {
                throw IllegalStateException(
                    "Unexpected calculation failure"
                )
            }
        )

        val result = failure(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertEquals(2, result.diagnostics.size)

        assertSame(warning, result.diagnostics[0])

        assertEquals(
            "CALCULATION_EXECUTION_FAILED",
            result.diagnostics[1].code
        )

        assertEquals(
            DiagnosticSeverity.ERROR,
            result.diagnostics[1].severity
        )
    }

    @Test
    fun `execute should propagate calculation cancellation unchanged`() {

        val exception = CancellationException(
            "Calculation cancelled"
        )

        val fixture = TestModelFixture(
            calculate = { throw exception }
        )

        val thrown = assertFailsWith<CancellationException> {

            executor(fixture).execute(
                preparedRequest(fixture)
            )
        }

        assertSame(exception, thrown)

        assertEquals(1, fixture.model.validateCalls)
        assertEquals(1, fixture.model.calculateCalls)
    }

    @Test
    fun `execute should propagate validation cancellation unchanged`() {

        val exception = CancellationException(
            "Validation cancelled"
        )

        val fixture = TestModelFixture(
            validate = { throw exception }
        )

        val thrown = assertFailsWith<CancellationException> {

            executor(fixture).execute(
                preparedRequest(fixture)
            )
        }

        assertSame(exception, thrown)

        assertEquals(1, fixture.model.validateCalls)
        assertEquals(0, fixture.model.calculateCalls)
    }

    @Test
    fun `execute should propagate JVM Error unchanged`() {

        val exception = AssertionError(
            "Unexpected JVM error"
        )

        val fixture = TestModelFixture(
            calculate = { throw exception }
        )

        val thrown = assertFailsWith<AssertionError> {

            executor(fixture).execute(
                preparedRequest(fixture)
            )
        }

        assertSame(exception, thrown)
    }

    // ---------------------------------------------------------
    // Interruption semantics
    // ---------------------------------------------------------

    @Test
    fun `execute should reject interrupted thread before execution`() {

        val fixture = TestModelFixture()
        val executor = executor(fixture)

        withPreservedInterruptState {

            Thread.currentThread().interrupt()

            assertFailsWith<InterruptedException> {

                executor.execute(
                    preparedRequest(fixture)
                )
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(0, fixture.model.validateCalls)
            assertEquals(0, fixture.model.calculateCalls)

            assertNoCodecCalls(fixture)
        }
    }

    @Test
    fun `execute should reject successful result when model interrupts thread`() {

        val fixture = TestModelFixture(
            calculate = {

                Thread.currentThread().interrupt()

                CalculationResult.Success(TestOutput())
            }
        )

        val executor = executor(fixture)

        withPreservedInterruptState {

            assertFailsWith<InterruptedException> {

                executor.execute(
                    preparedRequest(fixture)
                )
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, fixture.model.validateCalls)
            assertEquals(1, fixture.model.calculateCalls)
        }
    }

    @Test
    fun `execute should reject failed result when model interrupts thread`() {

        val fixture = TestModelFixture(
            calculate = {

                Thread.currentThread().interrupt()

                CalculationResult.Failure(emptyList())
            }
        )

        val executor = executor(fixture)

        withPreservedInterruptState {

            assertFailsWith<InterruptedException> {

                executor.execute(
                    preparedRequest(fixture)
                )
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, fixture.model.calculateCalls)
        }
    }

    @Test
    fun `execute should restore interrupt flag when calculation throws interrupted exception`() {

        val exception = InterruptedException(
            "Calculation interrupted"
        )

        val fixture = TestModelFixture(
            calculate = { throw exception }
        )

        val executor = executor(fixture)

        withPreservedInterruptState {

            val thrown =
                assertFailsWith<InterruptedException> {

                    executor.execute(
                        preparedRequest(fixture)
                    )
                }

            assertSame(exception, thrown)

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, fixture.model.calculateCalls)
        }
    }

    @Test
    fun `execute should restore interrupt flag when validation throws interrupted exception`() {

        val exception = InterruptedException(
            "Validation interrupted"
        )

        val fixture = TestModelFixture(
            validate = { throw exception }
        )

        val executor = executor(fixture)

        withPreservedInterruptState {

            val thrown =
                assertFailsWith<InterruptedException> {

                    executor.execute(
                        preparedRequest(fixture)
                    )
                }

            assertSame(exception, thrown)

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, fixture.model.validateCalls)
            assertEquals(0, fixture.model.calculateCalls)
        }
    }

    @Test
    fun `execute should remain reusable after interruption is cleared`() {

        val fixture = TestModelFixture()
        val executor = executor(fixture)
        val request = preparedRequest(fixture)

        withPreservedInterruptState {

            Thread.currentThread().interrupt()

            assertFailsWith<InterruptedException> {

                executor.execute(request)
            }

            assertEquals(0, fixture.model.validateCalls)
            assertEquals(0, fixture.model.calculateCalls)

            assertTrue(Thread.interrupted())

            success(executor.execute(request))

            assertEquals(1, fixture.model.validateCalls)
            assertEquals(1, fixture.model.calculateCalls)

            assertFalse(
                Thread.currentThread().isInterrupted
            )
        }
    }

    // ---------------------------------------------------------
    // Codec isolation
    // ---------------------------------------------------------

    @Test
    fun `execute should not invoke input codec`() {

        val fixture = TestModelFixture(
            decodeInput = {
                error("Input decoding must not be invoked")
            },
            encodeInput = {
                error("Input encoding must not be invoked")
            }
        )

        success(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertEquals(0, fixture.inputCodec.decodeCalls)
        assertEquals(0, fixture.inputCodec.encodeCalls)
    }

    @Test
    fun `execute should not invoke output codec`() {

        val fixture = TestModelFixture(
            decodeOutput = {
                error("Output decoding must not be invoked")
            },
            encodeOutput = {
                error("Output encoding must not be invoked")
            }
        )

        success(
            executor(fixture).execute(
                preparedRequest(fixture)
            )
        )

        assertEquals(0, fixture.outputCodec.decodeCalls)
        assertEquals(0, fixture.outputCodec.encodeCalls)
    }

    // ---------------------------------------------------------
    // Reusability
    // ---------------------------------------------------------

    @Test
    fun `execute should support repeated execution of same request`() {

        val fixture = TestModelFixture()
        val executor = executor(fixture)
        val request = preparedRequest(fixture)

        repeat(3) {

            val result = success(
                executor.execute(request)
            )

            assertEquals(TestOutput(), result.output)
        }

        assertEquals(3, fixture.model.validateCalls)
        assertEquals(3, fixture.model.calculateCalls)

        assertNoCodecCalls(fixture)
    }

    @Test
    fun `execute should preserve independent sequential requests`() {

        val fixture = TestModelFixture(
            calculate = { input ->

                CalculationResult.Success(
                    TestOutput(input.value * 2.0)
                )
            }
        )

        val executor = executor(fixture)

        val first = TestInput(value = 10.0)
        val second = TestInput(value = 25.0)

        val firstResult = success(
            executor.execute(
                preparedRequest(
                    fixture,
                    first,
                    "request-1"
                )
            )
        )

        val secondResult = success(
            executor.execute(
                preparedRequest(
                    fixture,
                    second,
                    "request-2"
                )
            )
        )

        assertEquals(TestOutput(20.0), firstResult.output)
        assertEquals(TestOutput(50.0), secondResult.output)

        assertEquals(2, fixture.model.validateCalls)
        assertEquals(2, fixture.model.calculateCalls)

        assertSame(first, fixture.model.calculateArguments[0])
        assertSame(second, fixture.model.calculateArguments[1])
    }

    @Test
    fun `execute should remain reusable after calculation failure`() {

        val fixture = TestModelFixture(
            calculate = { input ->

                if (input.value < 0.0) {

                    CalculationResult.Failure(
                        listOf(
                            diagnostic(
                                "NEGATIVE_INPUT",
                                DiagnosticSeverity.ERROR
                            )
                        )
                    )

                } else {

                    CalculationResult.Success(
                        TestOutput(input.value * 2.0)
                    )
                }
            }
        )

        val executor = executor(fixture)

        failure(
            executor.execute(
                preparedRequest(
                    fixture,
                    TestInput(-1.0)
                )
            )
        )

        val result = success(
            executor.execute(
                preparedRequest(
                    fixture,
                    TestInput(10.0)
                )
            )
        )

        assertEquals(TestOutput(20.0), result.output)
        assertTrue(result.diagnostics.isEmpty())

        assertEquals(2, fixture.model.validateCalls)
        assertEquals(2, fixture.model.calculateCalls)
    }

    // ---------------------------------------------------------
    // Concurrent execution
    // ---------------------------------------------------------

    @Test
    fun `execute should preserve independent concurrent requests`() {

        val requestCount = 8

        val entered = CountDownLatch(requestCount)
        val release = CountDownLatch(1)

        val inputs = List(requestCount) { index ->

            TestInput(index.toDouble())
        }

        val fixture = TestModelFixture(
            calculate = { input ->

                entered.countDown()

                check(
                    release.await(10, TimeUnit.SECONDS)
                ) {
                    "Calculation release timed out"
                }

                CalculationResult.Success(
                    TestOutput(input.value * 2.0)
                )
            }
        )

        val executor = executor(fixture)

        val pool = Executors.newFixedThreadPool(
            requestCount
        )

        try {

            val futures = inputs.mapIndexed { index, input ->

                pool.submit<CalculationExecutionResult> {

                    executor.execute(
                        preparedRequest(
                            fixture = fixture,
                            input = input,
                            requestId = "request-$index"
                        )
                    )
                }
            }

            assertTrue(
                entered.await(10, TimeUnit.SECONDS),
                "Not all requests entered calculation"
            )

            release.countDown()

            futures.forEachIndexed { index, future ->

                val result = success(
                    future.get(
                        10,
                        TimeUnit.SECONDS
                    )
                )

                assertEquals(
                    TestOutput(inputs[index].value * 2.0),
                    result.output
                )

                assertSame(
                    fixture.binding,
                    result.binding
                )

                assertTrue(result.diagnostics.isEmpty())
            }

            assertEquals(
                requestCount,
                fixture.model.validateCalls
            )

            assertEquals(
                requestCount,
                fixture.model.calculateCalls
            )

            inputs.forEach { expected ->

                assertEquals(
                    1,
                    fixture.model.validateArguments.count {
                        it === expected
                    }
                )

                assertEquals(
                    1,
                    fixture.model.calculateArguments.count {
                        it === expected
                    }
                )
            }

            assertNoCodecCalls(fixture)

        } finally {

            release.countDown()

            pool.shutdownNow()

            assertTrue(
                pool.awaitTermination(
                    10,
                    TimeUnit.SECONDS
                ),
                "Calculation worker pool did not terminate"
            )
        }
    }

    // ---------------------------------------------------------
    // Generic type safety
    // ---------------------------------------------------------

    @Test
    fun `execute should support different model input and output types`() {

        val fixture = TestModelFixture()

        val alternativeDescriptor =
            CalculationModelDescriptor(
                id = com.thermora.calculation.api.metadata
                    .CalculationModelId("alternative-model"),
                name = "Alternative Test Model",
                version = "1.0.0",
                description = "Generic execution test model"
            )

        val alternativeModel = AlternativeModel(
            descriptor = alternativeDescriptor
        )

        val inputCodec = RecordingSnapshotCodec(
            schema = SnapshotSchema(
                "thermora.alternative.input",
                1
            ),
            valueType = AlternativeInput::class,
            decodeBehavior = {
                error("Input decoding must not be invoked")
            },
            encodeBehavior = {
                error("Input encoding must not be invoked")
            }
        )

        val outputCodec = RecordingSnapshotCodec(
            schema = SnapshotSchema(
                "thermora.alternative.output",
                1
            ),
            valueType = AlternativeOutput::class,
            decodeBehavior = {
                error("Output decoding must not be invoked")
            },
            encodeBehavior = {
                error("Output encoding must not be invoked")
            }
        )

        val alternativeBinding = ModelBinding(
            model = alternativeModel,
            inputCodec = inputCodec,
            outputCodec = outputCodec
        )

        val executor = CalculationExecutor(
            ThermoraCoreFactory.create(
                listOf(
                    fixture.model,
                    alternativeModel
                )
            )
        )

        val firstRequest = preparedRequest(fixture)

        val secondRequest = PreparedRequest(
            requestId = "alternative-request",
            binding = alternativeBinding,
            input = AlternativeInput("example")
        )

        val requests: List<PreparedRequest<*, *>> =
            listOf(
                firstRequest,
                secondRequest,
                firstRequest,
                secondRequest
            )

        val results = requests.map {

            success(executor.execute(it))
        }

        assertEquals(TestOutput(), results[0].output)

        assertEquals(
            AlternativeOutput("result:example"),
            results[1].output
        )

        assertEquals(TestOutput(), results[2].output)

        assertEquals(
            AlternativeOutput("result:example"),
            results[3].output
        )

        assertSame(fixture.binding, results[0].binding)
        assertSame(alternativeBinding, results[1].binding)
        assertSame(fixture.binding, results[2].binding)
        assertSame(alternativeBinding, results[3].binding)

        assertEquals(2, fixture.model.validateCalls)
        assertEquals(2, fixture.model.calculateCalls)

        assertEquals(2, alternativeModel.validateCalls)
        assertEquals(2, alternativeModel.calculateCalls)

        assertNoCodecCalls(fixture)

        assertEquals(0, inputCodec.decodeCalls)
        assertEquals(0, inputCodec.encodeCalls)

        assertEquals(0, outputCodec.decodeCalls)
        assertEquals(0, outputCodec.encodeCalls)
    }

    // ---------------------------------------------------------
    // Test helpers
    // ---------------------------------------------------------

    private fun executor(
        vararg fixtures: TestModelFixture
    ): CalculationExecutor =
        CalculationExecutor(
            ThermoraCoreFactory.create(
                fixtures.map { it.model }
            )
        )

    private fun preparedRequest(
        fixture: TestModelFixture,
        input: TestInput = TestInput(),
        requestId: String = TestModelFixture.REQUEST_ID
    ): PreparedRequest<TestInput, TestOutput> =
        PreparedRequest(
            requestId = requestId,
            binding = fixture.binding,
            input = input
        )

    private fun success(
        result: CalculationExecutionResult
    ): CalculationExecutionResult.Success<*, *> =
        assertIs<CalculationExecutionResult.Success<*, *>>(
            result
        )

    private fun failure(
        result: CalculationExecutionResult
    ): CalculationExecutionResult.Failure =
        assertIs<CalculationExecutionResult.Failure>(
            result
        )

    private fun assertCoreFailure(
        result: CalculationExecutionResult.Failure,
        code: String
    ) {

        val diagnostic = result.diagnostics.single()

        assertEquals(code, diagnostic.code)

        assertEquals(
            DiagnosticSeverity.ERROR,
            diagnostic.severity
        )
    }

    private fun assertNoCodecCalls(
        fixture: TestModelFixture
    ) {

        assertEquals(0, fixture.inputCodec.decodeCalls)
        assertEquals(0, fixture.inputCodec.encodeCalls)

        assertEquals(0, fixture.outputCodec.decodeCalls)
        assertEquals(0, fixture.outputCodec.encodeCalls)
    }

    private fun diagnostic(
        code: String,
        severity: DiagnosticSeverity =
            DiagnosticSeverity.WARNING
    ): Diagnostic =
        Diagnostic(
            code = code,
            message = "Test diagnostic: $code",
            severity = severity,
            source = "calculation-executor-test"
        )

    private inline fun withPreservedInterruptState(
        block: () -> Unit
    ) {

        val initiallyInterrupted = Thread.interrupted()

        try {

            block()

        } finally {

            Thread.interrupted()

            if (initiallyInterrupted) {

                Thread.currentThread().interrupt()
            }
        }
    }

    // ---------------------------------------------------------
    // Alternative generic model
    // ---------------------------------------------------------

    private data class AlternativeInput(
        val name: String
    ) : CalculationInput

    private data class AlternativeOutput(
        val result: String
    ) : CalculationOutput

    private class AlternativeModel(
        override val descriptor: CalculationModelDescriptor
    ) : CalculationModel<AlternativeInput, AlternativeOutput> {

        override val inputType =
            AlternativeInput::class

        override val outputType =
            AlternativeOutput::class

        var validateCalls: Int = 0
            private set

        var calculateCalls: Int = 0
            private set

        override fun validate(
            input: AlternativeInput
        ): ValidationReport {

            validateCalls++

            return ValidationReport.valid()
        }

        override fun calculate(
            input: AlternativeInput
        ): CalculationResult<AlternativeOutput> {

            calculateCalls++

            return CalculationResult.Success(
                AlternativeOutput(
                    "result:${input.name}"
                )
            )
        }
    }
}
