package com.thermora.cli.process

import com.thermora.cli.diagnostics.SafeErrorReporter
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

class SafeErrorReporterTest {

    @Test
    fun `reporter should write public message followed by LF`() {

        val output = ByteArrayOutputStream()

        val reporter = SafeErrorReporter(output)

        assertTrue(reporter.report(MESSAGE))

        assertEquals(
            "$MESSAGE\n",
            output.toString(Charsets.UTF_8)
        )
    }

    @Test
    fun `reporter should encode message using UTF-8`() {

        val output = ByteArrayOutputStream()

        val reporter = SafeErrorReporter(output)

        val message = "Ошибка выполнения"

        assertTrue(reporter.report(message))

        assertEquals(
            "$message\n",
            output.toString(Charsets.UTF_8)
        )
    }

    @Test
    fun `reporter should write and flush output`() {

        val output = RecordingOutputStream()

        val reporter = SafeErrorReporter(output)

        assertTrue(reporter.report(MESSAGE))

        assertEquals(1, output.writeCalls)
        assertEquals(1, output.flushCalls)
        assertEquals(0, output.closeCalls)
    }

    @Test
    fun `reporter should not close output stream`() {

        val output = RecordingOutputStream()

        val reporter = SafeErrorReporter(output)

        reporter.report(MESSAGE)

        assertEquals(0, output.closeCalls)
    }

    @Test
    fun `reporter should return false on IOException`() {

        val output = RecordingOutputStream(
            writeFailure = IOException(SECRET)
        )

        val reporter = SafeErrorReporter(output)

        assertFalse(reporter.report(MESSAGE))

        assertEquals(1, output.writeCalls)
        assertEquals(0, output.flushCalls)
        assertEquals(0, output.closeCalls)
    }

    @Test
    fun `reporter should return false on unchecked IOException`() {

        val output = RecordingOutputStream(
            writeFailure = UncheckedIOException(
                IOException(SECRET)
            )
        )

        val reporter = SafeErrorReporter(output)

        assertFalse(reporter.report(MESSAGE))
    }

    @Test
    fun `reporter should return false on runtime exception`() {

        val output = RecordingOutputStream(
            writeFailure = IllegalStateException(SECRET)
        )

        val reporter = SafeErrorReporter(output)

        assertFalse(reporter.report(MESSAGE))
    }

    @Test
    fun `reporter should return false on socket timeout`() {

        val output = RecordingOutputStream(
            writeFailure = SocketTimeoutException(SECRET)
        )

        val reporter = SafeErrorReporter(output)

        assertFalse(reporter.report(MESSAGE))
    }

    @Test
    fun `reporter should return false on flush failure`() {

        val output = RecordingOutputStream(
            flushFailure = IOException(SECRET)
        )

        val reporter = SafeErrorReporter(output)

        assertFalse(reporter.report(MESSAGE))

        assertEquals(1, output.writeCalls)
        assertEquals(1, output.flushCalls)
        assertEquals(0, output.closeCalls)
    }

    @Test
    fun `reporter should not retry failed write`() {

        val output = RecordingOutputStream(
            writeFailure = IOException(SECRET)
        )

        val reporter = SafeErrorReporter(output)

        assertFalse(reporter.report(MESSAGE))

        assertEquals(1, output.writeCalls)
    }

    @Test
    fun `reporter should not retry partially completed write`() {

        val bytes = ByteArrayOutputStream()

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

                bytes.write(
                    buffer,
                    offset,
                    minOf(length, 5)
                )

                throw IOException(SECRET)
            }
        }

        val reporter = SafeErrorReporter(output)

        assertFalse(reporter.report(MESSAGE))

        assertEquals(1, writeCalls)
        assertEquals(5, bytes.size())
    }

    @Test
    fun `reporter should detect PrintStream error state`() {

        val output = RecordingOutputStream(
            writeFailure = IOException(SECRET)
        )

        val stream = PrintStream(
            output,
            false,
            Charsets.UTF_8
        )

        val reporter = SafeErrorReporter(stream)

        assertFalse(reporter.report(MESSAGE))

        assertTrue(stream.checkError())

        assertEquals(0, output.closeCalls)
    }

    @Test
    fun `reporter should support successful PrintStream delivery`() {

        val output = ByteArrayOutputStream()

        val stream = PrintStream(
            output,
            false,
            Charsets.UTF_8
        )

        val reporter = SafeErrorReporter(stream)

        assertTrue(reporter.report(MESSAGE))

        assertEquals(
            "$MESSAGE\n",
            output.toString(Charsets.UTF_8)
        )
    }

    @Test
    fun `reporter should propagate cancellation unchanged`() {

        val original = CancellationException(SECRET)

        val output = RecordingOutputStream(
            writeFailure = original
        )

        val reporter = SafeErrorReporter(output)

        val thrown =
            assertFailsWith<CancellationException> {

                reporter.report(MESSAGE)
            }

        assertSame(original, thrown)
    }

    @Test
    fun `reporter should restore interruption flag and propagate InterruptedException`() {

        withInterruptState(false) {

            val original = InterruptedException(SECRET)

            val output = RecordingOutputStream(
                writeFailure = original
            )

            val reporter = SafeErrorReporter(output)

            val thrown =
                assertFailsWith<InterruptedException> {

                    reporter.report(MESSAGE)
                }

            assertSame(original, thrown)

            assertTrue(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Test
    fun `reporter should propagate InterruptedIOException without setting flag`() {

        withInterruptState(false) {

            val original = InterruptedIOException(SECRET)

            val output = RecordingOutputStream(
                writeFailure = original
            )

            val reporter = SafeErrorReporter(output)

            val thrown =
                assertFailsWith<InterruptedIOException> {

                    reporter.report(MESSAGE)
                }

            assertSame(original, thrown)

            assertFalse(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Test
    fun `reporter should propagate wrapped interruption`() {

        withInterruptState(false) {

            val original = UncheckedIOException(
                InterruptedIOException(SECRET)
            )

            val output = RecordingOutputStream(
                writeFailure = original
            )

            val reporter = SafeErrorReporter(output)

            val thrown =
                assertFailsWith<UncheckedIOException> {

                    reporter.report(MESSAGE)
                }

            assertSame(original, thrown)

            assertFalse(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Test
    fun `reporter should preserve existing interruption flag`() {

        withInterruptState(true) {

            val output = ByteArrayOutputStream()

            val reporter = SafeErrorReporter(output)

            assertTrue(reporter.report(MESSAGE))

            assertTrue(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Test
    fun `reporter should restore existing flag if stream clears it`() {

        withInterruptState(true) {

            val output = object : OutputStream() {

                override fun write(value: Int) {
                    Thread.interrupted()
                }
            }

            val reporter = SafeErrorReporter(output)

            assertTrue(reporter.report(MESSAGE))

            assertTrue(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Test
    fun `reporter should propagate ordinary failure when thread is interrupted`() {

        withInterruptState(true) {

            val original = IOException(SECRET)

            val output = RecordingOutputStream(
                writeFailure = original
            )

            val reporter = SafeErrorReporter(output)

            val thrown =
                assertFailsWith<IOException> {

                    reporter.report(MESSAGE)
                }

            assertSame(original, thrown)

            assertTrue(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Test
    fun `reporter should propagate original failure when write clears or sets flag`() {
        for (initial in listOf(true, false)) {
            withInterruptState(initial) {
                val original = IOException(SECRET)
                val output = object : OutputStream() {
                    override fun write(value: Int) {
                        if (initial) Thread.interrupted() else Thread.currentThread().interrupt()
                        throw original
                    }
                }

                val thrown = assertFailsWith<IOException> {
                    SafeErrorReporter(output).report(MESSAGE)
                }
                assertSame(original, thrown)
                assertTrue(Thread.currentThread().isInterrupted)
            }
        }
    }

    @Test
    fun `reporter should preserve interruption observed before flush clears flag`() {
        withInterruptState(false) {
            val original = IOException(SECRET)
            val output = object : OutputStream() {
                override fun write(value: Int) = Thread.currentThread().interrupt()

                override fun flush() {
                    Thread.interrupted()
                    throw original
                }
            }
            assertSame(original, assertFailsWith<IOException> {
                SafeErrorReporter(output).report(MESSAGE)
            })
            assertTrue(Thread.currentThread().isInterrupted)
        }
    }

    @Test
    fun `reporter should propagate fatal Error unchanged`() {

        val original = LinkageError(SECRET)

        val output = RecordingOutputStream(
            writeFailure = original
        )

        val reporter = SafeErrorReporter(output)

        val thrown =
            assertFailsWith<LinkageError> {

                reporter.report(MESSAGE)
            }

        assertSame(original, thrown)
    }

    @Test
    fun `reporter should propagate exception containing suppressed Error`() {

        val original = IOException(SECRET)

        original.addSuppressed(
            LinkageError(SECRET)
        )

        val output = RecordingOutputStream(
            writeFailure = original
        )

        val reporter = SafeErrorReporter(output)

        val thrown =
            assertFailsWith<IOException> {

                reporter.report(MESSAGE)
            }

        assertSame(original, thrown)
    }

    @Test
    fun `reporter should not publish secondary exception message`() {

        val output = RecordingOutputStream(
            flushFailure = IOException(SECRET)
        )

        val reporter = SafeErrorReporter(output)

        assertFalse(reporter.report(MESSAGE))

        val text = output.bytes.toString(
            Charsets.UTF_8
        )

        assertEquals("$MESSAGE\n", text)

        assertFalse(text.contains(SECRET))
    }

    private class RecordingOutputStream(
        private val writeFailure: Throwable? = null,
        private val flushFailure: Throwable? = null
    ) : OutputStream() {

        val bytes = ByteArrayOutputStream()

        var writeCalls = 0
            private set

        var flushCalls = 0
            private set

        var closeCalls = 0
            private set

        override fun write(value: Int) {

            writeCalls++

            writeFailure?.let { throw it }

            bytes.write(value)
        }

        override fun write(
            buffer: ByteArray,
            offset: Int,
            length: Int
        ) {

            writeCalls++

            writeFailure?.let { throw it }

            bytes.write(
                buffer,
                offset,
                length
            )
        }

        override fun flush() {

            flushCalls++

            flushFailure?.let { throw it }
        }

        override fun close() {

            closeCalls++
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

        const val MESSAGE =
            "An internal error occurred"

        const val SECRET =
            "PRIVATE_STDERR_FAILURE_001"
    }
}
