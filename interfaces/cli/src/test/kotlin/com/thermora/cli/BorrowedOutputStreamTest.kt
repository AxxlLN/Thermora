package com.thermora.cli

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class BorrowedOutputStreamTest {
    @Test
    fun `opens once on the first write and never closes the borrowed delegate`() {
        val sink = RecordingStream()
        var opens = 0
        val stream = BorrowedOutputStream {
            opens++
            sink
        }

        stream.flush()
        stream.close()
        assertEquals(0, opens)
        assertEquals(0, sink.flushes)

        stream.write(0x41)
        stream.flush()
        stream.close()
        stream.write(0x42)
        stream.flush()
        assertEquals(1, opens)
        assertEquals(listOf(0x41, 0x42), sink.singleWrites)
        assertEquals(2, sink.flushes)
        assertEquals(0, sink.closes)
        assertContentEquals("AB".toByteArray(), sink.bytes.toByteArray())
    }

    @Test
    fun `delegates bulk writes with the original buffer and bounds`() {
        val sink = RecordingStream()
        val stream = BorrowedOutputStream { sink }
        val bytes = byteArrayOf(11, 22, 33, 44)

        stream.write(bytes, 1, 2)
        stream.write(bytes)

        assertEquals(emptyList(), sink.singleWrites)
        assertEquals(listOf(1 to 2, 0 to 4), sink.bounds)
        assertSame(bytes, sink.buffers[0])
        assertSame(bytes, sink.buffers[1])
        assertContentEquals(byteArrayOf(22, 33, 11, 22, 33, 44), sink.bytes.toByteArray())
        assertEquals(0, sink.flushes)
    }

    @Test
    fun `a failed open is visible and does not initialize the delegate`() {
        val failure = IOException("open")
        val sink = RecordingStream()
        var opens = 0
        val stream = BorrowedOutputStream {
            if (++opens == 1) throw failure
            sink
        }

        assertSame(failure, assertFailsWith<IOException> { stream.write(1) })
        stream.flush()
        assertEquals(1, opens)
        assertEquals(0, sink.flushes)

        stream.write(2)
        stream.flush()
        assertEquals(2, opens)
        assertEquals(listOf(2), sink.singleWrites)
        assertEquals(1, sink.flushes)
    }

    @Test
    fun `write and flush failures preserve the throwable and do not poison later operations`() {
        val writeFailure = IOException("write", LinkageError("cause"))
        val flushFailure = IOException("flush").apply { addSuppressed(LinkageError("suppressed")) }
        val sink = RecordingStream()
        val stream = BorrowedOutputStream { sink }
        sink.writeFailure = writeFailure

        assertSame(writeFailure, assertFailsWith<IOException> { stream.write(byteArrayOf(1)) })
        assertEquals(0, sink.flushes)

        sink.writeFailure = null
        stream.write(byteArrayOf(2))
        sink.flushFailure = flushFailure
        assertSame(flushFailure, assertFailsWith<IOException> { stream.flush() })
        sink.flushFailure = null

        stream.write(3)
        stream.flush()
        assertContentEquals(byteArrayOf(2, 3), sink.bytes.toByteArray())
        assertEquals(2, sink.flushes)
    }

    private class RecordingStream : OutputStream() {
        val bytes = ByteArrayOutputStream()
        val singleWrites = mutableListOf<Int>()
        val bounds = mutableListOf<Pair<Int, Int>>()
        val buffers = mutableListOf<ByteArray>()
        var flushes = 0
        var closes = 0
        var writeFailure: IOException? = null
        var flushFailure: IOException? = null

        override fun write(value: Int) {
            singleWrites.add(value)
            bytes.write(value)
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            bounds.add(offset to length)
            buffers.add(bytes)
            writeFailure?.let { throw it }
            this.bytes.write(bytes, offset, length)
        }

        override fun flush() {
            flushes++
            flushFailure?.let { throw it }
        }

        override fun close() {
            closes++
        }
    }
}
