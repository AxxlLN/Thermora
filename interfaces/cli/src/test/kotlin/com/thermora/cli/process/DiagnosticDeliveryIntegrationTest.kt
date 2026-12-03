package com.thermora.cli.process

import com.thermora.cli.execution.ProcessExecutionPhase
import com.thermora.cli.diagnostics.SafeErrorReporter
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.protocol.response.ResponseEnvelope
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame

class DiagnosticDeliveryIntegrationTest {

    @Test
    fun `partial stdout cannot cause a second stderr attempt`() {
        val faults = listOf(
            Triple(IOException(PRIVATE), false, ""),
            Triple(CancellationException(PRIVATE), false, "Failed"),
            Triple(InterruptedIOException(PRIVATE), false, "Failed"),
            Triple(InterruptedException(PRIVATE), true, "")
        )
        for ((fault, expectedFlag, expectedStderr) in faults) {
            withCleanInterruptFlag {
                val stdout = RecordingSink(IOException(PRIVATE), prefixBytes = 6)
                val stderr = RecordingSink(fault, prefixBytes = expectedStderr.length)
                val reporter = SafeErrorReporter(stderr)
                val writer = MachineResponseWriter(stdout, reporter)
                val boundary = ProcessExceptionBoundary(ProcessErrorReporter(writer, reporter)) {
                    writer.completedExitCode
                }
                val context = machineContext()
                val result = boundary.execute(context) {
                    writer.write(ResponseEnvelope.Success("trusted-001", "{}"), CliExitCode.SUCCESS)
                }

                assertEquals(CliExitCode.INTERNAL_ERROR, result)
                assertEquals(expectedFlag, Thread.currentThread().isInterrupted)
                assertEquals(ProcessExecutionPhase.RESPONSE_DELIVERY, context.phase)
                assertEquals("trusted-001", context.trustedRequestId)
                assertEquals(SafeErrorReporter.DeliveryState.FAILED, reporter.deliveryState)
                assertFalse(writer.canWriteResponse)
                assertNull(writer.completedExitCode)
                assertSinks(stdout, stderr, expectedStdout = "{\"prot", expectedStderr = expectedStderr)
            }
        }
    }

    @Test
    fun `parse failure cannot append stderr after interrupted or cancelled diagnostic write`() {
        for (fault in listOf(CancellationException(PRIVATE), InterruptedIOException(PRIVATE))) {
            withCleanInterruptFlag {
                val stdout = RecordingSink()
                val stderr = RecordingSink(fault, prefixBytes = 4)
                val process = CliProcess(InputStream.nullInputStream(), stdout, stderr) {
                    error("Unexpected bootstrap")
                }

                assertEquals(CliExitCode.INTERNAL_ERROR, process.execute(arrayOf("unknown-fixture")))
                assertFalse(Thread.currentThread().isInterrupted)
                assertSinks(stdout, stderr, expectedStdout = "", expectedStderr = "UNKN", stdoutWrites = 0)
            }
        }
    }

    @Test
    fun `fatal secondary diagnostic failure escapes unchanged without another write`() {
        val fatal = LinkageError(PRIVATE)
        val wrapper = IOException(PRIVATE).apply { addSuppressed(fatal) }
        for (cause in listOf(fatal, wrapper)) {
            withCleanInterruptFlag {
                val stdout = RecordingSink(IOException(PRIVATE), prefixBytes = 6)
                val stderr = RecordingSink(cause, prefixBytes = 0)
                val reporter = SafeErrorReporter(stderr)
                val writer = MachineResponseWriter(stdout, reporter)
                val boundary = ProcessExceptionBoundary(ProcessErrorReporter(writer, reporter))
                val context = machineContext()
                assertSame(cause, assertFailsWith<Throwable> {
                    boundary.execute(context) {
                        writer.write(ResponseEnvelope.Success("trusted-001", "{}"), CliExitCode.SUCCESS)
                    }
                })
                assertFalse(Thread.currentThread().isInterrupted)
                assertFalse(writer.canWriteResponse)
                assertNull(writer.completedExitCode)
                assertEquals(SafeErrorReporter.DeliveryState.FAILED, reporter.deliveryState)
                assertSinks(stdout, stderr, expectedStdout = "{\"prot", expectedStderr = "")
            }
        }
    }

    @Test
    fun `process should use a new reporter for an independent invocation after dual failure`() {
        withCleanInterruptFlag {
            val stdout = RecordingSink(IOException(PRIVATE), prefixBytes = 6)
            val stderr = RecordingSink(CancellationException(PRIVATE), prefixBytes = 6)
            val process = CliProcess(InputStream.nullInputStream(), stdout, stderr)
            assertEquals(CliExitCode.INTERNAL_ERROR, process.execute(arrayOf("version")))
            assertSinks(stdout, stderr, expectedStdout = "{\"prot", expectedStderr = "Failed")
            assertEquals(CliExitCode.INVALID_REQUEST, process.execute(arrayOf("unknown-fixture")))
            assertEquals(2, stderr.writes)
            assertEquals("FailedUNKNOWN_COMMAND: Unknown command\n", stderr.text)
            assertEquals(1, stdout.writes)
            assertEquals(0, stdout.closes + stderr.closes)
            assertFalse(Thread.currentThread().isInterrupted)
        }
    }

    @Test
    fun `completed diagnostic delivery also disallows a second attempt`() {
        val sink = RecordingSink()
        val reporter = SafeErrorReporter(sink)
        assertEquals(true, reporter.report("Public diagnostic"))
        assertEquals(SafeErrorReporter.DeliveryState.COMPLETED, reporter.deliveryState)
        assertFalse(reporter.report("Unexpected second diagnostic"))
        assertEquals("Public diagnostic\n", sink.text)
        assertEquals(1, sink.writes)
        assertEquals(0, sink.closes)
    }

    private fun machineContext() = ProcessExecutionContext().apply {
        selectOutputMode(ProcessOutputMode.MACHINE)
        enterPhase(ProcessExecutionPhase.REQUEST_PREPARATION)
        acceptTrustedRequestId("trusted-001")
        enterPhase(ProcessExecutionPhase.RESPONSE_DELIVERY)
    }

    private fun assertSinks(
        stdout: RecordingSink,
        stderr: RecordingSink,
        expectedStdout: String,
        expectedStderr: String,
        stdoutWrites: Int = 1
    ) {
        assertEquals(stdoutWrites, stdout.writes)
        assertEquals(1, stderr.writes)
        assertEquals(expectedStdout, stdout.text)
        assertEquals(expectedStderr, stderr.text)
        assertEquals(0, stdout.closes + stderr.closes)
    }

    private inline fun withCleanInterruptFlag(test: () -> Unit) {
        val previous = Thread.interrupted()
        try {
            test()
        } finally {
            Thread.interrupted()
            if (previous) Thread.currentThread().interrupt()
        }
    }

    private class RecordingSink(
        private val firstFailure: Throwable? = null,
        private val prefixBytes: Int = 0
    ) : OutputStream() {
        private val bytes = ByteArrayOutputStream()
        var writes = 0
            private set
        var closes = 0
            private set
        val text: String
            get() = bytes.toString(Charsets.UTF_8)

        override fun write(value: Int) = error("Expected a bulk write")

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            writes++
            if (writes == 1 && firstFailure != null) {
                bytes.write(buffer, offset, minOf(prefixBytes, length))
                throw firstFailure
            }
            bytes.write(buffer, offset, length)
        }

        override fun close() {
            closes++
        }
    }

    private companion object {
        const val PRIVATE = "PRIVATE_FIXTURE"
    }
}
