package com.thermora.cli.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProtocolVersionTest {

    @Test
    fun `current protocol version should be one`() {
        assertEquals(1, ProtocolVersion.CURRENT)
    }

    @Test
    fun `supported versions should contain only version one`() {
        assertEquals(
            listOf(1),
            ProtocolVersion.supported
        )
    }

    @Test
    fun `should support version one`() {
        assertTrue(
            ProtocolVersion.isSupported(1)
        )
    }

    @Test
    fun `should reject unsupported versions`() {

        listOf(
            Int.MIN_VALUE,
            -1,
            0,
            2,
            Int.MAX_VALUE
        ).forEach { version ->

            assertFalse(
                ProtocolVersion.isSupported(version)
            )
        }
    }
}