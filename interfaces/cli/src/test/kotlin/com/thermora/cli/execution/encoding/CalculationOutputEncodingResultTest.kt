package com.thermora.cli.execution.encoding

import com.thermora.application.ports.codec.SnapshotCodecError
import com.thermora.application.ports.snapshot.SnapshotPayload
import com.thermora.cli.protocol.response.ResponseEncodeError
import com.thermora.cli.testing.TestModelFixture
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CalculationOutputEncodingResultTest {

    private val fixture = TestModelFixture()

    private val payload = SnapshotPayload(
        schema = fixture.outputSchema,
        content = """{"value":84.0}"""
    )

    // ---------------------------------------------------------
    // Success contract
    // ---------------------------------------------------------

    @Test
    fun `success should preserve original descriptor`() {

        val result = success()

        assertSame(fixture.descriptor, result.descriptor)
    }

    @Test
    fun `success should preserve original payload`() {

        val result = success()

        assertSame(payload, result.payload)
    }

    @Test
    fun `success should preserve payload schema and content`() {

        val result = success()

        assertSame(fixture.outputSchema, result.payload.schema)

        assertEquals(
            """{"value":84.0}""",
            result.payload.content
        )
    }

    @Test
    fun `success should have empty diagnostics by default`() {

        assertTrue(success().diagnostics.isEmpty())
    }

    @Test
    fun `success should preserve diagnostic instances`() {

        val warning = diagnostic("WARNING")

        val result = success(listOf(warning))

        assertSame(warning, result.diagnostics.single())
    }

    @Test
    fun `success should preserve diagnostic order and duplicates`() {

        val first = diagnostic("FIRST")
        val second = diagnostic("SECOND")

        val result = success(
            listOf(first, second, first)
        )

        assertEquals(3, result.diagnostics.size)

        assertSame(first, result.diagnostics[0])
        assertSame(second, result.diagnostics[1])
        assertSame(first, result.diagnostics[2])
    }

    @Test
    fun `success should defensively copy diagnostics`() {

        val warning = diagnostic("ORIGINAL")

        val source = mutableListOf(warning)

        val result = success(source)

        source.clear()
        source.add(diagnostic("REPLACEMENT"))

        assertEquals(1, result.diagnostics.size)
        assertSame(warning, result.diagnostics.single())
    }

    @Test
    fun `success diagnostics should be immutable`() {

        val result = success(
            listOf(diagnostic("ORIGINAL"))
        )

        assertImmutable(result.diagnostics)
    }

    // ---------------------------------------------------------
    // Failure contract
    // ---------------------------------------------------------

    @Test
    fun `failure should preserve codec error`() {

        val error = CalculationOutputEncodingError.CodecFailure(
            SnapshotCodecError.INTERNAL_ERROR
        )

        val result = CalculationOutputEncodingResult.Failure(
            error = error
        )

        assertSame(error, result.error)
    }

    @Test
    fun `failure should preserve response error`() {

        val error = CalculationOutputEncodingError.ResponseFailure(
            ResponseEncodeError.INVALID_RESPONSE
        )

        val result = CalculationOutputEncodingResult.Failure(
            error = error
        )

        assertSame(error, result.error)
    }

    @Test
    fun `failure should have empty diagnostics by default`() {

        assertTrue(failure().diagnostics.isEmpty())
    }

    @Test
    fun `failure should preserve diagnostic instances`() {

        val warning = diagnostic("WARNING")

        val result = failure(listOf(warning))

        assertSame(warning, result.diagnostics.single())
    }

    @Test
    fun `failure should preserve diagnostic order and duplicates`() {

        val first = diagnostic("FIRST")
        val second = diagnostic("SECOND")

        val result = failure(
            listOf(first, second, first)
        )

        assertEquals(3, result.diagnostics.size)

        assertSame(first, result.diagnostics[0])
        assertSame(second, result.diagnostics[1])
        assertSame(first, result.diagnostics[2])
    }

    @Test
    fun `failure should defensively copy diagnostics`() {

        val warning = diagnostic("ORIGINAL")

        val source = mutableListOf(warning)

        val result = failure(source)

        source.clear()
        source.add(diagnostic("REPLACEMENT"))

        assertEquals(1, result.diagnostics.size)
        assertSame(warning, result.diagnostics.single())
    }

    @Test
    fun `failure diagnostics should be immutable`() {

        val result = failure(
            listOf(diagnostic("ORIGINAL"))
        )

        assertImmutable(result.diagnostics)
    }

    // ---------------------------------------------------------
    // Typed errors
    // ---------------------------------------------------------

    @Test
    fun `codec failure should preserve every codec error`() {

        SnapshotCodecError.entries.forEach { error ->

            val failure =
                CalculationOutputEncodingError.CodecFailure(error)

            assertEquals(error, failure.error)

            assertEquals(
                CalculationOutputEncodingError.CodecFailure(error),
                failure
            )
        }
    }

    @Test
    fun `response failure should preserve every response error`() {

        ResponseEncodeError.entries.forEach { error ->

            val failure =
                CalculationOutputEncodingError.ResponseFailure(error)

            assertEquals(error, failure.error)

            assertEquals(
                CalculationOutputEncodingError.ResponseFailure(error),
                failure
            )
        }
    }

    // ---------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------

    private fun success(
        diagnostics: List<Diagnostic> = emptyList()
    ): CalculationOutputEncodingResult.Success =
        CalculationOutputEncodingResult.Success(
            descriptor = fixture.descriptor,
            payload = payload,
            diagnostics = diagnostics
        )

    private fun failure(
        diagnostics: List<Diagnostic> = emptyList()
    ): CalculationOutputEncodingResult.Failure =
        CalculationOutputEncodingResult.Failure(
            error = CalculationOutputEncodingError.ResponseFailure(
                ResponseEncodeError.INVALID_RESPONSE
            ),
            diagnostics = diagnostics
        )

    private fun diagnostic(
        code: String
    ): Diagnostic =
        Diagnostic(
            code = code,
            message = "Test diagnostic: $code",
            severity = DiagnosticSeverity.WARNING
        )

    private fun assertImmutable(
        diagnostics: List<Diagnostic>
    ) {

        val mutable = diagnostics as MutableList<Diagnostic>

        assertFailsWith<UnsupportedOperationException> {
            mutable.add(diagnostic("NEW"))
        }

        assertFailsWith<UnsupportedOperationException> {
            mutable[0] = diagnostic("REPLACEMENT")
        }

        assertFailsWith<UnsupportedOperationException> {
            mutable.removeAt(0)
        }

        assertFailsWith<UnsupportedOperationException> {
            mutable.clear()
        }
    }
}
