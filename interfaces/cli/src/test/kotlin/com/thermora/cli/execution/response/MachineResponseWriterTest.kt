package com.thermora.cli.execution.response

import com.thermora.cli.diagnostics.SafeErrorReporter
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.error.ErrorMapper
import com.thermora.cli.protocol.response.ResponseEnvelope
import com.thermora.cli.transport.BoundedOutputWriter
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import java.io.PrintStream
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue
import java.io.UncheckedIOException

class MachineResponseWriterTest {

    // MRW-01

    @Test
    fun `writes complete machine response followed by LF`() {

        val fixture = Fixture()

        assertTrue(fixture.writer.canWriteResponse)

        val result = fixture.writer.write(
            response = success(),
            intendedExit = CliExitCode.SUCCESS
        )

        assertEquals(CliExitCode.SUCCESS, result)

        assertEquals(
            """{"protocolVersion":1,"requestId":null,"status":"success","data":{},"diagnostics":[]}""" +
                    "\n",
            fixture.stdout()
        )

        assertEquals("", fixture.stderr())
        assertFalse(fixture.writer.canWriteResponse)
    }

    // MRW-02

    @Test
    fun `preserves intended exit code after successful delivery`() {

        val failures = listOf(
            ErrorMapper.fromDispatch(
                com.thermora.cli.execution.error.DispatchFailure.MODEL_NOT_FOUND
            ),
            ErrorMapper.fromCalculationFailure(
                com.thermora.foundation.common.result.CalculationResult.Failure(
                    diagnostics = emptyList()
                )
            ),
            ErrorMapper.internalError()
        )

        for (failure in failures) {

            val fixture = Fixture()

            val result = fixture.writer.write(
                response = ResponseEnvelope.Failure(
                    requestId = "request-1",
                    error = failure.error
                ),
                intendedExit = failure.exitCode
            )

            assertEquals(failure.exitCode, result)
            assertEquals("", fixture.stderr())

            assertTrue(
                fixture.stdout().contains(
                    "\"code\":\"${failure.error.code.name}\""
                )
            )

            assertEquals(
                1,
                fixture.stdout().count { it == '\n' }
            )
        }
    }

    // MRW-03

    @Test
    fun `rejects second response after successful delivery`() {

        val fixture = Fixture()

        fixture.writer.write(
            success(),
            CliExitCode.SUCCESS
        )

        val original = fixture.stdout()

        assertFailsWith<IllegalStateException> {

            fixture.writer.write(
                success(),
                CliExitCode.SUCCESS
            )
        }

        assertEquals(original, fixture.stdout())
        assertEquals("", fixture.stderr())
    }

    // MRW-04

    @Test
    fun `delivers fallback when response data is invalid`() {

        val fixture = Fixture()

        val result = fixture.writer.write(
            response = success(data = "not-json"),
            intendedExit = CliExitCode.SUCCESS
        )

        assertEquals(CliExitCode.INTERNAL_ERROR, result)

        assertFallback(
            fixture,
            "OUTPUT_ENCODING_FAILED"
        )
    }

    // MRW-05

    @Test
    fun `delivers fallback when encoded response exceeds limit`() {

        val fixture = Fixture()

        val data =
            """{"value":"${"a".repeat(2 * 1024 * 1024)}"}"""

        val result = fixture.writer.write(
            response = success(data = data),
            intendedExit = CliExitCode.SUCCESS
        )

        assertEquals(CliExitCode.INTERNAL_ERROR, result)

        assertFallback(
            fixture,
            "RESPONSE_TOO_LARGE"
        )
    }

    // MRW-06

    @Test
    fun `delivers fallback after transport preparation failure`() {

        val fixture = Fixture(
            maxResponseBytes = 512
        )

        val data =
            """{"value":"${"a".repeat(1024)}"}"""

        val result = fixture.writer.write(
            response = success(data = data),
            intendedExit = CliExitCode.SUCCESS
        )

        assertEquals(CliExitCode.INTERNAL_ERROR, result)

        assertFallback(
            fixture,
            "RESPONSE_TOO_LARGE"
        )
    }

    // MRW-07

    @Test
    fun `preserves trusted request ID in fallback`() {

        val fixture = Fixture()

        fixture.writer.write(
            response = success(
                requestId = "request-123",
                data = "[]"
            ),
            intendedExit = CliExitCode.SUCCESS
        )

        assertFallback(
            fixture,
            "OUTPUT_ENCODING_FAILED",
            "request-123"
        )
    }

    // MRW-08

    @Test
    fun `fallback does not contain original diagnostics`() {

        val fixture = Fixture()

        val diagnostic = Diagnostic(
            code = "TEST_DIAGNOSTIC",
            message = "ORIGINAL_DIAGNOSTIC_MARKER",
            severity = DiagnosticSeverity.WARNING
        )

        val response = ResponseEnvelope.Success(
            requestId = "request-1",
            data = "[]",
            diagnostics = listOf(diagnostic)
        )

        val result = fixture.writer.write(
            response,
            CliExitCode.SUCCESS
        )

        assertEquals(CliExitCode.INTERNAL_ERROR, result)

        assertFallback(
            fixture,
            "OUTPUT_ENCODING_FAILED",
            "request-1"
        )

        assertFalse(
            fixture.stdout().contains(
                "ORIGINAL_DIAGNOSTIC_MARKER"
            )
        )
    }

    // MRW-09

    @Test
    fun `reports preparation failure when fallback cannot fit`() {

        val fixture = Fixture(
            maxResponseBytes = 1
        )

        val result = fixture.writer.write(
            success(),
            CliExitCode.SUCCESS
        )

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals("", fixture.stdout())

        assertEquals(
            "Failed to prepare a response" +
                    "\n",
            fixture.stderr()
        )

        assertFalse(fixture.writer.canWriteResponse)
    }

    @Test
    fun `reports preparation failure when fallback request ID is invalid`() {

        val fixture = Fixture()

        val result = fixture.writer.write(
            response = success(
                requestId = "invalid request ID"
            ),
            intendedExit = CliExitCode.SUCCESS
        )

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals("", fixture.stdout())

        assertEquals(
            "Failed to prepare a response" +
                    "\n",
            fixture.stderr()
        )

        assertFalse(fixture.writer.canWriteResponse)
    }

    // MRW-10

    @Test
    fun `does not retry after output IOException`() {

        val output = RecordingOutputStream(
            onWrite = {
                throw IOException("PRIVATE_IO_MESSAGE")
            }
        )

        val fixture = Fixture(output = output)

        val result = fixture.writer.write(
            success(),
            CliExitCode.SUCCESS
        )

        assertWriteFailure(fixture, result)

        assertEquals(1, output.writeAttempts)
        assertEquals(0, output.flushAttempts)
        assertEquals("", output.text())

        assertFalse(
            fixture.stderr().contains("PRIVATE_IO_MESSAGE")
        )
    }

    // MRW-11

    @Test
    fun `does not retry after partial output`() {

        val output = RecordingOutputStream(
            onWrite = { bytes ->

                buffer.write(
                    bytes,
                    0,
                    minOf(10, bytes.size)
                )

                throw IOException("Partial write")
            }
        )

        val fixture = Fixture(output = output)

        val result = fixture.writer.write(
            success(),
            CliExitCode.SUCCESS
        )

        assertWriteFailure(fixture, result)

        assertEquals(1, output.writeAttempts)
        assertEquals(10, output.buffer.size())

        val original = output.text()

        assertFailsWith<IllegalStateException> {

            fixture.writer.write(
                success(),
                CliExitCode.SUCCESS
            )
        }

        assertEquals(original, output.text())
        assertEquals(1, output.writeAttempts)
    }

    // MRW-12

    @Test
    fun `does not retry after flush failure`() {

        val output = RecordingOutputStream(
            onFlush = {
                throw IOException("PRIVATE_FLUSH_MESSAGE")
            }
        )

        val fixture = Fixture(output = output)

        val result = fixture.writer.write(
            success(),
            CliExitCode.SUCCESS
        )

        assertWriteFailure(fixture, result)

        assertEquals(1, output.writeAttempts)
        assertEquals(1, output.flushAttempts)

        assertTrue(output.text().endsWith("\n"))

        assertEquals(
            1,
            output.text().count { it == '\n' }
        )
    }

    // MRW-13

    @Test
    fun `detects swallowed PrintStream write failure`() {

        val underlying = RecordingOutputStream(
            onWrite = {
                throw IOException("PRIVATE_PRINT_STREAM_MESSAGE")
            }
        )

        val output = PrintStream(
            underlying,
            false,
            Charsets.UTF_8
        )

        val fixture = Fixture(output = output)

        val result = fixture.writer.write(
            success(),
            CliExitCode.SUCCESS
        )

        assertWriteFailure(fixture, result)

        assertEquals(1, underlying.writeAttempts)
        assertTrue(output.checkError())

        assertFalse(
            fixture.stderr().contains(
                "PRIVATE_PRINT_STREAM_MESSAGE"
            )
        )
    }

    // MRW-14

    @Test
    fun `propagates cancellation without retry`() {

        assertPropagated(
            CancellationException("Cancellation")
        )
    }

    // MRW-15

    @Test
    fun `propagates interruption and restores interrupt flag`() {

        val exception = InterruptedException("Interrupted")

        try {

            assertPropagated(exception)

            assertTrue(
                Thread.currentThread().isInterrupted
            )

        } finally {

            Thread.interrupted()
        }
    }

    @Test
    fun `does not write when thread is already interrupted`() {

        val output = RecordingOutputStream()

        val fixture = Fixture(output = output)

        try {

            Thread.currentThread().interrupt()

            assertFailsWith<InterruptedException> {

                fixture.writer.write(
                    success(),
                    CliExitCode.SUCCESS
                )
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(0, output.writeAttempts)
            assertEquals("", fixture.stderr())
            assertFalse(fixture.writer.canWriteResponse)

        } finally {

            Thread.interrupted()
        }
    }

    // MRW-16

    @Test
    fun `propagates InterruptedIOException without retry`() {

        assertPropagated(
            InterruptedIOException("Interrupted I/O")
        )
    }

    // MRW-17

    @Test
    fun `propagates JVM errors without retry`() {

        assertPropagated(
            AssertionError("JVM error")
        )
    }

    // MRW-18

    @Test
    fun `propagates unexpected exceptions without retry`() {

        assertPropagated(
            IllegalStateException("Unexpected failure")
        )
    }

    // MRW-19

    @Test
    fun `does not close caller owned streams`() {

        val output = RecordingOutputStream()

        val errorOutput = RecordingOutputStream()

        val writer = MachineResponseWriter(
            output = output,
            errorReporter = SafeErrorReporter(PrintStream(
                errorOutput,
                true,
                Charsets.UTF_8
            ))
        )

        val result = writer.write(
            success(),
            CliExitCode.SUCCESS
        )

        assertEquals(CliExitCode.SUCCESS, result)

        assertEquals(0, output.closeAttempts)
        assertEquals(0, errorOutput.closeAttempts)
    }

    // MRW-20

    @Test
    fun `independent writers do not share delivery state`() {

        repeat(100) {

            val fixture = Fixture()

            assertTrue(fixture.writer.canWriteResponse)

            val result = fixture.writer.write(
                success(),
                CliExitCode.SUCCESS
            )

            assertEquals(CliExitCode.SUCCESS, result)
            assertFalse(fixture.writer.canWriteResponse)

            assertEquals(
                1,
                fixture.stdout().count { it == '\n' }
            )
        }
    }

    @Test
    fun `rejects another response after fallback delivery`() {

        val fixture = Fixture()

        fixture.writer.write(
            success(data = "[]"),
            CliExitCode.SUCCESS
        )

        val original = fixture.stdout()

        assertFailsWith<IllegalStateException> {

            fixture.writer.write(
                success(),
                CliExitCode.SUCCESS
            )
        }

        assertEquals(original, fixture.stdout())
    }

    // MRW-21

    @Test
    fun `preserves internal exit when both output streams fail`() {

        val output = RecordingOutputStream(
            onWrite = {
                throw IOException("PRIVATE_STDOUT")
            }
        )

        val errorOutput = RecordingOutputStream(
            onWrite = {
                throw IOException("PRIVATE_STDERR")
            }
        )

        val writer = MachineResponseWriter(
            output = output,
            errorReporter = SafeErrorReporter(errorOutput)
        )

        val result = writer.write(
            success(),
            CliExitCode.SUCCESS
        )

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(1, output.writeAttempts)
        assertEquals(1, errorOutput.writeAttempts)
        assertEquals(0, errorOutput.flushAttempts)
        assertFalse(writer.canWriteResponse)
    }

// MRW-22

    @Test
    fun `handles unchecked stderr IOException`() {

        assertSecondaryFailureHandled(
            UncheckedIOException(
                IOException("PRIVATE_STDERR")
            )
        )
    }

// MRW-23

    @Test
    fun `handles unexpected stderr runtime exception`() {

        assertSecondaryFailureHandled(
            IllegalStateException("PRIVATE_STDERR")
        )
    }

// MRW-24

    @Test
    fun `handles stderr flush failure without retry`() {

        val output = RecordingOutputStream(
            onWrite = {
                throw IOException("PRIVATE_STDOUT")
            }
        )

        val errorOutput = RecordingOutputStream(
            onFlush = {
                throw IOException("PRIVATE_FLUSH")
            }
        )

        val writer = MachineResponseWriter(
            output = output,
            errorReporter = SafeErrorReporter(errorOutput)
        )

        val result = writer.write(
            success(),
            CliExitCode.SUCCESS
        )

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(1, output.writeAttempts)
        assertEquals(1, errorOutput.writeAttempts)
        assertEquals(1, errorOutput.flushAttempts)

        assertEquals(
            "Failed to write response to output stream\n",
            errorOutput.text()
        )

        assertFalse(writer.canWriteResponse)
    }

// MRW-25

    @Test
    fun `does not retry partially written stderr message`() {

        val output = RecordingOutputStream(
            onWrite = {
                throw IOException("PRIVATE_STDOUT")
            }
        )

        val errorOutput = RecordingOutputStream(
            onWrite = { bytes ->

                buffer.write(
                    bytes,
                    0,
                    minOf(5, bytes.size)
                )

                throw IOException("PRIVATE_STDERR")
            }
        )

        val writer = MachineResponseWriter(
            output = output,
            errorReporter = SafeErrorReporter(errorOutput)
        )

        val result = writer.write(
            success(),
            CliExitCode.SUCCESS
        )

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(1, output.writeAttempts)
        assertEquals(1, errorOutput.writeAttempts)
        assertEquals(5, errorOutput.buffer.size())
        assertEquals(0, errorOutput.flushAttempts)
        assertFalse(writer.canWriteResponse)
    }

// MRW-26

    @Test
    fun `handles swallowed stderr PrintStream failure`() {

        val output = RecordingOutputStream(
            onWrite = {
                throw IOException("PRIVATE_STDOUT")
            }
        )

        val underlying = RecordingOutputStream(
            onWrite = {
                throw IOException("PRIVATE_STDERR")
            }
        )

        val errorOutput = PrintStream(
            underlying,
            false,
            Charsets.UTF_8
        )

        val writer = MachineResponseWriter(
            output = output,
            errorReporter = SafeErrorReporter(errorOutput)
        )

        val result = writer.write(
            success(),
            CliExitCode.SUCCESS
        )

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(1, output.writeAttempts)
        assertEquals(1, underlying.writeAttempts)
        assertTrue(errorOutput.checkError())
        assertFalse(writer.canWriteResponse)
    }

// MRW-27

    @Test
    fun `handles stderr failure when fallback cannot fit`() {

        val output = RecordingOutputStream()

        val errorOutput = RecordingOutputStream(
            onWrite = {
                throw IOException("PRIVATE_STDERR")
            }
        )

        val writer = MachineResponseWriter(
            output = output,
            errorReporter = SafeErrorReporter(errorOutput),
            writer = BoundedOutputWriter(
                maxResponseBytes = 1
            )
        )

        val result = writer.write(
            success(),
            CliExitCode.SUCCESS
        )

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(0, output.writeAttempts)
        assertEquals(1, errorOutput.writeAttempts)
        assertFalse(writer.canWriteResponse)
    }

// MRW-28

    @Test
    fun `propagates secondary cancellation without retry`() {

        assertSecondaryFailurePropagated(
            CancellationException("PRIVATE_CANCELLATION")
        )
    }

// MRW-29

    @Test
    fun `propagates secondary interruption and restores flag`() {

        val previous = Thread.interrupted()

        try {

            assertSecondaryFailurePropagated(
                InterruptedException("PRIVATE_INTERRUPTION")
            )

            assertTrue(
                Thread.currentThread().isInterrupted
            )

        } finally {

            Thread.interrupted()

            if (previous) {
                Thread.currentThread().interrupt()
            }
        }
    }

// MRW-30

    @Test
    fun `propagates secondary InterruptedIOException`() {

        assertSecondaryFailurePropagated(
            InterruptedIOException("PRIVATE_INTERRUPTION")
        )
    }

// MRW-31

    @Test
    fun `propagates fatal secondary error`() {

        assertSecondaryFailurePropagated(
            LinkageError("PRIVATE_FATAL_ERROR")
        )
    }

// MRW-32

    @Test
    fun `propagates secondary exception containing fatal error`() {

        val exception = IOException("PRIVATE_STDERR")

        exception.addSuppressed(
            LinkageError("PRIVATE_FATAL_ERROR")
        )

        assertSecondaryFailurePropagated(exception)
    }

    private fun success(
        requestId: String? = null,
        data: String = "{}"
    ): ResponseEnvelope.Success =
        ResponseEnvelope.Success(
            requestId = requestId,
            data = data
        )

    private fun assertFallback(
        fixture: Fixture,
        expectedCode: String,
        requestId: String? = null
    ) {

        val expectedRequestId =
            if (requestId == null) {
                "null"
            } else {
                "\"$requestId\""
            }

        val expectedMessage = when (expectedCode) {

            "OUTPUT_ENCODING_FAILED" ->
                "Response could not be encoded"

            "RESPONSE_TOO_LARGE" ->
                "Response exceeds the UTF-8 byte limit"

            else -> error("Unexpected test error code")
        }

        val expected =
            """{"protocolVersion":1,"requestId":$expectedRequestId,"status":"failure","error":{"stage":"output","code":"$expectedCode","message":"$expectedMessage"},"diagnostics":[]}""" +
                    "\n"

        assertEquals(expected, fixture.stdout())
        assertEquals("", fixture.stderr())
        assertFalse(fixture.writer.canWriteResponse)
    }

    private fun assertWriteFailure(
        fixture: Fixture,
        result: CliExitCode
    ) {

        assertEquals(CliExitCode.INTERNAL_ERROR, result)

        assertEquals(
            "Failed to write response to output stream" +
                    "\n",
            fixture.stderr()
        )

        assertFalse(fixture.writer.canWriteResponse)
    }

    private inline fun <reified T : Throwable> assertPropagated(
        exception: T
    ) {

        val output = RecordingOutputStream(
            onWrite = {
                throw exception
            }
        )

        val fixture = Fixture(output = output)

        val actual = assertFailsWith<T> {

            fixture.writer.write(
                success(),
                CliExitCode.SUCCESS
            )
        }

        assertSame(exception, actual)

        assertEquals(1, output.writeAttempts)
        assertEquals("", fixture.stderr())
        assertFalse(fixture.writer.canWriteResponse)

        assertFailsWith<IllegalStateException> {

            fixture.writer.write(
                success(),
                CliExitCode.SUCCESS
            )
        }

        assertEquals(1, output.writeAttempts)
    }

    private class Fixture(
        val output: OutputStream = ByteArrayOutputStream(),
        maxResponseBytes: Int = 2 * 1024 * 1024
    ) {

        private val errorBuffer =
            ByteArrayOutputStream()

        val writer = MachineResponseWriter(
            output = output,
            errorReporter = SafeErrorReporter(PrintStream(
                errorBuffer,
                true,
                Charsets.UTF_8
            )),
            writer = BoundedOutputWriter(
                maxResponseBytes = maxResponseBytes
            )
        )

        fun stdout(): String =
            when (output) {

                is ByteArrayOutputStream ->
                    output.toString(Charsets.UTF_8)

                is RecordingOutputStream ->
                    output.text()

                else ->
                    error("Unsupported fixture output")
            }

        fun stderr(): String =
            errorBuffer.toString(Charsets.UTF_8)
    }

    private class RecordingOutputStream(
        private val onWrite:
        RecordingOutputStream.(ByteArray) -> Unit = {
            buffer.write(it)
        },
        private val onFlush:
        RecordingOutputStream.() -> Unit = {}
    ) : OutputStream() {

        val buffer = ByteArrayOutputStream()

        var writeAttempts = 0
            private set

        var flushAttempts = 0
            private set

        var closeAttempts = 0
            private set

        override fun write(value: Int) {

            write(
                byteArrayOf(value.toByte()),
                0,
                1
            )
        }

        override fun write(
            bytes: ByteArray,
            offset: Int,
            length: Int
        ) {

            writeAttempts++

            onWrite(
                bytes.copyOfRange(
                    offset,
                    offset + length
                )
            )
        }

        override fun flush() {

            flushAttempts++

            onFlush()
        }

        override fun close() {

            closeAttempts++
        }

        fun text(): String =
            buffer.toString(Charsets.UTF_8)
    }

    private fun assertSecondaryFailureHandled(
        exception: Exception
    ) {

        val output = RecordingOutputStream(
            onWrite = {
                throw IOException("PRIVATE_STDOUT")
            }
        )

        val errorOutput = RecordingOutputStream(
            onWrite = {
                throw exception
            }
        )

        val writer = MachineResponseWriter(
            output = output,
            errorReporter = SafeErrorReporter(errorOutput)
        )

        val result = writer.write(
            success(),
            CliExitCode.SUCCESS
        )

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(1, output.writeAttempts)
        assertEquals(1, errorOutput.writeAttempts)
        assertEquals(0, errorOutput.flushAttempts)
        assertEquals("", errorOutput.text())
        assertEquals(0, output.closeAttempts)
        assertEquals(0, errorOutput.closeAttempts)
        assertFalse(writer.canWriteResponse)

        assertFailsWith<IllegalStateException> {

            writer.write(
                success(),
                CliExitCode.SUCCESS
            )
        }

        assertEquals(1, output.writeAttempts)
        assertEquals(1, errorOutput.writeAttempts)
    }

    private inline fun <reified T : Throwable>
            assertSecondaryFailurePropagated(
        exception: T
    ) {

        val output = RecordingOutputStream(
            onWrite = {
                throw IOException("PRIVATE_STDOUT")
            }
        )

        val errorOutput = RecordingOutputStream(
            onWrite = {
                throw exception
            }
        )

        val writer = MachineResponseWriter(
            output = output,
            errorReporter = SafeErrorReporter(errorOutput)
        )

        val actual = assertFailsWith<T> {

            writer.write(
                success(),
                CliExitCode.SUCCESS
            )
        }

        assertSame(exception, actual)
        assertEquals(1, output.writeAttempts)
        assertEquals(1, errorOutput.writeAttempts)
        assertEquals(0, errorOutput.flushAttempts)
        assertEquals(0, output.closeAttempts)
        assertEquals(0, errorOutput.closeAttempts)
        assertFalse(writer.canWriteResponse)

        assertFailsWith<IllegalStateException> {

            writer.write(
                success(),
                CliExitCode.SUCCESS
            )
        }

        assertEquals(1, output.writeAttempts)
        assertEquals(1, errorOutput.writeAttempts)
    }
}