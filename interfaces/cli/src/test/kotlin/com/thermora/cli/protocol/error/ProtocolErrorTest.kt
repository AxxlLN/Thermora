package com.thermora.cli.protocol.error

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProtocolErrorTest {

    @Test
    fun `should preserve stable error stage wire values`() {

        val expected = mapOf(
            ProtocolErrorStage.COMMAND to "command",
            ProtocolErrorStage.TRANSPORT to "transport",
            ProtocolErrorStage.PROTOCOL to "protocol",
            ProtocolErrorStage.DISPATCH to "dispatch",
            ProtocolErrorStage.INPUT to "input",
            ProtocolErrorStage.VALIDATION to "validation",
            ProtocolErrorStage.CALCULATION to "calculation",
            ProtocolErrorStage.OUTPUT to "output",
            ProtocolErrorStage.INTERNAL to "internal"
        )

        assertEquals(
            expected,
            ProtocolErrorStage.entries.associateWith {
                it.wireValue
            }
        )
    }

    @Test
    fun `should preserve protocol v1 error codes`() {

        val expected = setOf(
            "UNKNOWN_COMMAND",
            "INVALID_ARGUMENTS",
            "EMPTY_REQUEST",
            "INVALID_UTF8",
            "UNEXPECTED_BOM",
            "REQUEST_TOO_LARGE",
            "INPUT_READ_FAILED",
            "INVALID_JSON",
            "INVALID_REQUEST",
            "UNSUPPORTED_PROTOCOL_VERSION",
            "INVALID_REQUEST_ID",
            "INVALID_MODEL_ID",
            "MODEL_NOT_FOUND",
            "MODEL_VERSION_MISMATCH",
            "INPUT_SCHEMA_MISMATCH",
            "UNSUPPORTED_INPUT_SCHEMA",
            "INVALID_INPUT_PAYLOAD",
            "INVALID_INPUT_VALUE",
            "INPUT_DECODING_FAILED",
            "VALIDATION_FAILED",
            "CALCULATION_FAILED",
            "OUTPUT_ENCODING_FAILED",
            "RESPONSE_TOO_LARGE",
            "SCHEMA_RESOURCE_UNAVAILABLE",
            "INVALID_CONFIGURATION",
            "INTERNAL_ERROR"
        )

        assertEquals(
            expected,
            ProtocolErrorCode.entries.map {
                it.name
            }.toSet()
        )
    }

    @Test
    fun `error codes should use uppercase ASCII identifiers`() {

        val pattern = Regex("[A-Z][A-Z0-9_]*")

        assertTrue(
            ProtocolErrorCode.entries.all {
                pattern.matches(it.name)
            }
        )
    }

    @Test
    fun `should preserve error metadata`() {

        val error = ProtocolError(
            stage = ProtocolErrorStage.DISPATCH,
            code = ProtocolErrorCode.MODEL_NOT_FOUND,
            message = "Model was not found"
        )

        assertEquals(
            ProtocolErrorStage.DISPATCH,
            error.stage
        )

        assertEquals(
            ProtocolErrorCode.MODEL_NOT_FOUND,
            error.code
        )

        assertEquals(
            "Model was not found",
            error.message
        )
    }
}