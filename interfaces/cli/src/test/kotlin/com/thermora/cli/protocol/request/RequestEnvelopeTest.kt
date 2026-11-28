package com.thermora.cli.protocol.request

import com.thermora.cli.protocol.error.ProtocolError
import com.thermora.cli.protocol.error.ProtocolErrorCode
import com.thermora.cli.protocol.error.ProtocolErrorStage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class RequestEnvelopeTest {

    @Test
    fun `should preserve request metadata`() {

        val request = createRequest()

        assertEquals(1, request.protocolVersion)
        assertEquals("request-001", request.requestId)

        assertEquals(
            "sealed-housing-legacy",
            request.modelId
        )

        assertEquals("1.0.0", request.modelVersion)
    }

    @Test
    fun `should preserve input schema metadata`() {

        val input = createRequest().input

        assertEquals(
            "thermora.sealed-housing.legacy.input",
            input.schemaId
        )

        assertEquals(1, input.schemaVersion)
    }

    @Test
    fun `should preserve original payload text`() {

        val payload =
            """{ "value": -0.0, "other": 1.00e-10 }"""

        val request = createRequest(payload)

        assertEquals(
            payload,
            request.input.payload
        )
    }

    @Test
    fun `should preserve duplicate fields for decoder validation`() {

        val payload = """{"value":1,"value":2}"""

        val request = createRequest(payload)

        assertEquals(
            payload,
            request.input.payload
        )
    }

    @Test
    fun `successful decode should preserve request instance`() {

        val request = createRequest()

        val result = RequestDecodeResult.Success(
            request
        )

        assertSame(request, result.request)
    }

    @Test
    fun `failed decode should support missing request identifier`() {

        val result = RequestDecodeResult.Failure(
            requestId = null,
            error = createError()
        )

        assertNull(result.requestId)
    }

    @Test
    fun `failed decode should preserve trusted request identifier`() {

        val result = RequestDecodeResult.Failure(
            requestId = "request-001",
            error = createError()
        )

        assertEquals(
            "request-001",
            result.requestId
        )

        assertEquals(
            ProtocolErrorCode.INVALID_REQUEST,
            result.error.code
        )
    }

    private fun createRequest(
        payload: String = "{}"
    ): RequestEnvelope =
        RequestEnvelope(
            protocolVersion = 1,
            requestId = "request-001",
            modelId = "sealed-housing-legacy",
            modelVersion = "1.0.0",
            input = RequestInput(
                schemaId =
                    "thermora.sealed-housing.legacy.input",
                schemaVersion = 1,
                payload = payload
            )
        )

    private fun createError(): ProtocolError =
        ProtocolError(
            stage = ProtocolErrorStage.PROTOCOL,
            code = ProtocolErrorCode.INVALID_REQUEST,
            message = "Invalid request"
        )
}