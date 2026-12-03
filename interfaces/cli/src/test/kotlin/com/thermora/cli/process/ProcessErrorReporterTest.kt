package com.thermora.cli.process

import com.thermora.cli.execution.ProcessExecutionPhase
import com.thermora.cli.diagnostics.SafeErrorReporter
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.error.ErrorMapper
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.protocol.response.ResponseEnvelope
import com.thermora.cli.transport.BoundedOutputWriter
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ProcessErrorReporterTest {

    @Test
    fun `reporter should use stderr for unresolved output mode`() {

        val fixture = Fixture()

        val exitCode = fixture.reporter.report(
            failure = internalFailure(),
            context = ProcessExecutionContext()
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            exitCode
        )

        assertEquals("", fixture.stdoutText)

        assertEquals(
            "$INTERNAL_MESSAGE\n",
            fixture.stderrText
        )

        assertTrue(fixture.writer.canWriteResponse)
    }

    @Test
    fun `reporter should use stderr for human output mode`() {

        val fixture = Fixture()

        val context = ProcessExecutionContext().apply {

            selectOutputMode(
                ProcessOutputMode.HUMAN
            )
        }

        val exitCode = fixture.reporter.report(
            failure = internalFailure(),
            context = context
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            exitCode
        )

        assertEquals("", fixture.stdoutText)

        assertEquals(
            "$INTERNAL_MESSAGE\n",
            fixture.stderrText
        )
    }

    @Test
    fun `reporter should deliver JSON failure in machine mode`() {

        val fixture = Fixture()

        val exitCode = fixture.reporter.report(
            failure = internalFailure(),
            context = machineContext()
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            exitCode
        )

        assertEquals(
            expectedFailureJson(null),
            fixture.stdoutText
        )

        assertEquals("", fixture.stderrText)

        assertFalse(fixture.writer.canWriteResponse)
    }

    @Test
    fun `reporter should preserve trusted request identifier`() {

        val fixture = Fixture()

        val exitCode = fixture.reporter.report(
            failure = internalFailure(),
            context = machineContext(REQUEST_ID)
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            exitCode
        )

        assertEquals(
            expectedFailureJson(REQUEST_ID),
            fixture.stdoutText
        )

        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `reporter should preserve established configuration error`() {

        val fixture = Fixture()

        val failure = ProcessFailure.Recoverable(
            ErrorMapper.invalidConfiguration()
        )

        val exitCode = fixture.reporter.report(
            failure = failure,
            context = machineContext()
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            exitCode
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"code\":\"INVALID_CONFIGURATION\""
            )
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"message\":\"CLI configuration is invalid\""
            )
        )

        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `reporter should preserve established validation error`() {

        val fixture = Fixture()

        val failure = ProcessFailure.Recoverable(
            ErrorMapper.validationFailed()
        )

        val exitCode = fixture.reporter.report(
            failure = failure,
            context = machineContext(REQUEST_ID)
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            exitCode
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"code\":\"VALIDATION_FAILED\""
            )
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"requestId\":\"$REQUEST_ID\""
            )
        )

        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `reporter should not deliver another response after completion`() {

        val fixture = Fixture()

        fixture.writer.write(
            response = failureEnvelope(),
            intendedExit = CliExitCode.INTERNAL_ERROR
        )

        val previousOutput = fixture.stdoutText

        val exitCode = fixture.reporter.report(
            failure = internalFailure(),
            context = machineContext()
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            exitCode
        )

        assertEquals(
            previousOutput,
            fixture.stdoutText
        )

        assertEquals(
            "$INTERNAL_MESSAGE\n",
            fixture.stderrText
        )
    }

    @Test
    fun `reporter should not retry response after partial output`() {

        val partialOutput = ByteArrayOutputStream()

        var writeCalls = 0

        val output = object : OutputStream() {

            override fun write(value: Int) {
                error("Unexpected single-byte write")
            }

            override fun write(
                buffer: ByteArray,
                offset: Int,
                length: Int
            ) {

                writeCalls++

                partialOutput.write(
                    buffer,
                    offset,
                    minOf(length, 5)
                )

                throw IOException(SECRET)
            }
        }

        val fixture = Fixture(
            machineOutput = output
        )

        val firstExit = fixture.writer.write(
            response = failureEnvelope(),
            intendedExit = CliExitCode.INTERNAL_ERROR
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            firstExit
        )

        assertFalse(fixture.writer.canWriteResponse)

        val previousOutput =
            partialOutput.toByteArray().toList()

        val exitCode = fixture.reporter.report(
            failure = internalFailure(),
            context = machineContext()
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            exitCode
        )

        assertEquals(1, writeCalls)

        assertEquals(
            previousOutput,
            partialOutput.toByteArray().toList()
        )

        assertFalse(
            fixture.stderrText.contains(SECRET)
        )
    }

    @Test
    fun `reporter should not retry response after unexpected delivery exception`() {

        val original = IllegalStateException(SECRET)

        var writeCalls = 0

        val output = object : OutputStream() {

            override fun write(value: Int) {

                writeCalls++

                throw original
            }
        }

        val fixture = Fixture(
            machineOutput = output
        )

        val thrown =
            assertFailsWith<IllegalStateException> {

                fixture.writer.write(
                    response = failureEnvelope(),
                    intendedExit = CliExitCode.INTERNAL_ERROR
                )
            }

        assertSame(original, thrown)

        assertFalse(fixture.writer.canWriteResponse)

        val exitCode = fixture.reporter.report(
            failure = internalFailure(),
            context = machineContext()
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            exitCode
        )

        assertEquals(1, writeCalls)

        assertEquals(
            "$INTERNAL_MESSAGE\n",
            fixture.stderrText
        )
    }

    @Test
    fun `reporter should not produce JSON for interruption`() {

        val fixture = Fixture()

        val exitCode = fixture.reporter.report(
            failure = ProcessFailure.Interrupted,
            context = machineContext(REQUEST_ID)
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            exitCode
        )

        assertEquals("", fixture.stdoutText)

        assertEquals(
            "CLI execution was interrupted\n",
            fixture.stderrText
        )

        assertTrue(fixture.writer.canWriteResponse)
    }

    @Test
    fun `reporter should not produce JSON for cancellation`() {

        val fixture = Fixture()

        val exitCode = fixture.reporter.report(
            failure = ProcessFailure.Cancelled,
            context = machineContext(REQUEST_ID)
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            exitCode
        )

        assertEquals("", fixture.stdoutText)

        assertEquals(
            "CLI execution was cancelled\n",
            fixture.stderrText
        )

        assertTrue(fixture.writer.canWriteResponse)
    }

    @Test
    fun `reporter should avoid JSON when thread becomes interrupted`() {

        withInterruptState(true) {

            val fixture = Fixture()

            val exitCode = fixture.reporter.report(
                failure = internalFailure(),
                context = machineContext()
            )

            assertEquals(
                CliExitCode.INTERNAL_ERROR,
                exitCode
            )

            assertEquals("", fixture.stdoutText)

            assertEquals(
                "CLI execution was interrupted\n",
                fixture.stderrText
            )

            assertTrue(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Test
    fun `reporter should preserve exit code when stderr delivery fails`() {

        val output = object : OutputStream() {

            override fun write(value: Int) {
                throw IOException(SECRET)
            }
        }

        val fixture = Fixture(
            diagnosticOutput = output
        )

        val exitCode = fixture.reporter.report(
            failure = internalFailure(),
            context = ProcessExecutionContext()
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            exitCode
        )

        assertEquals("", fixture.stdoutText)
    }

    @Test
    fun `reporter should propagate secondary cancellation unchanged`() {

        val original = CancellationException(SECRET)

        val output = object : OutputStream() {

            override fun write(value: Int) {
                throw original
            }
        }

        val fixture = Fixture(
            diagnosticOutput = output
        )

        val thrown =
            assertFailsWith<CancellationException> {

                fixture.reporter.report(
                    failure = internalFailure(),
                    context = ProcessExecutionContext()
                )
            }

        assertSame(original, thrown)

        assertEquals("", fixture.stdoutText)
    }

    @Test
    fun `reporter should propagate unexpected machine delivery exception`() {

        val original = IllegalStateException(SECRET)

        val output = object : OutputStream() {

            override fun write(value: Int) {
                throw original
            }
        }

        val fixture = Fixture(
            machineOutput = output
        )

        val thrown =
            assertFailsWith<IllegalStateException> {

                fixture.reporter.report(
                    failure = internalFailure(),
                    context = machineContext()
                )
            }

        assertSame(original, thrown)

        assertFalse(fixture.writer.canWriteResponse)

        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `reporter should respect exhausted response preparation budget`() {

        val fixture = Fixture(
            outputWriter = BoundedOutputWriter(
                maxResponseBytes = 1
            )
        )

        val exitCode = fixture.reporter.report(
            failure = internalFailure(),
            context = machineContext()
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            exitCode
        )

        assertEquals("", fixture.stdoutText)

        assertEquals(
            "Failed to prepare a response\n",
            fixture.stderrText
        )

        assertFalse(fixture.writer.canWriteResponse)
    }

    @Test
    fun `reporter should not expose original exception message`() {

        val fixture = Fixture()

        val failure = ProcessFailureClassifier.classify(
            exception = IllegalStateException(SECRET),
            interrupted = false
        )

        val exitCode = fixture.reporter.report(
            failure = failure,
            context = machineContext()
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            exitCode
        )

        assertFalse(
            fixture.stdoutText.contains(SECRET)
        )

        assertFalse(
            fixture.stderrText.contains(SECRET)
        )

        assertEquals(
            expectedFailureJson(null),
            fixture.stdoutText
        )
    }

    private class Fixture(
        private val stdout: ByteArrayOutputStream =
            ByteArrayOutputStream(),

        private val stderr: ByteArrayOutputStream =
            ByteArrayOutputStream(),

        machineOutput: OutputStream = stdout,

        diagnosticOutput: OutputStream = stderr,

        outputWriter: BoundedOutputWriter =
            BoundedOutputWriter()
    ) {

        private val errorReporter = SafeErrorReporter(diagnosticOutput)

        val writer = MachineResponseWriter(
            output = machineOutput,
            errorReporter = errorReporter,
            writer = outputWriter
        )

        val reporter = ProcessErrorReporter(
            responseWriter = writer,
            errorReporter = errorReporter
        )

        val stdoutText: String
            get() = stdout.toString(Charsets.UTF_8)

        val stderrText: String
            get() = stderr.toString(Charsets.UTF_8)
    }

    private fun internalFailure():
            ProcessFailure.Recoverable {

        return ProcessFailure.Recoverable(
            ErrorMapper.internalError()
        )
    }

    private fun failureEnvelope():
            ResponseEnvelope.Failure {

        return ResponseEnvelope.Failure(
            requestId = null,
            error = ErrorMapper.internalError().error,
            diagnostics = emptyList()
        )
    }

    private fun machineContext(
        requestId: String? = null
    ): ProcessExecutionContext {

        return ProcessExecutionContext().apply {

            selectOutputMode(
                ProcessOutputMode.MACHINE
            )

            enterPhase(
                ProcessExecutionPhase.REQUEST_PREPARATION
            )

            requestId?.let(::acceptTrustedRequestId)
        }
    }

    private fun expectedFailureJson(
        requestId: String?
    ): String {

        val encodedId =
            requestId?.let { "\"$it\"" } ?: "null"

        return """{"protocolVersion":1,"requestId":$encodedId,"status":"failure","error":{"stage":"internal","code":"INTERNAL_ERROR","message":"$INTERNAL_MESSAGE"},"diagnostics":[]}""" +
                "\n"
    }

    private fun withInterruptState(
        interrupted: Boolean,
        action: () -> Unit
    ) {

        val previous = Thread.interrupted()

        try {

            if (interrupted) {
                Thread.currentThread().interrupt()
            }

            action()

        } finally {

            Thread.interrupted()

            if (previous) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private companion object {

        const val INTERNAL_MESSAGE =
            "An internal error occurred"

        const val REQUEST_ID =
            "request-001"

        const val SECRET =
            "PRIVATE_PROCESS_FAILURE_001"
    }
}
