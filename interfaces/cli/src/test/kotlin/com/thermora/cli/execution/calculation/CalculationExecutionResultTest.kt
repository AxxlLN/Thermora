package com.thermora.cli.execution.calculation

import com.thermora.cli.testing.TestModelFixture
import com.thermora.cli.testing.TestOutput
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import com.thermora.foundation.common.result.CalculationResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CalculationExecutionResultTest {

    @Test
    fun `success should preserve original binding`() {

        val fixture = TestModelFixture()

        val result = CalculationExecutionResult.Success(
            binding = fixture.binding,
            output = TestOutput()
        )

        assertSame(fixture.binding, result.binding)
    }

    @Test
    fun `success should preserve original output instance`() {

        val fixture = TestModelFixture()
        val output = TestOutput(value = 123.45)

        val result = CalculationExecutionResult.Success(
            binding = fixture.binding,
            output = output
        )

        assertSame(output, result.output)
    }

    @Test
    fun `success should contain empty diagnostics by default`() {

        val fixture = TestModelFixture()

        val result = CalculationExecutionResult.Success(
            binding = fixture.binding,
            output = TestOutput()
        )

        assertTrue(result.diagnostics.isEmpty())
    }

    @Test
    fun `success should preserve diagnostic order and identity`() {

        val fixture = TestModelFixture()

        val first = diagnostic("FIRST")
        val second = diagnostic("SECOND")

        val result = CalculationExecutionResult.Success(
            binding = fixture.binding,
            output = TestOutput(),
            diagnostics = listOf(first, second, first)
        )

        assertEquals(3, result.diagnostics.size)

        assertSame(first, result.diagnostics[0])
        assertSame(second, result.diagnostics[1])
        assertSame(first, result.diagnostics[2])
    }

    @Test
    fun `success should defensively copy diagnostics`() {

        val fixture = TestModelFixture()
        val original = diagnostic("ORIGINAL")
        val diagnostics = mutableListOf(original)

        val result = CalculationExecutionResult.Success(
            binding = fixture.binding,
            output = TestOutput(),
            diagnostics = diagnostics
        )

        diagnostics.clear()
        diagnostics.add(diagnostic("REPLACEMENT"))

        assertEquals(1, result.diagnostics.size)
        assertSame(original, result.diagnostics.single())
    }

    @Test
    fun `success diagnostics should be immutable`() {

        val fixture = TestModelFixture()

        val result = CalculationExecutionResult.Success(
            binding = fixture.binding,
            output = TestOutput(),
            diagnostics = listOf(diagnostic("ORIGINAL"))
        )

        assertFailsWith<UnsupportedOperationException> {

            (result.diagnostics as MutableList<Diagnostic>)
                .add(diagnostic("UNEXPECTED"))
        }
    }

    @Test
    fun `failure should preserve original Core failure`() {

        val original = CalculationResult.Failure(
            listOf(diagnostic("CALCULATION_FAILED"))
        )

        val result = CalculationExecutionResult.Failure(
            failure = original
        )

        assertSame(original, result.failure)
    }

    @Test
    fun `failure should expose original Core diagnostics`() {

        val original = CalculationResult.Failure(
            listOf(diagnostic("CALCULATION_FAILED"))
        )

        val result = CalculationExecutionResult.Failure(
            failure = original
        )

        assertSame(
            original.diagnostics,
            result.diagnostics
        )
    }

    @Test
    fun `failure should preserve empty diagnostics`() {

        val original = CalculationResult.Failure(
            emptyList()
        )

        val result = CalculationExecutionResult.Failure(
            failure = original
        )

        assertSame(original, result.failure)
        assertTrue(result.diagnostics.isEmpty())
    }

    @Test
    fun `failure diagnostics should be immutable`() {

        val original = CalculationResult.Failure(
            listOf(diagnostic("ORIGINAL"))
        )

        val result = CalculationExecutionResult.Failure(
            failure = original
        )

        assertFailsWith<UnsupportedOperationException> {

            (result.diagnostics as MutableList<Diagnostic>)
                .clear()
        }
    }

    private fun diagnostic(
        code: String
    ): Diagnostic =
        Diagnostic(
            code = code,
            message = "Test diagnostic: $code",
            severity = DiagnosticSeverity.WARNING,
            source = "calculation-result-test"
        )
}
