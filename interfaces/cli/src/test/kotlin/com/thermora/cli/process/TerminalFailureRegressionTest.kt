package com.thermora.cli.process

import com.thermora.cli.execution.ProcessExecutionPhase
import com.thermora.cli.diagnostics.SafeErrorReporter
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.failure.FailureDisposition
import com.thermora.cli.execution.failure.FailureScope
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.protocol.response.ResponseEnvelope
import com.thermora.cli.transport.BoundedOutputWriter
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TerminalFailureRegressionTest {
    @Test
    fun `interrupt first observed inside an ordinary cause getter prevents recovery JSON`() {
        val previouslyInterrupted = Thread.interrupted()
        try {
            val isolated = InterruptingCause(null)
            val decision = FailureScope().decision(isolated)
            assertEquals(FailureDisposition.INTERRUPTED, decision.disposition)
            assertSame(isolated, decision.original)
            assertTrue(decision.observedInterrupted)
            assertEquals(1, isolated.causeReads)
            assertTrue(Thread.interrupted())

            val original = InterruptingCause(null)
            val stdout = FailureSink()
            val stderr = FailureSink()
            val process = CliProcess(byteArrayOf().inputStream(), stdout, stderr) { throw original }

            assertEquals(CliExitCode.INTERNAL_ERROR, process.execute(arrayOf("list-models")))
            assertEquals(1, original.causeReads)
            assertTrue(Thread.currentThread().isInterrupted)
            assertEquals("", stdout.text)
            stdout.assertAttempts(0, 0)
            assertEquals("CLI execution was interrupted\n", stderr.text)
            stderr.assertAttempts(1, 1)
        } finally {
            Thread.interrupted()
            if (previouslyInterrupted) Thread.currentThread().interrupt()
        }
    }

    @Test
    fun `fatal cause takes precedence over an interrupt first observed inside its getter`() {
        val previouslyInterrupted = Thread.interrupted()
        try {
            val original = InterruptingCause(LinkageError("private fatal cause"))
            val stdout = FailureSink()
            val stderr = FailureSink()
            val process = CliProcess(byteArrayOf().inputStream(), stdout, stderr) { throw original }

            assertSame(original, assertFails { process.execute(arrayOf("list-models")) })
            assertEquals(1, original.causeReads)
            assertTrue(Thread.currentThread().isInterrupted)
            assertEquals("", stdout.text)
            stdout.assertAttempts(0, 0)
            assertEquals("", stderr.text)
            stderr.assertAttempts(0, 0)
        } finally {
            Thread.interrupted()
            if (previouslyInterrupted) Thread.currentThread().interrupt()
        }
    }

    private class InterruptingCause(private val causeResult: Throwable?) : IOException("private failure") {
        var causeReads = 0
            private set

        override val cause: Throwable?
            get() {
                causeReads++
                Thread.currentThread().interrupt()
                return causeResult
            }
    }

    @Test
    fun `primary stderr rejection uses a single getter read and preserves the written prefix`() {
        for (kind in GetterKind.entries) {
            for (flagged in listOf(false, true)) {
                val fatal = LinkageError("private fatal")
                val original = GetterFailure(kind, fatal)
                val stdout = FailureSink()
                val stderr = FailureSink(writeFault = {
                    if (flagged) Thread.currentThread().interrupt()
                    throw original
                })
                val cli = CliProcess("".byteInputStream(), stdout, stderr)
                try {
                    assertSame(if (kind == GetterKind.THROWS_ERROR) fatal else original, assertFails {
                        cli.execute(arrayOf("invalid-command"))
                    })
                    assertEquals(1, original.getterReads)
                    assertEquals(flagged, Thread.currentThread().isInterrupted)
                    stdout.assertAttempts(0, 0)
                    stderr.assertAttempts(1, 0)
                    assertEquals("UNKNO", stderr.text)
                } finally {
                    Thread.interrupted()
                }
            }
        }
    }

    @Test
    fun `secondary rejection preserves primary once during recovery JSON`() {
        for (alreadySuppressed in listOf(false, true)) {
            for (flushFault in listOf(false, true)) {
                val primary = IllegalArgumentException("private primary")
                val secondary = GetterFailure(GetterKind.CHANGES, LinkageError())
                if (alreadySuppressed) secondary.addSuppressed(primary)
                val fail: () -> Nothing = { throw secondary }
                val stdout = if (flushFault) FailureSink(flushFault = fail) else FailureSink(writeFault = fail)
                val stderr = FailureSink()
                val boundary = boundary(stdout, stderr)

                assertSame(secondary, assertFails { boundary.execute(machineContext()) { throw primary } })
                assertEquals(1, secondary.getterReads)
                assertFalse(Thread.currentThread().isInterrupted)
                assertContentEquals(arrayOf(primary), secondary.suppressed)
                stdout.assertAttempts(1, if (flushFault) 1 else 0)
                stderr.assertAttempts(0, 0)
                if (flushFault) {
                    assertTrue(stdout.text.contains("\"requestId\":\"trusted-fatal-case\""))
                    assertTrue(stdout.text.contains("\"code\":\"INTERNAL_ERROR\""))
                    assertTrue(stdout.text.endsWith("\n"))
                    assertFalse(stdout.text.contains("private primary"))
                } else {
                    assertEquals("{\"pro", stdout.text)
                }
            }
        }
    }

    @Test
    fun `typed rejection is not traversed again during nested failure reporting`() {
        val primary = IllegalStateException("private bootstrap failure")
        val secondary = ChangingIo()
        val stdout = FailureSink(writeFault = { throw secondary })
        val stderr = FailureSink()
        val process = CliProcess("".byteInputStream(), stdout, stderr) { throw primary }

        assertSame(secondary, assertFails { process.execute(arrayOf("list-models")) })
        assertEquals(1, secondary.getterReads)
        assertFalse(Thread.currentThread().isInterrupted)
        assertContentEquals(arrayOf(primary), secondary.suppressed)
        stdout.assertAttempts(1, 0)
        stderr.assertAttempts(0, 0)
        assertEquals("{\"pro", stdout.text)
    }

    @Test
    fun `a different fatal secondary from stderr survives after partial or fully written stdout`() {
        for (flushFault in listOf(false, true)) {
            val stdoutFault = IOException("private stdout")
            val stdout = if (flushFault) FailureSink(flushFault = { throw stdoutFault })
            else FailureSink(writeFault = { throw stdoutFault })
            val secondary = GetterFailure(GetterKind.CHANGES, LinkageError())
            val stderr = FailureSink(writeFault = { throw secondary })
            val cli = CliProcess("".byteInputStream(), stdout, stderr)
            assertSame(secondary, assertFails { cli.execute(arrayOf("version")) })
            assertEquals(1, secondary.getterReads)
            assertFalse(Thread.currentThread().isInterrupted)
            stdout.assertAttempts(1, if (flushFault) 1 else 0)
            stderr.assertAttempts(1, 0)
            if (flushFault) {
                assertTrue(stdout.text.endsWith("\n"))
                assertTrue(stdout.text.contains("\"status\":\"success\""))
            } else assertEquals("{\"pro", stdout.text)
            assertEquals("Faile", stderr.text)
        }
    }

    @Test
    fun `ordinary secondary cancellation and interruption consume only one diagnostic attempt`() {
        for (fault in listOf(IOException(), CancellationException(), InterruptedIOException(), InterruptedException())) {
            val out = FailureSink()
            val err = FailureSink(writeFault = { throw fault })
            try {
                val expected = if (fault.javaClass == IOException::class.java) CliExitCode.INVALID_REQUEST
                else CliExitCode.INTERNAL_ERROR
                assertEquals(expected, CliProcess("".byteInputStream(), out, err).execute(arrayOf("bad")))
                assertEquals(fault is InterruptedException, Thread.currentThread().isInterrupted)
                out.assertAttempts(0, 0)
                err.assertAttempts(1, 0)
                assertEquals("UNKNO", err.text)
            } finally {
                Thread.interrupted()
            }
        }
    }

    @Test
    fun `an identical exception object is classified afresh on the next invocation`() {
        val rejected = GetterFailure(GetterKind.CHANGES, LinkageError())
        val stdout = FailureSink()
        val stderr = FailureSink(writeFault = { throw rejected })
        val cli = CliProcess("".byteInputStream(), stdout, stderr)
        assertSame(rejected, assertFails { cli.execute(arrayOf("bad")) })
        assertEquals(CliExitCode.INVALID_REQUEST, cli.execute(arrayOf("bad")))
        assertEquals(2, rejected.getterReads)
        stdout.assertAttempts(0, 0)
        stderr.assertAttempts(2, 0)
        assertEquals("UNKNOUNKNO", stderr.text)
    }

    @Test
    fun `fatal rejection propagates instead of using a committed delivery code`() {
        val fatal = GetterFailure(GetterKind.CHANGES, LinkageError())
        val out = FailureSink()
        val err = FailureSink()
        val failures = FailureScope()
        val reporter = SafeErrorReporter(err, failures)
        val writer = MachineResponseWriter(out, reporter)
        val boundary = ProcessExceptionBoundary(
            ProcessErrorReporter(writer, reporter), failures, { writer.completedExitCode }
        )
        assertSame(fatal, assertFails {
            boundary.execute(machineContext()) {
                writer.write(ResponseEnvelope.Success("trusted-fatal-case", "{}"), CliExitCode.SUCCESS)
                throw fatal
            }
        })
        assertEquals(1, fatal.getterReads)
        assertEquals(CliExitCode.SUCCESS, writer.completedExitCode)
        out.assertAttempts(1, 1)
        assertEquals("{\"protocolVersion\":1,\"requestId\":\"trusted-fatal-case\",\"status\":\"success\",\"data\":{},\"diagnostics\":[]}\n", out.text)
        err.assertAttempts(0, 0)
    }

    @Test
    fun `classified recovery can be reconsidered after a mutation to the throwable graph`() {
        val failures = FailureScope()
        val primary = IOException()
        failures.requireRecoveryAllowed(primary)
        val secondary = GetterFailure(GetterKind.CHANGES, LinkageError())
        assertSame(secondary, assertFails { failures.requireRecoveryAllowed(secondary) })
        primary.addSuppressed(LinkageError())
        assertSame(primary, assertFails { failures.requireRecoveryAllowed(primary) })
        assertSame(secondary, assertFails { failures.requireRecoveryAllowed(secondary) })
        assertEquals(1, secondary.getterReads)
    }

    private fun boundary(
        stdout: OutputStream,
        stderr: OutputStream,
        completed: () -> CliExitCode? = { null }
    ): ProcessExceptionBoundary {
        val failures = FailureScope()
        val reporter = SafeErrorReporter(stderr, failures)
        val writer = MachineResponseWriter(stdout, reporter, writer = BoundedOutputWriter(failures = failures))
        return ProcessExceptionBoundary(ProcessErrorReporter(writer, reporter), failures, completed)
    }

    private fun machineContext() = ProcessExecutionContext().apply {
        selectOutputMode(ProcessOutputMode.MACHINE)
        enterPhase(ProcessExecutionPhase.REQUEST_PREPARATION)
        acceptTrustedRequestId("trusted-fatal-case")
    }

    private enum class GetterKind { CHANGES, STABLE, THROWS_EXCEPTION, THROWS_ERROR }

    private class GetterFailure(private val kind: GetterKind, private val fatal: Error) : IOException("private diagnostics") {
        var getterReads = 0

        override val cause: Throwable?
            get() {
                getterReads++
                Thread.interrupted()
                return when (kind) {
                    GetterKind.CHANGES -> if (getterReads == 1) fatal else null
                    GetterKind.STABLE -> fatal
                    GetterKind.THROWS_EXCEPTION -> throw IllegalStateException()
                    GetterKind.THROWS_ERROR -> throw fatal
                }
            }
    }

    private class ChangingIo : IOException("private diagnostics") {
        var getterReads = 0
        override val cause: Throwable?
            get() = if (++getterReads == 1) LinkageError() else null
    }

    private class FailureSink(
        private val writeFault: (() -> Unit)? = null,
        private val flushFault: (() -> Unit)? = null
    ) : OutputStream() {
        private val bytes = ByteArrayOutputStream()
        private var writes = 0
        private var flushes = 0
        val text: String get() = bytes.toString(Charsets.UTF_8)

        override fun write(value: Int) = error("expected bulk write")

        override fun write(buffer: ByteArray) {
            writes++
            if (writeFault != null) {
                bytes.write(buffer, 0, 5)
                writeFault.invoke()
            } else {
                bytes.write(buffer)
            }
        }

        override fun flush() {
            flushes++
            flushFault?.invoke()
        }

        override fun close() = error("stream is caller owned")

        fun assertAttempts(writes: Int, flushes: Int) {
            assertEquals(writes, this.writes)
            assertEquals(flushes, this.flushes)
        }
    }
}
