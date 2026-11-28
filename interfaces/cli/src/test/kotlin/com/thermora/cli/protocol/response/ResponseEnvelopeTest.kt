package com.thermora.cli.protocol.response

import com.thermora.cli.protocol.error.ProtocolError
import com.thermora.cli.protocol.error.ProtocolErrorCode
import com.thermora.cli.protocol.error.ProtocolErrorStage
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ResponseEnvelopeTest {

    @Test
    fun `should preserve response status wire values`() {

        assertEquals(
            "success",
            ResponseStatus.SUCCESS.wireValue
        )

        assertEquals(
            "failure",
            ResponseStatus.FAILURE.wireValue
        )
    }

    @Test
    fun `successful response should use protocol version one`() {

        val response = createSuccess()

        assertEquals(1, response.protocolVersion)
    }

    @Test
    fun `failed response should use protocol version one`() {

        val response = createFailure()

        assertEquals(1, response.protocolVersion)
    }

    @Test
    fun `successful response should have success status`() {

        assertEquals(
            ResponseStatus.SUCCESS,
            createSuccess().status
        )
    }

    @Test
    fun `failed response should have failure status`() {

        assertEquals(
            ResponseStatus.FAILURE,
            createFailure().status
        )
    }

    @Test
    fun `successful response should preserve request identifier`() {

        assertEquals(
            "request-001",
            createSuccess().requestId
        )
    }

    @Test
    fun `successful response should support missing request identifier`() {

        val response = ResponseEnvelope.Success(
            requestId = null,
            data = "{}"
        )

        assertNull(response.requestId)
    }

    @Test
    fun `failed response should support missing request identifier`() {

        val response = ResponseEnvelope.Failure(
            requestId = null,
            error = createError()
        )

        assertNull(response.requestId)
    }

    @Test
    fun `successful response should preserve original data text`() {

        val data = """{ "value": -0.0 }"""

        val response = ResponseEnvelope.Success(
            requestId = "request-001",
            data = data
        )

        assertEquals(data, response.data)
    }

    @Test
    fun `failed response should preserve protocol error`() {

        val error = createError()

        val response = ResponseEnvelope.Failure(
            requestId = "request-001",
            error = error
        )

        assertSame(error, response.error)
    }

    @Test
    fun `responses should have empty diagnostics by default`() {

        assertTrue(
            createSuccess().diagnostics.isEmpty()
        )

        assertTrue(
            createFailure().diagnostics.isEmpty()
        )
    }

    @Test
    fun `successful response should preserve diagnostic order`() {

        val first = createDiagnostic("FIRST")
        val second = createDiagnostic("SECOND")

        val response = createSuccess(
            listOf(first, second)
        )

        assertEquals(
            listOf(first, second),
            response.diagnostics
        )
    }

    @Test
    fun `failed response should preserve diagnostic order`() {

        val first = createDiagnostic("FIRST")
        val second = createDiagnostic("SECOND")

        val response = createFailure(
            listOf(first, second)
        )

        assertEquals(
            listOf(first, second),
            response.diagnostics
        )
    }

    @Test
    fun `successful response should defensively copy diagnostics`() {

        val diagnostic = createDiagnostic("FIRST")

        val diagnostics = mutableListOf(diagnostic)

        val response = createSuccess(diagnostics)

        diagnostics.clear()

        assertEquals(
            listOf(diagnostic),
            response.diagnostics
        )
    }

    @Test
    fun `failed response should defensively copy diagnostics`() {

        val diagnostic = createDiagnostic("FIRST")

        val diagnostics = mutableListOf(diagnostic)

        val response = createFailure(diagnostics)

        diagnostics.clear()

        assertEquals(
            listOf(diagnostic),
            response.diagnostics
        )
    }

    @Test
    fun `successful response diagnostics should be unmodifiable`() {

        val response = createSuccess(
            listOf(createDiagnostic("FIRST"))
        )

        assertFailsWith<UnsupportedOperationException> {

            (response.diagnostics as MutableList<Diagnostic>)
                .clear()
        }
    }

    @Test
    fun `failed response diagnostics should be unmodifiable`() {

        val response = createFailure(
            listOf(createDiagnostic("FIRST"))
        )

        assertFailsWith<UnsupportedOperationException> {

            (response.diagnostics as MutableList<Diagnostic>)
                .clear()
        }
    }

    private fun createSuccess(
        diagnostics: List<Diagnostic> = emptyList()
    ): ResponseEnvelope.Success =
        ResponseEnvelope.Success(
            requestId = "request-001",
            data = "{}",
            diagnostics = diagnostics
        )

    private fun createFailure(
        diagnostics: List<Diagnostic> = emptyList()
    ): ResponseEnvelope.Failure =
        ResponseEnvelope.Failure(
            requestId = "request-001",
            error = createError(),
            diagnostics = diagnostics
        )

    private fun createError(): ProtocolError =
        ProtocolError(
            stage = ProtocolErrorStage.INTERNAL,
            code = ProtocolErrorCode.INTERNAL_ERROR,
            message = "Internal error"
        )

    private fun createDiagnostic(
        code: String
    ): Diagnostic =
        Diagnostic(
            code = code,
            message = "Test diagnostic",
            severity = DiagnosticSeverity.WARNING
        )
}