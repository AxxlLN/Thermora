package com.thermora.cli.protocol

import com.thermora.cli.transport.TransportLimits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProtocolLimitsTest {

    @Test
    fun `should define protocol identifier limits`() {

        assertEquals(
            128,
            ProtocolLimits.MAX_REQUEST_ID_LENGTH
        )

        assertEquals(
            128,
            ProtocolLimits.MAX_MODEL_ID_LENGTH
        )

        assertEquals(
            128,
            ProtocolLimits.MAX_MODEL_VERSION_LENGTH
        )

        assertEquals(
            256,
            ProtocolLimits.MAX_SCHEMA_ID_LENGTH
        )
    }

    @Test
    fun `should define JSON depth limits`() {

        assertEquals(
            40,
            ProtocolLimits.MAX_JSON_DEPTH
        )

        assertEquals(
            32,
            ProtocolLimits.MAX_PAYLOAD_DEPTH
        )
    }

    @Test
    fun `payload limit should be one mebibyte`() {

        assertEquals(
            1_048_576,
            ProtocolLimits.MAX_PAYLOAD_BYTES
        )
    }

    @Test
    fun `payload limit should be below transport limit`() {

        assertTrue(
            ProtocolLimits.MAX_PAYLOAD_BYTES <
                    TransportLimits.MAX_REQUEST_BYTES
        )

        assertTrue(
            ProtocolLimits.MAX_PAYLOAD_BYTES <
                    TransportLimits.MAX_RESPONSE_BYTES
        )
    }

    @Test
    fun `payload depth should be below envelope depth`() {

        assertTrue(
            ProtocolLimits.MAX_PAYLOAD_DEPTH <
                    ProtocolLimits.MAX_JSON_DEPTH
        )
    }

    @Test
    fun `should define payload structural limits`() {

        assertEquals(
            256,
            ProtocolLimits.MAX_PAYLOAD_ARRAY_LENGTH
        )

        assertEquals(
            256,
            ProtocolLimits.MAX_PAYLOAD_STRING_LENGTH
        )

        assertEquals(
            256,
            ProtocolLimits.MAX_PAYLOAD_FIELD_NAME_LENGTH
        )

        assertEquals(
            64,
            ProtocolLimits.MAX_NUMBER_LENGTH
        )
    }

    @Test
    fun `should define diagnostic limits`() {

        assertEquals(
            256,
            ProtocolLimits.MAX_DIAGNOSTICS
        )

        assertEquals(
            256,
            ProtocolLimits.MAX_DIAGNOSTIC_DETAILS
        )

        assertEquals(
            8192,
            ProtocolLimits.MAX_MESSAGE_LENGTH
        )
    }
}