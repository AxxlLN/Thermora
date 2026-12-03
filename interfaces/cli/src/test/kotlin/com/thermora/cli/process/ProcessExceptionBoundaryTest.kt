package com.thermora.cli.process

import com.thermora.cli.execution.ProcessExecutionPhase
import com.thermora.cli.diagnostics.SafeErrorReporter
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.response.MachineResponseWriter
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import java.io.PrintStream
import java.io.UncheckedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import com.thermora.cli.protocol.response.ResponseEnvelope
import com.thermora.cli.command.CommandArguments
import com.thermora.cli.command.handler.HelpCommandHandler
import com.thermora.cli.protocol.error.ProtocolError
import com.thermora.cli.protocol.error.ProtocolErrorCode
import com.thermora.cli.protocol.error.ProtocolErrorStage
import kotlin.test.assertNull

class ProcessExceptionBoundaryTest {

    @Test
    fun `boundary should handle late interruption without committed delivery`() {
        withInterruptState(false) {
            val fixture = Fixture()
            val result = fixture.boundary.execute(machineContext()) {
                Thread.currentThread().interrupt()
                CliExitCode.SUCCESS
            }
            assertEquals(CliExitCode.INTERNAL_ERROR, result)
            assertNull(fixture.writer.completedExitCode)
            assertEquals("", fixture.stdoutText)
            assertEquals("CLI execution was interrupted\n", fixture.stderrText)
            assertTrue(Thread.currentThread().isInterrupted)
        }
    }

    @Test
    fun `boundary should retain all committed wire exit codes under late interruption`() {
        val success = ResponseEnvelope.Success(REQUEST_ID, "{}")
        val cases = listOf(
            CliExitCode.SUCCESS to success,
            CliExitCode.INVALID_REQUEST to ResponseEnvelope.Failure(REQUEST_ID,
                ProtocolError(ProtocolErrorStage.PROTOCOL, ProtocolErrorCode.INVALID_JSON, "Invalid JSON")),
            CliExitCode.CALCULATION_FAILED to ResponseEnvelope.Failure(REQUEST_ID,
                ProtocolError(ProtocolErrorStage.CALCULATION, ProtocolErrorCode.CALCULATION_FAILED, "Calculation failed")),
            CliExitCode.INTERNAL_ERROR to ResponseEnvelope.Failure(REQUEST_ID,
                ProtocolError(ProtocolErrorStage.INTERNAL, ProtocolErrorCode.INTERNAL_ERROR, "Internal error"))
        )
        for ((exit, envelope) in cases) {
            for (throwInterruption in listOf(false, true)) {
                withInterruptState(false) {
                    val fixture = Fixture()
                    val result = fixture.boundary.execute(machineContext(REQUEST_ID)) {
                        assertEquals(exit, fixture.writer.write(envelope, exit))
                        if (throwInterruption) throw InterruptedException(SECRET)
                        Thread.currentThread().interrupt()
                        exit
                    }
                    assertEquals(exit, result)
                    assertEquals(exit, fixture.writer.completedExitCode)
                    assertFalse(fixture.writer.canWriteResponse)
                    assertTrue(Thread.currentThread().isInterrupted)
                    assertEquals("", fixture.stderrText)
                    assertEquals(1, fixture.stdoutText.count { it == '\n' })
                    assertTrue(fixture.stdoutText.startsWith(
                        """{"protocolVersion":1,"requestId":"$REQUEST_ID","status":"""
                    ))
                    if (envelope is ResponseEnvelope.Failure) {
                        assertTrue(fixture.stdoutText.contains(""""code":"${envelope.error.code}""""))
                    } else {
                        assertTrue(fixture.stdoutText.contains(""""status":"success""""))
                    }
                }
            }
        }
    }

    @Test
    fun `boundary should treat interrupt at flush as uncommitted even with all bytes written`() {
        withInterruptState(false) {
            val stdout = object : ByteArrayOutputStream() {
                override fun flush() {
                    Thread.currentThread().interrupt()
                }
            }
            val fixture = Fixture(stdout = stdout)
            val result = fixture.boundary.execute(machineContext(REQUEST_ID)) {
                fixture.writer.write(ResponseEnvelope.Success(REQUEST_ID, "{}"), CliExitCode.SUCCESS)
            }
            assertEquals(CliExitCode.INTERNAL_ERROR, result)
            assertEquals(
                """{"protocolVersion":1,"requestId":"$REQUEST_ID","status":"success","data":{},"diagnostics":[]}""" + "\n",
                fixture.stdoutText
            )
            assertEquals("CLI execution was interrupted\n", fixture.stderrText)
            assertNull(fixture.writer.completedExitCode)
            assertFalse(fixture.writer.canWriteResponse)
            assertTrue(Thread.currentThread().isInterrupted)
        }
    }

    @Test
    fun `boundary should honor help completion when flag is set after text delivery`() {
        withInterruptState(false) {
            val stdout = ByteArrayOutputStream()
            val stderr = ByteArrayOutputStream()
            val help = HelpCommandHandler(stdout)
            val reporter = SafeErrorReporter(stderr)
            val writer = MachineResponseWriter(stdout, reporter)
            val boundary = ProcessExceptionBoundary(
                ProcessErrorReporter(writer, reporter),
                completedDelivery = { help.completedExitCode }
            )
            val context = ProcessExecutionContext().apply { selectOutputMode(ProcessOutputMode.HUMAN) }
            val result = boundary.execute(context) {
                val exit = help.execute(CommandArguments.Help)
                Thread.currentThread().interrupt()
                exit
            }
            assertEquals(CliExitCode.SUCCESS, result)
            assertEquals(result, help.completedExitCode)
            assertNull(writer.completedExitCode)
            assertTrue(stdout.toString(Charsets.UTF_8).startsWith("Thermora CLI"))
            assertEquals(0, stderr.size())
            assertTrue(Thread.currentThread().isInterrupted)
        }
    }

    @Test
    fun `boundary should preserve normal exit codes`() {

        CliExitCode.entries.forEach { expected ->

            val fixture = Fixture()

            val actual = fixture.boundary.execute(
                context = ProcessExecutionContext()
            ) {
                expected
            }

            assertEquals(expected, actual)
            assertEquals("", fixture.stdoutText)
            assertEquals("", fixture.stderrText)
        }
    }

    @Test
    fun `boundary should execute operation exactly once`() {

        val fixture = Fixture()

        var calls = 0

        val result = fixture.boundary.execute(
            context = ProcessExecutionContext()
        ) {

            calls++

            CliExitCode.SUCCESS
        }

        assertEquals(CliExitCode.SUCCESS, result)
        assertEquals(1, calls)
    }

    @Test
    fun `boundary should report unexpected exception through stderr`() {

        val fixture = Fixture()

        val result = fixture.boundary.execute(
            context = ProcessExecutionContext()
        ) {
            throw IllegalStateException(SECRET)
        }

        assertEquals(CliExitCode.INTERNAL_ERROR, result)

        assertEquals("", fixture.stdoutText)

        assertEquals(
            "An internal error occurred\n",
            fixture.stderrText
        )
    }

    @Test
    fun `boundary should report unexpected exception through JSON`() {

        val fixture = Fixture()

        val result = fixture.boundary.execute(
            context = machineContext()
        ) {
            throw NullPointerException(SECRET)
        }

        assertEquals(CliExitCode.INTERNAL_ERROR, result)

        assertTrue(
            fixture.stdoutText.contains(
                "\"code\":\"INTERNAL_ERROR\""
            )
        )

        assertEquals("", fixture.stderrText)

        assertFalse(
            fixture.stdoutText.contains(SECRET)
        )
    }

    @Test
    fun `boundary should preserve trusted request identifier`() {

        val fixture = Fixture()

        val result = fixture.boundary.execute(
            context = machineContext(REQUEST_ID)
        ) {
            throw IllegalStateException(SECRET)
        }

        assertEquals(CliExitCode.INTERNAL_ERROR, result)

        assertTrue(
            fixture.stdoutText.contains(
                "\"requestId\":\"$REQUEST_ID\""
            )
        )

        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `boundary should not classify arbitrary argument exception as invalid request`() {

        val fixture = Fixture()

        val result = fixture.boundary.execute(
            context = machineContext()
        ) {
            throw IllegalArgumentException(SECRET)
        }

        assertEquals(CliExitCode.INTERNAL_ERROR, result)

        assertTrue(
            fixture.stdoutText.contains(
                "\"code\":\"INTERNAL_ERROR\""
            )
        )
    }

    @Test
    fun `boundary should handle security exception`() {

        val fixture = Fixture()

        val result = fixture.boundary.execute(
            context = ProcessExecutionContext()
        ) {
            throw SecurityException(SECRET)
        }

        assertEquals(CliExitCode.INTERNAL_ERROR, result)

        assertFalse(
            fixture.stderrText.contains(SECRET)
        )
    }

    @Test
    fun `boundary should handle unchecked IOException`() {

        val fixture = Fixture()

        val result = fixture.boundary.execute(
            context = machineContext()
        ) {
            throw UncheckedIOException(
                IOException(SECRET)
            )
        }

        assertEquals(CliExitCode.INTERNAL_ERROR, result)

        assertTrue(
            fixture.stdoutText.contains(
                "\"code\":\"INTERNAL_ERROR\""
            )
        )
    }

    @Test
    fun `boundary should not execute pre-interrupted operation`() {

        withInterruptState(true) {

            val fixture = Fixture()

            var calls = 0

            val result = fixture.boundary.execute(
                context = machineContext()
            ) {

                calls++

                CliExitCode.SUCCESS
            }

            assertEquals(CliExitCode.INTERNAL_ERROR, result)
            assertEquals(0, calls)
            assertEquals("", fixture.stdoutText)

            assertTrue(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Test
    fun `boundary should restore flag after InterruptedException`() {

        withInterruptState(false) {

            val fixture = Fixture()

            val result = fixture.boundary.execute(
                context = machineContext()
            ) {
                throw InterruptedException(SECRET)
            }

            assertEquals(CliExitCode.INTERNAL_ERROR, result)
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
    fun `boundary should handle InterruptedIOException`() {

        withInterruptState(false) {

            val fixture = Fixture()

            val result = fixture.boundary.execute(
                context = machineContext()
            ) {
                throw InterruptedIOException(SECRET)
            }

            assertEquals(CliExitCode.INTERNAL_ERROR, result)
            assertEquals("", fixture.stdoutText)

            assertEquals("CLI execution was interrupted\n", fixture.stderrText)
            assertFalse(Thread.currentThread().isInterrupted)
        }
    }

    @Test
    fun `boundary should handle wrapped interruption`() {

        withInterruptState(false) {

            val fixture = Fixture()

            val result = fixture.boundary.execute(
                context = machineContext()
            ) {
                throw UncheckedIOException(
                    InterruptedIOException(SECRET)
                )
            }

            assertEquals(CliExitCode.INTERNAL_ERROR, result)
            assertEquals("", fixture.stdoutText)

            assertEquals("CLI execution was interrupted\n", fixture.stderrText)
            assertFalse(Thread.currentThread().isInterrupted)
        }
    }

    @Test
    fun `boundary should separate exception classification from interrupt flag`() {
        val cases = listOf(
            Triple(InterruptedException(SECRET), "interrupted", true),
            Triple(InterruptedIOException(SECRET), "interrupted", false),
            Triple(UncheckedIOException(InterruptedIOException(SECRET)), "interrupted", false),
            Triple(SocketTimeoutException(SECRET), null, false),
            Triple(UncheckedIOException(SocketTimeoutException(SECRET)), null, false),
            Triple(CancellationException(SECRET), "cancelled", false),
            Triple(IllegalStateException(SECRET), null, false)
        )

        for ((exception, outcome, restoresFlag) in cases) {
            for (incomingFlag in listOf(false, true)) {
                withInterruptState(false) {
                    val fixture = Fixture()
                    val exit = fixture.boundary.execute(machineContext(REQUEST_ID)) {
                        if (incomingFlag) Thread.currentThread().interrupt()
                        throw exception
                    }
                    val expected = if (incomingFlag) "interrupted" else outcome
                    val label = "${exception.javaClass.simpleName}, flag=$incomingFlag"
                    assertEquals(CliExitCode.INTERNAL_ERROR, exit, label)
                    assertEquals(incomingFlag || restoresFlag, Thread.currentThread().isInterrupted, label)
                    if (expected == null) {
                        assertEquals("", fixture.stderrText, label)
                        assertEquals(
                            """{"protocolVersion":1,"requestId":"$REQUEST_ID","status":"failure","error":{"stage":"internal","code":"INTERNAL_ERROR","message":"An internal error occurred"},"diagnostics":[]}""" + "\n",
                            fixture.stdoutText,
                            label
                        )
                    } else {
                        assertEquals("", fixture.stdoutText, label)
                        assertEquals("CLI execution was $expected\n", fixture.stderrText, label)
                    }
                }
            }
        }
    }

    @Test
    fun `boundary should not treat socket timeout as interruption`() {

        withInterruptState(false) {

            val fixture = Fixture()

            val result = fixture.boundary.execute(
                context = machineContext()
            ) {
                throw SocketTimeoutException(SECRET)
            }

            assertEquals(CliExitCode.INTERNAL_ERROR, result)

            assertTrue(
                fixture.stdoutText.contains(
                    "\"code\":\"INTERNAL_ERROR\""
                )
            )

            assertFalse(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Test
    fun `boundary should handle cancellation without JSON`() {

        withInterruptState(false) {

            val fixture = Fixture()

            val result = fixture.boundary.execute(
                context = machineContext()
            ) {
                throw CancellationException(SECRET)
            }

            assertEquals(CliExitCode.INTERNAL_ERROR, result)
            assertEquals("", fixture.stdoutText)

            assertEquals(
                "CLI execution was cancelled\n",
                fixture.stderrText
            )

            assertFalse(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Test
    fun `boundary should prioritize interruption over ordinary exception`() {

        withInterruptState(false) {

            val fixture = Fixture()

            val result = fixture.boundary.execute(
                context = machineContext()
            ) {

                Thread.currentThread().interrupt()

                throw IllegalStateException(SECRET)
            }

            assertEquals(CliExitCode.INTERNAL_ERROR, result)
            assertEquals("", fixture.stdoutText)

            assertTrue(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Suppress("DEPRECATION")
    @Test
    fun `boundary should propagate JVM errors unchanged`() {

        val errors = listOf(
            LinkageError(SECRET),
            OutOfMemoryError(SECRET),
            StackOverflowError(SECRET),
            AssertionError(SECRET),
            ThreadDeath()
        )

        errors.forEach { original ->

            val fixture = Fixture()

            val thrown = assertFailsWith<Error> {

                fixture.boundary.execute(
                    context = machineContext()
                ) {
                    throw original
                }
            }

            assertSame(original, thrown)
            assertEquals("", fixture.stdoutText)
            assertEquals("", fixture.stderrText)
        }
    }

    @Test
    fun `boundary should propagate exception containing suppressed Error`() {

        val fixture = Fixture()

        val original = IllegalStateException(SECRET)

        original.addSuppressed(
            LinkageError(SECRET)
        )

        val thrown =
            assertFailsWith<IllegalStateException> {

                fixture.boundary.execute(
                    context = machineContext()
                ) {
                    throw original
                }
            }

        assertSame(original, thrown)
        assertEquals("", fixture.stdoutText)
        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `boundary should terminate when stderr delivery fails`() {

        val output = FailingOutputStream(
            IOException(SECRET)
        )

        val fixture = Fixture(
            diagnosticOutput = output
        )

        val result = fixture.boundary.execute(
            context = ProcessExecutionContext()
        ) {
            throw IllegalStateException(SECRET)
        }

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(1, output.writeCalls)
        assertEquals("", fixture.stdoutText)
    }

    @Test
    fun `boundary should not retry unexpected machine delivery failure`() {

        val output = FailingOutputStream(
            IllegalStateException(SECRET)
        )

        val fixture = Fixture(
            machineOutput = output
        )

        val result = fixture.boundary.execute(
            context = machineContext()
        ) {
            throw IllegalStateException(SECRET)
        }

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(1, output.writeCalls)

        assertFalse(
            fixture.writer.canWriteResponse
        )
    }

    @Test
    fun `boundary should handle secondary cancellation without retry`() {

        val output = FailingOutputStream(
            CancellationException(SECRET)
        )

        val fixture = Fixture(
            diagnosticOutput = output
        )

        val result = fixture.boundary.execute(
            context = ProcessExecutionContext()
        ) {
            throw IllegalStateException(SECRET)
        }

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(1, output.writeCalls)
        assertEquals("", fixture.stdoutText)
    }

    @Test
    fun `boundary should preserve secondary interruption`() {

        withInterruptState(false) {

            val output = FailingOutputStream(
                InterruptedException(SECRET)
            )

            val fixture = Fixture(
                diagnosticOutput = output
            )

            val result = fixture.boundary.execute(
                context = ProcessExecutionContext()
            ) {
                throw IllegalStateException(SECRET)
            }

            assertEquals(CliExitCode.INTERNAL_ERROR, result)
            assertEquals(1, output.writeCalls)

            assertTrue(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Test
    fun `boundary should propagate fatal secondary error`() {

        val original = LinkageError(SECRET)

        val output = FailingOutputStream(original)

        val fixture = Fixture(
            diagnosticOutput = output
        )

        val thrown = assertFailsWith<LinkageError> {

            fixture.boundary.execute(
                context = ProcessExecutionContext()
            ) {
                throw IllegalStateException(SECRET)
            }
        }

        assertSame(original, thrown)
        assertEquals(1, output.writeCalls)
    }

    @Test
    fun `boundary should preserve primary failure when secondary exception contains Error`() {

        val primary = IllegalStateException(SECRET)

        val secondary = IOException(SECRET)

        val fatal = LinkageError(SECRET)

        secondary.addSuppressed(fatal)

        val output = FailingOutputStream(secondary)

        val fixture = Fixture(
            diagnosticOutput = output
        )

        val thrown = assertFailsWith<IOException> {

            fixture.boundary.execute(
                context = ProcessExecutionContext()
            ) {
                throw primary
            }
        }

        assertSame(secondary, thrown)

        assertTrue(
            thrown.suppressed.any { it === fatal }
        )

        assertTrue(
            thrown.suppressed.any { it === primary }
        )

        assertEquals(1, output.writeCalls)
    }

    @Test
    fun `boundary should not expose exception graph messages`() {

        val fixture = Fixture()

        val original = IllegalStateException(
            SECRET,
            IOException("PRIVATE_CAUSE")
        )

        original.addSuppressed(
            IOException("PRIVATE_SUPPRESSED")
        )

        val result = fixture.boundary.execute(
            context = machineContext()
        ) {
            throw original
        }

        assertEquals(CliExitCode.INTERNAL_ERROR, result)

        val output =
            fixture.stdoutText + fixture.stderrText

        assertFalse(output.contains(SECRET))
        assertFalse(output.contains("PRIVATE_CAUSE"))
        assertFalse(output.contains("PRIVATE_SUPPRESSED"))
    }

    @Test
    fun `boundary should preserve exit when stdout and stderr fail`() {

        val output = FailingOutputStream(
            IOException("PRIVATE_STDOUT")
        )

        val errorOutput = FailingOutputStream(
            IOException("PRIVATE_STDERR")
        )

        val fixture = Fixture(
            machineOutput = output,
            diagnosticOutput = errorOutput
        )

        val result = fixture.boundary.execute(
            context = machineContext()
        ) {

            fixture.writer.write(
                response = ResponseEnvelope.Success(
                    requestId = REQUEST_ID,
                    data = "{}"
                ),
                intendedExit = CliExitCode.SUCCESS
            )
        }

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(1, output.writeCalls)
        assertEquals(1, errorOutput.writeCalls)
        assertFalse(fixture.writer.canWriteResponse)
    }

    @Test
    fun `boundary should not repeat ordinary secondary reporting failure`() {

        val output = FailingOutputStream(
            IOException("PRIVATE_STDOUT")
        )

        val errorOutput = FailingOutputStream(
            IllegalStateException("PRIVATE_STDERR")
        )

        val fixture = Fixture(
            machineOutput = output,
            diagnosticOutput = errorOutput
        )

        val result = fixture.boundary.execute(
            context = machineContext()
        ) {

            fixture.writer.write(
                response = ResponseEnvelope.Success(
                    requestId = REQUEST_ID,
                    data = "{}"
                ),
                intendedExit = CliExitCode.SUCCESS
            )
        }

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(1, output.writeCalls)
        assertEquals(1, errorOutput.writeCalls)
        assertFalse(fixture.writer.canWriteResponse)
    }

    @Test
    fun `boundary should propagate fatal writer reporting failure`() {

        val fatal = LinkageError("PRIVATE_FATAL_ERROR")

        val output = FailingOutputStream(
            IOException("PRIVATE_STDOUT")
        )

        val errorOutput = FailingOutputStream(fatal)

        val fixture = Fixture(
            machineOutput = output,
            diagnosticOutput = errorOutput
        )

        val actual = assertFailsWith<LinkageError> {

            fixture.boundary.execute(
                context = machineContext()
            ) {

                fixture.writer.write(
                    response = ResponseEnvelope.Success(
                        requestId = REQUEST_ID,
                        data = "{}"
                    ),
                    intendedExit = CliExitCode.SUCCESS
                )
            }
        }

        assertSame(fatal, actual)
        assertEquals(1, output.writeCalls)
        assertEquals(1, errorOutput.writeCalls)
        assertFalse(fixture.writer.canWriteResponse)
    }

    private class Fixture(
        private val stdout: ByteArrayOutputStream =
            ByteArrayOutputStream(),

        private val stderr: ByteArrayOutputStream =
            ByteArrayOutputStream(),

        machineOutput: OutputStream = stdout,

        diagnosticOutput: OutputStream = stderr
    ) {

        private val errorReporter = SafeErrorReporter(diagnosticOutput)

        val writer = MachineResponseWriter(
            output = machineOutput,
            errorReporter = errorReporter
        )

        private val reporter = ProcessErrorReporter(
            responseWriter = writer,
            errorReporter = errorReporter
        )

        val boundary = ProcessExceptionBoundary(
            errorReporter = reporter,
            completedDelivery = { writer.completedExitCode }
        )

        val stdoutText: String
            get() = stdout.toString(Charsets.UTF_8)

        val stderrText: String
            get() = stderr.toString(Charsets.UTF_8)
    }

    private class FailingOutputStream(
        private val failure: Throwable
    ) : OutputStream() {

        var writeCalls = 0
            private set

        override fun write(value: Int) {

            writeCalls++

            throw failure
        }

        override fun write(
            buffer: ByteArray,
            offset: Int,
            length: Int
        ) {

            writeCalls++

            throw failure
        }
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

        const val SECRET =
            "PRIVATE_BOUNDARY_EXCEPTION_001"

        const val REQUEST_ID =
            "request-001"
    }
}
