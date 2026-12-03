package com.thermora.cli.process

import com.thermora.cli.execution.ProcessExecutionPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ProcessExecutionContextTest {

    @Test
    fun `context should have initial startup state`() {

        val context = ProcessExecutionContext()

        assertEquals(
            ProcessExecutionPhase.STARTUP,
            context.phase
        )

        assertEquals(
            ProcessOutputMode.UNRESOLVED,
            context.outputMode
        )

        assertNull(context.trustedRequestId)
    }

    @Test
    fun `context should support sequential phase transitions`() {

        val context = ProcessExecutionContext()

        ProcessExecutionPhase.entries.forEach { phase ->

            context.enterPhase(phase)

            assertEquals(phase, context.phase)
        }
    }

    @Test
    fun `context should allow skipping execution phases`() {

        val context = ProcessExecutionContext()

        context.enterPhase(
            ProcessExecutionPhase.COMMAND_EXECUTION
        )

        assertEquals(
            ProcessExecutionPhase.COMMAND_EXECUTION,
            context.phase
        )
    }

    @Test
    fun `context should allow entering current phase again`() {

        val context = ProcessExecutionContext()

        context.enterPhase(
            ProcessExecutionPhase.COMMAND_PARSING
        )

        context.enterPhase(
            ProcessExecutionPhase.COMMAND_PARSING
        )

        assertEquals(
            ProcessExecutionPhase.COMMAND_PARSING,
            context.phase
        )
    }

    @Test
    fun `context should reject backward phase transitions`() {

        val context = ProcessExecutionContext()

        context.enterPhase(
            ProcessExecutionPhase.COMMAND_EXECUTION
        )

        assertFailsWith<IllegalStateException> {

            context.enterPhase(
                ProcessExecutionPhase.BOOTSTRAP
            )
        }

        assertEquals(
            ProcessExecutionPhase.COMMAND_EXECUTION,
            context.phase
        )
    }

    @Test
    fun `context should support human output mode`() {

        val context = ProcessExecutionContext()

        context.selectOutputMode(
            ProcessOutputMode.HUMAN
        )

        assertEquals(
            ProcessOutputMode.HUMAN,
            context.outputMode
        )
    }

    @Test
    fun `context should support machine output mode`() {

        val context = ProcessExecutionContext()

        context.selectOutputMode(
            ProcessOutputMode.MACHINE
        )

        assertEquals(
            ProcessOutputMode.MACHINE,
            context.outputMode
        )
    }

    @Test
    fun `context should reject unresolved output mode selection`() {

        val context = ProcessExecutionContext()

        assertFailsWith<IllegalArgumentException> {

            context.selectOutputMode(
                ProcessOutputMode.UNRESOLVED
            )
        }

        assertEquals(
            ProcessOutputMode.UNRESOLVED,
            context.outputMode
        )
    }

    @Test
    fun `context should allow selecting same output mode again`() {

        val context = ProcessExecutionContext()

        repeat(2) {

            context.selectOutputMode(
                ProcessOutputMode.MACHINE
            )
        }

        assertEquals(
            ProcessOutputMode.MACHINE,
            context.outputMode
        )
    }

    @Test
    fun `context should reject switching human mode to machine mode`() {

        val context = ProcessExecutionContext()

        context.selectOutputMode(
            ProcessOutputMode.HUMAN
        )

        assertFailsWith<IllegalStateException> {

            context.selectOutputMode(
                ProcessOutputMode.MACHINE
            )
        }

        assertEquals(
            ProcessOutputMode.HUMAN,
            context.outputMode
        )
    }

    @Test
    fun `context should reject switching machine mode to human mode`() {

        val context = ProcessExecutionContext()

        context.selectOutputMode(
            ProcessOutputMode.MACHINE
        )

        assertFailsWith<IllegalStateException> {

            context.selectOutputMode(
                ProcessOutputMode.HUMAN
            )
        }

        assertEquals(
            ProcessOutputMode.MACHINE,
            context.outputMode
        )
    }

    @Test
    fun `context should accept trusted request identifier`() {

        val context = requestPreparationContext()

        context.acceptTrustedRequestId("request-001")

        assertEquals(
            "request-001",
            context.trustedRequestId
        )
    }

    @Test
    fun `context should allow accepting same request identifier again`() {

        val context = requestPreparationContext()

        repeat(2) {

            context.acceptTrustedRequestId("request-001")
        }

        assertEquals(
            "request-001",
            context.trustedRequestId
        )
    }

    @Test
    fun `context should reject replacing trusted request identifier`() {

        val context = requestPreparationContext()

        context.acceptTrustedRequestId("request-001")

        assertFailsWith<IllegalStateException> {

            context.acceptTrustedRequestId("request-002")
        }

        assertEquals(
            "request-001",
            context.trustedRequestId
        )
    }

    @Test
    fun `context should reject request identifier in human mode`() {

        val context = ProcessExecutionContext()

        context.selectOutputMode(
            ProcessOutputMode.HUMAN
        )

        context.enterPhase(
            ProcessExecutionPhase.REQUEST_PREPARATION
        )

        assertFailsWith<IllegalStateException> {

            context.acceptTrustedRequestId("request-001")
        }

        assertNull(context.trustedRequestId)
    }

    @Test
    fun `context should reject request identifier in unresolved mode`() {

        val context = ProcessExecutionContext()

        context.enterPhase(
            ProcessExecutionPhase.REQUEST_PREPARATION
        )

        assertFailsWith<IllegalStateException> {

            context.acceptTrustedRequestId("request-001")
        }

        assertNull(context.trustedRequestId)
    }

    @Test
    fun `context should reject request identifier before request preparation`() {

        val context = ProcessExecutionContext()

        context.selectOutputMode(
            ProcessOutputMode.MACHINE
        )

        assertFailsWith<IllegalStateException> {

            context.acceptTrustedRequestId("request-001")
        }

        assertNull(context.trustedRequestId)
    }

    @Test
    fun `context should reject request identifier after request preparation`() {

        val context = requestPreparationContext()

        context.enterPhase(
            ProcessExecutionPhase.COMMAND_EXECUTION
        )

        assertFailsWith<IllegalStateException> {

            context.acceptTrustedRequestId("request-001")
        }

        assertNull(context.trustedRequestId)
    }

    @Test
    fun `context should preserve request identifier across phases`() {

        val context = requestPreparationContext()

        context.acceptTrustedRequestId("request-001")

        context.enterPhase(
            ProcessExecutionPhase.COMMAND_EXECUTION
        )

        context.enterPhase(
            ProcessExecutionPhase.RESPONSE_PREPARATION
        )

        context.enterPhase(
            ProcessExecutionPhase.RESPONSE_DELIVERY
        )

        context.enterPhase(
            ProcessExecutionPhase.COMPLETED
        )

        assertEquals(
            "request-001",
            context.trustedRequestId
        )
    }

    @Test
    fun `completed context should reject further mutations`() {

        val context = requestPreparationContext()

        context.acceptTrustedRequestId("request-001")

        context.enterPhase(
            ProcessExecutionPhase.COMPLETED
        )

        assertFailsWith<IllegalStateException> {

            context.enterPhase(
                ProcessExecutionPhase.COMPLETED
            )
        }

        assertFailsWith<IllegalStateException> {

            context.selectOutputMode(
                ProcessOutputMode.MACHINE
            )
        }

        assertFailsWith<IllegalStateException> {

            context.acceptTrustedRequestId("request-001")
        }

        assertEquals(
            ProcessExecutionPhase.COMPLETED,
            context.phase
        )

        assertEquals(
            ProcessOutputMode.MACHINE,
            context.outputMode
        )

        assertEquals(
            "request-001",
            context.trustedRequestId
        )
    }

    @Test
    fun `execution contexts should be isolated`() {

        val first = requestPreparationContext()

        val second = ProcessExecutionContext()

        first.acceptTrustedRequestId("request-001")

        first.enterPhase(
            ProcessExecutionPhase.COMPLETED
        )

        assertEquals(
            ProcessExecutionPhase.STARTUP,
            second.phase
        )

        assertEquals(
            ProcessOutputMode.UNRESOLVED,
            second.outputMode
        )

        assertNull(second.trustedRequestId)
    }

    private fun requestPreparationContext():
            ProcessExecutionContext {

        return ProcessExecutionContext().apply {

            selectOutputMode(
                ProcessOutputMode.MACHINE
            )

            enterPhase(
                ProcessExecutionPhase.REQUEST_PREPARATION
            )
        }
    }
}