package com.thermora.cli.process

import com.thermora.cli.BorrowedOutputStream
import com.thermora.cli.bootstrap.CliBootstrap
import com.thermora.cli.diagnostics.SafeErrorReporter
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.protocol.error.ProtocolError
import com.thermora.cli.protocol.error.ProtocolErrorCode
import com.thermora.cli.protocol.error.ProtocolErrorStage
import com.thermora.cli.protocol.response.ResponseEnvelope
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.io.PrintStream
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class OutputTransportContractTest {
    @Test
    fun `all delivery paths preserve bytes attempt budgets and failure priority`() {
        for (path in Path.entries) {
            val control = Invocation(path)
            assertEquals(path.normalExit, control.execute())
            val complete = control.delivery.bytes.toByteArray()
            assertTrue(complete.size > prefixLength)
            for (fault in Fault.entries) {
                for (site in Site.entries) {
                    for (flagged in listOf(false, true)) {
                        verifyFailure(path, complete, fault, site, flagged)
                    }
                }
            }
        }
    }

    private fun verifyFailure(path: Path, complete: ByteArray, fault: Fault, site: Site, flagged: Boolean) {
        val injected = fault.create()
        val invocation = Invocation(path)
        val label = "$path/$fault/$site/flag=$flagged"
        invocation.delivery.fail(site) {
            if (flagged) Thread.currentThread().interrupt()
            throw injected.original
        }
        try {
            val outcome = fault.outcome(flagged)
            if (outcome == Outcome.FATAL) {
                assertSame(injected.escaping, assertFails(label) { invocation.execute() }, label)
                if (path == Path.RECOVERY_STDOUT || path == Path.RECOVERY_STDERR) {
                    val suppressedPrimary = injected.escaping.suppressed.count { it === invocation.primary }
                    assertEquals(if (injected.escaping is Exception) 1 else 0, suppressedPrimary, label)
                }
            } else {
                val expected = if (path == Path.COMMAND_STDERR && outcome == Outcome.ORDINARY) {
                    CliExitCode.INVALID_REQUEST
                } else {
                    CliExitCode.INTERNAL_ERROR
                }
                assertEquals(expected, invocation.execute(), label)
            }

            val delivered = when (site) {
                Site.BEFORE_BYTES -> byteArrayOf()
                Site.PREFIX -> complete.copyOf(prefixLength)
                Site.FLUSH -> complete
            }
            assertContentEquals(delivered, invocation.delivery.bytes.toByteArray(), label)
            invocation.delivery.assertAttempts(1, if (site == Site.FLUSH) 1 else 0, label)

            val diagnostic = path.additionalDiagnostic(outcome)
            assertContentEquals(diagnostic.toByteArray(), invocation.other.bytes.toByteArray(), label)
            val attempts = if (diagnostic.isEmpty()) 0 else 1
            invocation.other.assertAttempts(attempts, attempts, label)
            assertEquals(flagged || fault == Fault.INTERRUPTED, Thread.currentThread().isInterrupted, label)
            if (injected.original is ChangingCause) assertEquals(1, injected.original.reads, label)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `simultaneous failures keep only the written prefixes and attempt each channel once`() {
        for (fatalDiagnostic in listOf(false, true)) {
            val invocation = Invocation(Path.MACHINE_STDOUT)
            invocation.stdout.fail(Site.PREFIX) { throw IOException("broken pipe") }
            val diagnosticFault = IOException("stderr").apply {
                if (fatalDiagnostic) addSuppressed(LinkageError("fatal secondary"))
            }
            invocation.stderr.fail(Site.PREFIX) { throw diagnosticFault }
            if (fatalDiagnostic) {
                assertSame(diagnosticFault, assertFails { invocation.execute() })
            } else {
                assertEquals(CliExitCode.INTERNAL_ERROR, invocation.execute())
            }

            assertContentEquals("{\"proto".toByteArray(), invocation.stdout.bytes.toByteArray())
            assertContentEquals("Failed ".toByteArray(), invocation.stderr.bytes.toByteArray())
            invocation.stdout.assertAttempts(1, 0)
            invocation.stderr.assertAttempts(1, 0)
        }
    }

    @Test
    fun `a transient write failure is confined to its invocation`() {
        val invocation = Invocation(Path.MACHINE_STDOUT)
        invocation.stdout.fail(Site.BEFORE_BYTES) { throw IOException("transient") }
        assertEquals(CliExitCode.INTERNAL_ERROR, invocation.execute())
        invocation.stdout.assertAttempts(1, 0)
        invocation.stdout.fault = null

        assertEquals(CliExitCode.SUCCESS, invocation.execute())
        val control = Invocation(Path.MACHINE_STDOUT)
        assertEquals(CliExitCode.SUCCESS, control.execute())
        assertContentEquals(control.stdout.bytes.toByteArray(), invocation.stdout.bytes.toByteArray())
        assertContentEquals(writeFailed.toByteArray(), invocation.stderr.bytes.toByteArray())
        invocation.stdout.assertAttempts(2, 1)
        invocation.stderr.assertAttempts(1, 1)
        assertEquals(1, invocation.stdoutOpens)
        assertEquals(1, invocation.stderrOpens)
    }

    @Test
    fun `borrowed streams preserve committed exits under late interruption`() {
        val cases = listOf(
            CliExitCode.SUCCESS to ResponseEnvelope.Success("trusted-1", "{}"),
            CliExitCode.INVALID_REQUEST to ResponseEnvelope.Failure("trusted-1",
                ProtocolError(ProtocolErrorStage.PROTOCOL, ProtocolErrorCode.INVALID_JSON, "Invalid JSON")),
            CliExitCode.CALCULATION_FAILED to ResponseEnvelope.Failure("trusted-1",
                ProtocolError(ProtocolErrorStage.CALCULATION, ProtocolErrorCode.CALCULATION_FAILED, "Calculation failed")),
            CliExitCode.INTERNAL_ERROR to ResponseEnvelope.Failure("trusted-1",
                ProtocolError(ProtocolErrorStage.INTERNAL, ProtocolErrorCode.INTERNAL_ERROR, "Internal error"))
        )
        for ((exit, envelope) in cases) {
            val stdout = RecordingStream()
            val stderr = RecordingStream()
            val reporter = SafeErrorReporter(BorrowedOutputStream { stderr })
            val writer = MachineResponseWriter(BorrowedOutputStream { stdout }, reporter)
            val boundary = ProcessExceptionBoundary(
                ProcessErrorReporter(writer, reporter),
                completedDelivery = { writer.completedExitCode }
            )

            try {
                assertEquals(exit, boundary.execute(ProcessExecutionContext()) {
                    assertEquals(exit, writer.write(envelope, exit))
                    throw InterruptedException("after completion")
                })
                assertEquals(exit, writer.completedExitCode)
                assertFalse(writer.canWriteResponse)
                assertTrue(Thread.currentThread().isInterrupted)
                stdout.assertAttempts(1, 1)
                stderr.assertAttempts(0, 0)
                val json = stdout.bytes.toString(Charsets.UTF_8)
                assertTrue(json.contains("\"requestId\":\"trusted-1\""))
                assertEquals(1, json.count { it == '\n' })
            } finally {
                Thread.interrupted()
            }
        }
    }

    @Test
    fun `a full write and failed flush through a borrowed stream do not commit delivery`() {
        val stdout = RecordingStream()
        val stderr = RecordingStream()
        stdout.fail(Site.FLUSH) { throw IOException("flush failed") }
        val reporter = SafeErrorReporter(BorrowedOutputStream { stderr })
        val writer = MachineResponseWriter(BorrowedOutputStream { stdout }, reporter)

        assertEquals(CliExitCode.INTERNAL_ERROR, writer.write(ResponseEnvelope.Success("trusted-1", "{}"), CliExitCode.SUCCESS))
        assertNull(writer.completedExitCode)
        assertFalse(writer.canWriteResponse)
        assertEquals(SafeErrorReporter.DeliveryState.COMPLETED, reporter.deliveryState)
        stdout.assertAttempts(1, 1)
        stderr.assertAttempts(1, 1)
        assertContentEquals(
            ("""{"protocolVersion":1,"requestId":"trusted-1","status":"success","data":{},"diagnostics":[]}""" + "\n").toByteArray(),
            stdout.bytes.toByteArray()
        )
        assertContentEquals(writeFailed.toByteArray(), stderr.bytes.toByteArray())
    }

    @Test
    fun `injected PrintStream keeps its compatibility error check`() {
        val sink = RecordingStream()
        val stderr = RecordingStream()
        sink.fail(Site.BEFORE_BYTES) { throw IOException("swallowed write") }
        val stream = PrintStream(sink, false, Charsets.UTF_8)
        val process = CliProcess(InputStream.nullInputStream(), stream, stderr)

        assertEquals(CliExitCode.INTERNAL_ERROR, process.execute(arrayOf("version")))
        assertEquals(0, sink.bytes.size())
        sink.assertAttempts(1, 2)
        assertContentEquals(writeFailed.toByteArray(), stderr.bytes.toByteArray())
        stderr.assertAttempts(1, 1)
    }

    @Test
    fun `default process captures System streams at construction`() {
        val originalOut = System.out
        val originalErr = System.err
        val capturedOut = ByteArrayOutputStream()
        val capturedErr = ByteArrayOutputStream()
        val lateOut = ByteArrayOutputStream()
        val lateErr = ByteArrayOutputStream()
        try {
            System.setOut(PrintStream(capturedOut, false, Charsets.UTF_8))
            System.setErr(PrintStream(capturedErr, false, Charsets.UTF_8))
            val process = CliProcess()
            System.setOut(PrintStream(lateOut, false, Charsets.UTF_8))
            System.setErr(PrintStream(lateErr, false, Charsets.UTF_8))

            assertEquals(CliExitCode.SUCCESS, process.execute(arrayOf("version")))
            assertEquals(CliExitCode.INVALID_REQUEST, process.execute(arrayOf("unknown-command")))
        } finally {
            System.setOut(originalOut)
            System.setErr(originalErr)
        }

        val control = Invocation(Path.MACHINE_STDOUT)
        assertEquals(CliExitCode.SUCCESS, control.execute())
        assertContentEquals(control.stdout.bytes.toByteArray(), capturedOut.toByteArray())
        assertContentEquals("UNKNOWN_COMMAND: Unknown command\n".toByteArray(), capturedErr.toByteArray())
        assertEquals(0, lateOut.size())
        assertEquals(0, lateErr.size())
    }

    private enum class Path(val command: String, val normalExit: CliExitCode, val writesStdout: Boolean) {
        MACHINE_STDOUT("version", CliExitCode.SUCCESS, true),
        HELP_STDOUT("help", CliExitCode.SUCCESS, true),
        COMMAND_STDERR("unknown-command", CliExitCode.INVALID_REQUEST, false),
        RECOVERY_STDERR("list-models", CliExitCode.INTERNAL_ERROR, false),
        RECOVERY_STDOUT("list-models", CliExitCode.INTERNAL_ERROR, true);

        fun additionalDiagnostic(outcome: Outcome): String = when {
            outcome == Outcome.FATAL -> ""
            outcome == Outcome.ORDINARY && (this == MACHINE_STDOUT || this == RECOVERY_STDOUT) -> writeFailed
            (this == MACHINE_STDOUT || this == HELP_STDOUT) && outcome == Outcome.INTERRUPTION ->
                "CLI execution was interrupted\n"
            (this == MACHINE_STDOUT || this == HELP_STDOUT) && outcome == Outcome.CANCELLATION ->
                "CLI execution was cancelled\n"
            else -> ""
        }
    }

    private enum class Site { BEFORE_BYTES, PREFIX, FLUSH }
    private enum class Outcome { ORDINARY, INTERRUPTION, CANCELLATION, FATAL }

    private enum class Fault(val unflagged: Outcome) {
        IO(Outcome.ORDINARY),
        TIMEOUT(Outcome.ORDINARY),
        INTERRUPTED_IO(Outcome.INTERRUPTION),
        INTERRUPTED(Outcome.INTERRUPTION),
        CANCEL(Outcome.CANCELLATION),
        FATAL_ERROR(Outcome.FATAL),
        FATAL_CAUSE(Outcome.FATAL),
        FATAL_SUPPRESSED(Outcome.FATAL),
        CHANGING_CAUSE(Outcome.FATAL),
        GETTER_EXCEPTION(Outcome.FATAL),
        GETTER_ERROR(Outcome.FATAL);

        fun outcome(flagged: Boolean): Outcome =
            if (flagged && unflagged != Outcome.FATAL) Outcome.INTERRUPTION else unflagged

        fun create(): Injected {
            val marker = LinkageError("fatal")
            return when (this) {
                IO -> Injected(IOException("closed channel"))
                TIMEOUT -> Injected(SocketTimeoutException("timeout"))
                INTERRUPTED_IO -> Injected(InterruptedIOException("interrupted IO"))
                INTERRUPTED -> Injected(InterruptedException("interrupted"))
                CANCEL -> Injected(CancellationException("cancelled"))
                FATAL_ERROR -> Injected(marker)
                FATAL_CAUSE -> Injected(IOException("fatal cause", marker))
                FATAL_SUPPRESSED -> Injected(IOException("fatal suppressed").apply { addSuppressed(marker) })
                CHANGING_CAUSE -> Injected(ChangingCause { read -> if (read == 1) marker else null })
                GETTER_EXCEPTION -> Injected(ChangingCause { throw IllegalStateException("cause getter") })
                GETTER_ERROR -> Injected(ChangingCause { throw marker }, marker)
            }
        }
    }

    private class Injected(val original: Throwable, val escaping: Throwable = original)

    private class ChangingCause(private val onRead: (Int) -> Throwable?) : IOException("fault") {
        var reads = 0
            private set
        override val cause: Throwable?
            get() = onRead(++reads)
    }

    private class Invocation(private val path: Path) {
        val stdout = RecordingStream()
        val stderr = RecordingStream()
        val delivery = if (path.writesStdout) stdout else stderr
        val other = if (path.writesStdout) stderr else stdout
        val primary = when (path) {
            Path.RECOVERY_STDOUT -> IllegalStateException("primary")
            Path.RECOVERY_STDERR -> CancellationException("primary")
            else -> null
        }
        var stdoutOpens = 0
            private set
        var stderrOpens = 0
            private set
        private val process = CliProcess(
            InputStream.nullInputStream(),
            BorrowedOutputStream {
                stdoutOpens++
                stdout
            },
            BorrowedOutputStream {
                stderrOpens++
                stderr
            }
        ) {
            primary?.let { throw it }
            CliBootstrap.createDefault()
        }

        fun execute(): CliExitCode = process.execute(arrayOf(path.command))
    }

    private class RecordingStream : OutputStream() {
        val bytes = ByteArrayOutputStream()
        var fault: (() -> Unit)? = null
        private var site = Site.BEFORE_BYTES
        private var writes = 0
        private var flushes = 0
        private var closes = 0

        fun fail(site: Site, fault: () -> Unit) {
            this.site = site
            this.fault = fault
        }

        override fun write(value: Int) = error("expected bulk write")

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            writes++
            val failure = fault
            if (failure != null && site != Site.FLUSH) {
                if (site == Site.PREFIX) bytes.write(buffer, offset, minOf(prefixLength, length))
                failure()
            }
            bytes.write(buffer, offset, length)
        }

        override fun flush() {
            flushes++
            if (site == Site.FLUSH) fault?.invoke()
        }

        override fun close() {
            closes++
        }

        fun assertAttempts(writes: Int, flushes: Int, label: String = "") {
            assertEquals(writes, this.writes, "$label writes")
            assertEquals(flushes, this.flushes, "$label flushes")
            assertEquals(0, closes, "$label closes")
        }
    }

    companion object {
        private const val prefixLength = 7
        private const val writeFailed = "Failed to write response to output stream\n"
    }
}
