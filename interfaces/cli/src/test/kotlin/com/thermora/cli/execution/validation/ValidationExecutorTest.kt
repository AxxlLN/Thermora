package com.thermora.cli.execution.validation

import com.thermora.calculation.api.validation.ValidationReport
import com.thermora.cli.execution.request.PreparedRequest
import com.thermora.cli.testing.TestInput
import com.thermora.cli.testing.TestModelFixture
import com.thermora.cli.testing.TestOutput
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import com.thermora.application.ports.snapshot.SnapshotSchema
import com.thermora.calculation.api.metadata.CalculationModelDescriptor
import com.thermora.calculation.api.model.CalculationInput
import com.thermora.calculation.api.model.CalculationModel
import com.thermora.calculation.api.model.CalculationOutput
import com.thermora.cli.binding.ModelBinding
import com.thermora.cli.testing.RecordingSnapshotCodec
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import com.thermora.foundation.common.result.CalculationResult

class ValidationExecutorTest {

    private val executor = ValidationExecutor()

    // ---------------------------------------------------------
    // Basic execution
    // ---------------------------------------------------------

    @Test
    fun `execute should return original validation report`() {

        val report = ValidationReport.valid()

        val fixture = TestModelFixture(
            validate = { report }
        )

        val result = executor.execute(
            preparedRequest(fixture)
        )

        assertSame(report, result)
        assertTrue(result.isValid)
        assertFalse(result.hasWarnings)
        assertTrue(result.diagnostics.isEmpty())
    }

    @Test
    fun `execute should invoke model validation exactly once`() {

        val fixture = TestModelFixture()

        executor.execute(
            preparedRequest(fixture)
        )

        assertEquals(1, fixture.model.validateCalls)
    }

    @Test
    fun `execute should pass original input instance to model`() {

        val input = TestInput(value = 123.45)

        val fixture = TestModelFixture()

        executor.execute(
            preparedRequest(fixture, input)
        )

        assertEquals(1, fixture.model.validateCalls)

        assertSame(
            input,
            fixture.model.validateArguments.single()
        )
    }

    // ---------------------------------------------------------
    // Execution isolation
    // ---------------------------------------------------------

    @Test
    fun `execute should not invoke model calculation`() {

        val fixture = TestModelFixture(
            calculate = {
                error("Calculation must not be invoked")
            }
        )

        executor.execute(
            preparedRequest(fixture)
        )

        assertEquals(1, fixture.model.validateCalls)
        assertEquals(0, fixture.model.calculateCalls)
    }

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

        executor.execute(
            preparedRequest(fixture)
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

        executor.execute(
            preparedRequest(fixture)
        )

        assertEquals(0, fixture.outputCodec.decodeCalls)
        assertEquals(0, fixture.outputCodec.encodeCalls)
    }

    // ---------------------------------------------------------
    // Reusability
    // ---------------------------------------------------------

    @Test
    fun `execute should support repeated validation of same request`() {

        val report = ValidationReport.valid()

        val fixture = TestModelFixture(
            validate = { report }
        )

        val request = preparedRequest(fixture)

        repeat(3) {
            assertSame(
                report,
                executor.execute(request)
            )
        }

        assertEquals(3, fixture.model.validateCalls)

        fixture.model.validateArguments.forEach { input ->
            assertSame(request.input, input)
        }

        assertNoCalculationOrCodecCalls(fixture)
    }

    @Test
    fun `execute should preserve independent inputs across requests`() {

        val fixture = TestModelFixture()

        val firstInput = TestInput(value = 10.0)
        val secondInput = TestInput(value = 20.0)

        executor.execute(
            preparedRequest(
                fixture = fixture,
                input = firstInput,
                requestId = "request-1"
            )
        )

        executor.execute(
            preparedRequest(
                fixture = fixture,
                input = secondInput,
                requestId = "request-2"
            )
        )

        assertEquals(2, fixture.model.validateCalls)

        val arguments = fixture.model.validateArguments

        assertSame(firstInput, arguments[0])
        assertSame(secondInput, arguments[1])

        assertNoCalculationOrCodecCalls(fixture)
    }

    @Test
    fun `execute should preserve model association across requests`() {

        val firstReport = ValidationReport.valid()
        val secondReport = ValidationReport.valid()

        val firstFixture = TestModelFixture(
            modelId = "first-model",
            validate = { firstReport }
        )

        val secondFixture = TestModelFixture(
            modelId = "second-model",
            validate = { secondReport }
        )

        val firstInput = TestInput(value = 11.0)
        val secondInput = TestInput(value = 22.0)

        val firstResult = executor.execute(
            preparedRequest(firstFixture, firstInput)
        )

        val secondResult = executor.execute(
            preparedRequest(secondFixture, secondInput)
        )

        assertSame(firstReport, firstResult)
        assertSame(secondReport, secondResult)

        assertEquals(1, firstFixture.model.validateCalls)
        assertEquals(1, secondFixture.model.validateCalls)

        assertSame(
            firstInput,
            firstFixture.model.validateArguments.single()
        )

        assertSame(
            secondInput,
            secondFixture.model.validateArguments.single()
        )

        assertNoCalculationOrCodecCalls(firstFixture)
        assertNoCalculationOrCodecCalls(secondFixture)
    }

    // ---------------------------------------------------------
    // Exception propagation
    // ---------------------------------------------------------

    @Test
    fun `execute should propagate cancellation exception unchanged`() {

        val exception = CancellationException(
            "Validation cancelled"
        )

        val fixture = TestModelFixture(
            validate = { throw exception }
        )

        val thrown = assertFailsWith<CancellationException> {
            executor.execute(
                preparedRequest(fixture)
            )
        }

        assertSame(exception, thrown)
        assertEquals(1, fixture.model.validateCalls)

        assertNoCalculationOrCodecCalls(fixture)
    }

    @Test
    fun `execute should propagate illegal state exception unchanged`() {

        val exception = IllegalStateException(
            "Unexpected model state"
        )

        val fixture = TestModelFixture(
            validate = { throw exception }
        )

        val thrown = assertFailsWith<IllegalStateException> {
            executor.execute(
                preparedRequest(fixture)
            )
        }

        assertSame(exception, thrown)
        assertEquals(1, fixture.model.validateCalls)

        assertNoCalculationOrCodecCalls(fixture)
    }

    @Test
    fun `execute should propagate illegal argument exception unchanged`() {

        val exception = IllegalArgumentException(
            "Unexpected model argument"
        )

        val fixture = TestModelFixture(
            validate = { throw exception }
        )

        val thrown = assertFailsWith<IllegalArgumentException> {
            executor.execute(
                preparedRequest(fixture)
            )
        }

        assertSame(exception, thrown)
        assertEquals(1, fixture.model.validateCalls)

        assertNoCalculationOrCodecCalls(fixture)
    }

    @Test
    fun `execute should propagate unexpected runtime exception unchanged`() {

        val exception = RuntimeException(
            "Unexpected validation failure"
        )

        val fixture = TestModelFixture(
            validate = { throw exception }
        )

        val thrown = assertFailsWith<RuntimeException> {
            executor.execute(
                preparedRequest(fixture)
            )
        }

        assertSame(exception, thrown)
        assertEquals(1, fixture.model.validateCalls)

        assertNoCalculationOrCodecCalls(fixture)
    }

    @Test
    fun `execute should propagate JVM error unchanged`() {

        val exception = AssertionError(
            "Unexpected JVM error"
        )

        val fixture = TestModelFixture(
            validate = { throw exception }
        )

        val thrown = assertFailsWith<AssertionError> {
            executor.execute(
                preparedRequest(fixture)
            )
        }

        assertSame(exception, thrown)
        assertEquals(1, fixture.model.validateCalls)

        assertNoCalculationOrCodecCalls(fixture)
    }

    @Test
    fun `execute should remain reusable after model exception`() {

        val exception = IllegalStateException(
            "Validation failure"
        )

        val failingFixture = TestModelFixture(
            validate = { throw exception }
        )

        val report = ValidationReport.valid()

        val successfulFixture = TestModelFixture(
            validate = { report }
        )

        val thrown = assertFailsWith<IllegalStateException> {
            executor.execute(
                preparedRequest(failingFixture)
            )
        }

        assertSame(exception, thrown)

        val result = executor.execute(
            preparedRequest(successfulFixture)
        )

        assertSame(report, result)

        assertEquals(1, failingFixture.model.validateCalls)
        assertEquals(1, successfulFixture.model.validateCalls)

        assertNoCalculationOrCodecCalls(failingFixture)
        assertNoCalculationOrCodecCalls(successfulFixture)
    }

    // ---------------------------------------------------------
    // Interruption semantics
    // ---------------------------------------------------------

    @Test
    fun `execute should reject interrupted thread before validation`() {

        val fixture = TestModelFixture(
            validate = {
                error("Interrupted operation must not validate")
            }
        )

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

            assertNoCalculationOrCodecCalls(fixture)
        }
    }

    @Test
    fun `execute should reject report when model interrupts thread`() {

        val report = ValidationReport.valid()

        val fixture = TestModelFixture(
            validate = {
                Thread.currentThread().interrupt()
                report
            }
        )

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

            assertNoCalculationOrCodecCalls(fixture)
        }
    }

    @Test
    fun `execute should restore interrupt flag when model throws interrupted exception`() {

        val exception = InterruptedException(
            "Model validation interrupted"
        )

        val fixture = TestModelFixture(
            validate = {

                assertFalse(
                    Thread.currentThread().isInterrupted
                )

                throw exception
            }
        )

        withPreservedInterruptState {

            val thrown = assertFailsWith<InterruptedException> {
                executor.execute(
                    preparedRequest(fixture)
                )
            }

            assertSame(exception, thrown)

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, fixture.model.validateCalls)

            assertNoCalculationOrCodecCalls(fixture)
        }
    }

    @Test
    fun `execute should remain reusable after interruption is cleared`() {

        val report = ValidationReport.valid()

        val fixture = TestModelFixture(
            validate = { report }
        )

        val request = preparedRequest(fixture)

        withPreservedInterruptState {

            Thread.currentThread().interrupt()

            assertFailsWith<InterruptedException> {
                executor.execute(request)
            }

            assertEquals(0, fixture.model.validateCalls)

            assertTrue(Thread.interrupted())

            val result = executor.execute(request)

            assertSame(report, result)
            assertEquals(1, fixture.model.validateCalls)

            assertFalse(
                Thread.currentThread().isInterrupted
            )

            assertNoCalculationOrCodecCalls(fixture)
        }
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
            TestInput(value = index.toDouble())
        }

        val reports = List(requestCount) {
            ValidationReport.valid()
        }

        val fixture = TestModelFixture(
            validate = { input ->

                entered.countDown()

                check(
                    release.await(10, TimeUnit.SECONDS)
                ) {
                    "Validation release timed out"
                }

                reports[input.value.toInt()]
            }
        )

        val pool = Executors.newFixedThreadPool(
            requestCount
        )

        try {

            val futures = inputs.mapIndexed { index, input ->

                pool.submit<ValidationReport> {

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
                "Not all validation requests entered the model"
            )

            release.countDown()

            futures.forEachIndexed { index, future ->

                val result = future.get(
                    10,
                    TimeUnit.SECONDS
                )

                assertSame(
                    reports[index],
                    result
                )
            }

            assertEquals(
                requestCount,
                fixture.model.validateCalls
            )

            val arguments = fixture.model.validateArguments

            inputs.forEach { expected ->

                assertEquals(
                    1,
                    arguments.count { actual ->
                        actual === expected
                    }
                )
            }

            assertNoCalculationOrCodecCalls(fixture)

        } finally {

            release.countDown()

            pool.shutdownNow()

            assertTrue(
                pool.awaitTermination(
                    10,
                    TimeUnit.SECONDS
                ),
                "Validation worker pool did not terminate"
            )
        }
    }


    // ---------------------------------------------------------
    // Test helpers
    // ---------------------------------------------------------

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

    private fun assertNoCalculationOrCodecCalls(
        fixture: TestModelFixture
    ) {

        assertEquals(0, fixture.model.calculateCalls)

        assertEquals(0, fixture.inputCodec.decodeCalls)
        assertEquals(0, fixture.inputCodec.encodeCalls)

        assertEquals(0, fixture.outputCodec.decodeCalls)
        assertEquals(0, fixture.outputCodec.encodeCalls)
    }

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

    private fun diagnostic(
        severity: DiagnosticSeverity,
        code: String = "TEST_${severity.name}"
    ): Diagnostic =
        Diagnostic(
            code = code,
            message = "Test diagnostic: $code",
            severity = severity,
            source = "validation-test"
        )

    private fun assertValidationReport(
        report: ValidationReport,
        expectedValid: Boolean,
        expectedWarnings: Boolean
    ) {

        val fixture = TestModelFixture(
            validate = { report }
        )

        val result = executor.execute(
            preparedRequest(fixture)
        )

        assertSame(report, result)

        assertEquals(expectedValid, result.isValid)
        assertEquals(expectedWarnings, result.hasWarnings)

        assertEquals(
            report.diagnostics.size,
            result.diagnostics.size
        )

        report.diagnostics.forEachIndexed { index, expected ->

            assertSame(
                expected,
                result.diagnostics[index]
            )
        }

        assertEquals(1, fixture.model.validateCalls)

        assertNoCalculationOrCodecCalls(fixture)
    }

    private fun CalculationModelDescriptor.copyForAlternative():
            CalculationModelDescriptor =
        CalculationModelDescriptor(
            id = com.thermora.calculation.api.metadata
                .CalculationModelId("alternative-model"),
            name = "Alternative CLI Test Model",
            version = version,
            description = "Alternative model for generic execution tests"
        )

    // ---------------------------------------------------------
    // Validation diagnostics
    // ---------------------------------------------------------

    @Test
    fun `execute should preserve informational validation report`() {

        val diagnostic = diagnostic(
            DiagnosticSeverity.INFO
        )

        assertValidationReport(
            report = ValidationReport.of(diagnostic),
            expectedValid = true,
            expectedWarnings = false
        )
    }

    @Test
    fun `execute should preserve validation report with warnings`() {

        val diagnostic = diagnostic(
            DiagnosticSeverity.WARNING
        )

        assertValidationReport(
            report = ValidationReport.of(diagnostic),
            expectedValid = true,
            expectedWarnings = true
        )
    }

    @Test
    fun `execute should return physically invalid report without throwing`() {

        val diagnostic = diagnostic(
            DiagnosticSeverity.ERROR
        )

        assertValidationReport(
            report = ValidationReport.of(diagnostic),
            expectedValid = false,
            expectedWarnings = false
        )
    }

    @Test
    fun `execute should preserve mixed validation diagnostics`() {

        val report = ValidationReport.of(
            diagnostic(DiagnosticSeverity.INFO),
            diagnostic(DiagnosticSeverity.WARNING),
            diagnostic(DiagnosticSeverity.ERROR)
        )

        assertValidationReport(
            report = report,
            expectedValid = false,
            expectedWarnings = true
        )
    }

    @Test
    fun `execute should preserve diagnostic order and identity`() {

        val diagnostics = listOf(
            diagnostic(DiagnosticSeverity.WARNING, "FIRST"),
            diagnostic(DiagnosticSeverity.ERROR, "SECOND"),
            diagnostic(DiagnosticSeverity.INFO, "THIRD"),
            diagnostic(DiagnosticSeverity.WARNING, "FOURTH")
        )

        val report = ValidationReport(diagnostics)

        val fixture = TestModelFixture(
            validate = { report }
        )

        val result = executor.execute(
            preparedRequest(fixture)
        )

        assertSame(report, result)
        assertEquals(diagnostics.size, result.diagnostics.size)

        diagnostics.forEachIndexed { index, expected ->

            assertSame(
                expected,
                result.diagnostics[index]
            )
        }

        assertEquals(1, fixture.model.validateCalls)

        assertNoCalculationOrCodecCalls(fixture)
    }

    @Test
    fun `execute should not sanitize or project diagnostics`() {

        val diagnostic = Diagnostic(
            code = "INTERNAL_TEST_DIAGNOSTIC",
            message = "Original model diagnostic",
            severity = DiagnosticSeverity.WARNING,
            source = "internal.model.validation",
            details = linkedMapOf(
                "parameter" to "temperature",
                "value" to "123.45",
                "unit" to "K"
            )
        )

        val report = ValidationReport.of(diagnostic)

        val fixture = TestModelFixture(
            validate = { report }
        )

        val result = executor.execute(
            preparedRequest(fixture)
        )

        assertSame(report, result)

        val actual = result.diagnostics.single()

        assertSame(diagnostic, actual)

        assertEquals(diagnostic.code, actual.code)
        assertEquals(diagnostic.message, actual.message)
        assertEquals(diagnostic.severity, actual.severity)
        assertEquals(diagnostic.source, actual.source)
        assertEquals(diagnostic.details, actual.details)

        assertEquals(1, fixture.model.validateCalls)

        assertNoCalculationOrCodecCalls(fixture)
    }

    // ---------------------------------------------------------
    // Generic type safety
    // ---------------------------------------------------------

    @Test
    fun `execute should support different model input and output types`() {

        val firstInput = TestInput(value = 42.0)

        val firstReport = ValidationReport.valid()

        val firstFixture = TestModelFixture(
            validate = { firstReport }
        )

        val secondInput = AlternativeInput(
            name = "alternative-input"
        )

        val secondReport = ValidationReport.of(
            diagnostic(DiagnosticSeverity.WARNING)
        )

        val secondModel = AlternativeCalculationModel(
            descriptor = firstFixture.descriptor.copyForAlternative(),
            report = secondReport
        )

        val secondInputCodec = RecordingSnapshotCodec(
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

        val secondOutputCodec = RecordingSnapshotCodec(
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

        val secondBinding = ModelBinding(
            model = secondModel,
            inputCodec = secondInputCodec,
            outputCodec = secondOutputCodec
        )

        val firstRequest = preparedRequest(
            fixture = firstFixture,
            input = firstInput,
            requestId = "first-request"
        )

        val secondRequest = PreparedRequest(
            requestId = "second-request",
            binding = secondBinding,
            input = secondInput
        )

        val requests: List<PreparedRequest<*, *>> = listOf(
            firstRequest,
            secondRequest,
            firstRequest,
            secondRequest
        )

        val results = requests.map { request ->
            executor.execute(request)
        }

        assertSame(firstReport, results[0])
        assertSame(secondReport, results[1])
        assertSame(firstReport, results[2])
        assertSame(secondReport, results[3])

        assertEquals(2, firstFixture.model.validateCalls)
        assertEquals(2, secondModel.validatedInputs.size)

        firstFixture.model.validateArguments.forEach {
            assertSame(firstInput, it)
        }

        secondModel.validatedInputs.forEach {
            assertSame(secondInput, it)
        }

        assertNoCalculationOrCodecCalls(firstFixture)

        assertEquals(0, secondModel.calculateCalls)

        assertEquals(0, secondInputCodec.decodeCalls)
        assertEquals(0, secondInputCodec.encodeCalls)

        assertEquals(0, secondOutputCodec.decodeCalls)
        assertEquals(0, secondOutputCodec.encodeCalls)
    }

    private data class AlternativeInput(
        val name: String
    ) : CalculationInput

    private data class AlternativeOutput(
        val result: String
    ) : CalculationOutput

    private class AlternativeCalculationModel(
        override val descriptor: CalculationModelDescriptor,
        private val report: ValidationReport
    ) : CalculationModel<AlternativeInput, AlternativeOutput> {

        override val inputType =
            AlternativeInput::class

        override val outputType =
            AlternativeOutput::class

        val validatedInputs =
            mutableListOf<AlternativeInput>()

        var calculateCalls: Int = 0
            private set

        override fun validate(
            input: AlternativeInput
        ): ValidationReport {

            validatedInputs.add(input)

            return report
        }

        override fun calculate(
            input: AlternativeInput
        ): CalculationResult<AlternativeOutput> {

            calculateCalls++

            error("Calculation must not be invoked")
        }
    }
}