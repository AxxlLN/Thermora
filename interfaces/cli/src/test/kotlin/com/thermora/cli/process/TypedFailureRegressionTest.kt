package com.thermora.cli.process

import com.thermora.cli.diagnostics.SafeErrorReporter
import com.fasterxml.jackson.core.exc.StreamConstraintsException
import com.thermora.application.ports.snapshot.SnapshotSchema
import com.thermora.cli.bootstrap.CliBootstrap
import com.thermora.cli.command.CommandArguments
import com.thermora.cli.command.SchemaDirection
import com.thermora.cli.command.handler.DescribeModelCommandHandler
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.failure.FailureScope
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.protocol.response.StrictJsonResponseEncoder
import com.thermora.cli.transport.BoundedOutputWriter
import com.thermora.cli.protocol.json.JsonDataBuilder
import com.thermora.cli.schema.SchemaLoadError
import com.thermora.cli.schema.SchemaLoadResult
import com.thermora.cli.schema.SchemaResourceLoader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TypedFailureRegressionTest {
    @Test
    fun `raw stdin preserves fatal graphs and ordinary transport mappings`() {
        forEachFault { fault, flagged, fatal ->
            var reads = 0
            val stdin = object : InputStream() {
                override fun read(): Int {
                    reads++
                    fail(fault, flagged)
                }
                override fun read(bytes: ByteArray, offset: Int, length: Int): Int = read()
                override fun close() = error("stdin is caller owned")
            }
            val stdout = RecordingSink()
            val stderr = RecordingSink()
            val cli = CliProcess(stdin, stdout, stderr)
            if (fatal) {
                assertSame(fault, assertFails { cli.execute(arrayOf("validate")) })
                assertEquals(0, stdout.writes)
                assertEquals(0, stderr.writes)
            } else {
                assertEquals(CliExitCode.INTERNAL_ERROR, cli.execute(arrayOf("validate")))
                assertEquals(if (flagged) 0 else 1, stdout.writes)
                assertEquals(if (flagged) 1 else 0, stderr.writes)
                if (flagged) assertEquals(interruptedMessage, stderr.text)
                else {
                    assertTrue(stdout.text.contains("\"requestId\":null"))
                    assertTrue(stdout.text.contains("\"code\":\"INPUT_READ_FAILED\""))
                }
            }
            assertEquals(1, reads)
            assertFalse((stdout.text + stderr.text).contains(secret))
        }
    }

    @Test
    fun `machine and help write and flush never retry after typed I O faults`() {
        for (command in listOf("version", "help")) {
            val control = RecordingSink()
            assertEquals(CliExitCode.SUCCESS, CliProcess("".byteInputStream(), control, RecordingSink()).execute(arrayOf(command)))
            for (flushFault in listOf(false, true)) {
                forEachFault { fault, flagged, fatal ->
                    val stdout = RecordingSink(fault, flagged, flushFault)
                    val stderr = RecordingSink()
                    val cli = CliProcess("".byteInputStream(), stdout, stderr)
                    if (fatal) assertSame(fault, assertFails { cli.execute(arrayOf(command)) })
                    else assertEquals(CliExitCode.INTERNAL_ERROR, cli.execute(arrayOf(command)))
                    assertEquals(1, stdout.writes)
                    assertEquals(if (flushFault) 1 else 0, stdout.flushes)
                    assertContentEquals(
                        if (flushFault) control.bytes.toByteArray() else control.bytes.toByteArray().copyOf(prefixSize),
                        stdout.bytes.toByteArray()
                    )
                    val expected = when {
                        fatal -> ""
                        flagged -> interruptedMessage
                        command == "version" -> "Failed to write response to output stream\n"
                        else -> ""
                    }
                    assertEquals(expected, stderr.text)
                    assertEquals(if (expected.isEmpty()) 0 else 1, stderr.writes)
                    assertEquals(stderr.writes, stderr.flushes)
                }
            }
        }
    }

    @Test
    fun `schema open read and close preserve fatal graphs and typed resource errors`() {
        for (site in listOf("open", "read", "close")) {
            forEachFault { fault, flagged, fatal ->
                val stream = ResourceStream(
                    onRead = { if (site == "read") fail(fault, flagged) },
                    onClose = { if (site == "close") fail(fault, flagged) }
                )
                var opens = 0
                val loader = SchemaResourceLoader(source = {
                    opens++
                    if (site == "open") fail(fault, flagged)
                    stream
                })
                when {
                    fatal -> assertSame(fault, assertFails { loader.load(schema) })
                    flagged -> assertTrue(assertFails { loader.load(schema) } is InterruptedException)
                    else -> assertEquals(SchemaLoadResult.Failure(SchemaLoadError.RESOURCE_READ_FAILED), loader.load(schema))
                }
                assertEquals(1, opens)
                assertEquals(if (site == "open") 0 else 1, stream.closes)
                assertEquals(if (site == "open") 0 else if (site == "read") 1 else 2, stream.reads)
            }
        }
    }

    @Test
    fun `schema cleanup keeps the actual primary and preserves observed flags`() {
        for (flagged in listOf(false, true)) {
            for (fatalClose in listOf(false, true)) {
                val read = ChangingFatalIo()
                val close = IOException("close")
                if (fatalClose) close.addSuppressed(LinkageError())
                val stream = ResourceStream(
                    onRead = { fail(read, flagged) },
                    onClose = {
                        Thread.interrupted()
                        throw close
                    }
                )
                try {
                    val thrown = assertFails { SchemaResourceLoader(source = { stream }).load(schema) }
                    assertSame(read, thrown)
                    assertContentEquals(arrayOf(close), thrown.suppressed)
                    assertEquals(1, read.reads)
                    assertEquals(1, stream.closes)
                    assertEquals(flagged, Thread.currentThread().isInterrupted)
                } finally {
                    Thread.interrupted()
                }
            }
        }

        // The read failure remains primary when a fatal close completes its graph.
        val ordinaryRead = IOException("read")
        val fatalClose = IOException("close", LinkageError())
        val typed = ResourceStream(onRead = { throw ordinaryRead }, onClose = { throw fatalClose })
        assertSame(ordinaryRead, assertFails { SchemaResourceLoader(source = { typed }).load(schema) })
        assertContentEquals(arrayOf(fatalClose), ordinaryRead.suppressed)
        assertContentEquals(emptyArray(), fatalClose.suppressed)
        assertEquals(1, typed.closes)

        // A thrown read failure is primary. A later fatal suppressed value must survive.
        val interruptedRead = InterruptedIOException("read")
        val close = LinkageError("close")
        val interrupted = ResourceStream(onRead = { throw interruptedRead }, onClose = { throw close })
        assertSame(interruptedRead, assertFails { SchemaResourceLoader(source = { interrupted }).load(schema) })
        assertContentEquals(arrayOf(close), interruptedRead.suppressed)
        assertEquals(1, interrupted.closes)
        assertFalse(Thread.currentThread().isInterrupted)
    }

    @Test
    fun `schema command classifies a provisional read again after cleanup`() {
        for (lateFatal in listOf(false, true)) {
            val failures = FailureScope()
            val stdout = RecordingSink()
            val stderr = RecordingSink()
            val reporter = SafeErrorReporter(stderr, failures)
            val writer = MachineResponseWriter(
                stdout, reporter, StrictJsonResponseEncoder(failures), BoundedOutputWriter(failures = failures)
            )
            val earlier = IOException("existing suppressed")
            val close = IOException("close")
            val read = CountingReadFailure()
            val fatal = LinkageError()
            read.addSuppressed(earlier)
            val stream = ResourceStream(onRead = { throw read }, onClose = {
                if (lateFatal) read.addSuppressed(fatal)
                throw close
            })
            val handler = DescribeModelCommandHandler(
                CliBootstrap.createDefault().bindings, writer, JsonDataBuilder(failures = failures),
                SchemaResourceLoader(source = { stream }, failures = failures)
            )
            val boundary = ProcessExceptionBoundary(ProcessErrorReporter(writer, reporter), failures)
            val execute = {
                boundary.execute(ProcessExecutionContext()) {
                    handler.execute(CommandArguments.DescribeModel("sealed-housing-legacy", SchemaDirection.INPUT))
                }
            }

            if (lateFatal) {
                assertSame(read, assertFails { execute() })
                assertContentEquals(arrayOf(earlier, fatal, close), read.suppressed)
                assertEquals("", stdout.text)
            } else {
                assertEquals(CliExitCode.INTERNAL_ERROR, execute())
                assertContentEquals(arrayOf(earlier, close), read.suppressed)
                assertTrue(stdout.text.contains("\"code\":\"SCHEMA_RESOURCE_UNAVAILABLE\""))
            }
            assertEquals(2, read.reads)
            assertEquals(1, stream.reads)
            assertEquals(1, stream.closes)
            assertEquals(if (lateFatal) 0 else 1, stdout.writes)
            assertEquals(stdout.writes, stdout.flushes)
            assertEquals("", stderr.text)
            assertEquals(0, stderr.writes)
            assertEquals(0, stderr.flushes)
            assertFalse(Thread.currentThread().isInterrupted)
        }
    }

    @Test
    fun `schema cleanup preserves primary across changing causes same identity and interrupt changes`() {
        for (scenario in listOf("direct fatal close", "changing cause", "same object", "flag cleared", "flag set")) {
            val fatal = LinkageError()
            var closed = false
            val read = CountingReadFailure {
                if (scenario == "flag cleared") Thread.interrupted()
                if (closed && scenario == "changing cause") fatal else null
            }
            val close = if (scenario == "same object") read else
                if (scenario == "direct fatal close") fatal else IOException("close")
            val stream = ResourceStream(onRead = {
                if (scenario == "flag cleared") Thread.currentThread().interrupt()
                throw read
            }, onClose = {
                closed = true
                if (scenario == "flag cleared") Thread.interrupted()
                if (scenario == "flag set") Thread.currentThread().interrupt()
                throw close
            })
            try {
                val loader = SchemaResourceLoader(source = { stream })
                val flagged = scenario == "flag cleared" || scenario == "flag set"
                when (scenario) {
                    "direct fatal close", "changing cause" -> assertSame(read, assertFails { loader.load(schema) })
                    "same object" -> assertEquals(SchemaLoadResult.Failure(SchemaLoadError.RESOURCE_READ_FAILED), loader.load(schema))
                    else -> assertTrue(assertFails { loader.load(schema) } is InterruptedException, scenario)
                }
                assertContentEquals(if (close === read) emptyArray() else arrayOf(close), read.suppressed)
                assertEquals(2, read.reads, scenario)
                assertEquals(1, stream.reads, scenario)
                assertEquals(1, stream.closes, scenario)
                assertEquals(flagged, Thread.currentThread().isInterrupted, scenario)
            } finally {
                Thread.interrupted()
            }
        }
    }

    @Test
    fun `schema cleanup propagates a rejected close if the read cannot retain it`() {
        for (flagged in listOf(false, true)) {
            val fatal = LinkageError("close fatal")
            for (scenario in listOf("ordinary", "direct", "cause", "suppressed", "getter exception", "getter error", "same")) {
                val read = UnsuppressibleReadFailure()
                val close = when (scenario) {
                    "direct" -> fatal
                    "cause" -> CountingReadFailure {
                        if (flagged) Thread.interrupted()
                        fatal
                    }
                    "suppressed" -> CountingReadFailure().apply { addSuppressed(fatal) }
                    "getter exception" -> CountingReadFailure { throw IllegalStateException() }
                    "getter error" -> CountingReadFailure { throw fatal }
                    "same" -> read
                    else -> CountingReadFailure()
                }
                checkUnsuppressibleCleanup(read, close, flagged,
                    when (scenario) {
                        "ordinary", "same" -> read
                        "getter error" -> fatal
                        else -> close
                    }
                )
                assertEquals(1, read.reads, scenario)
                if (close is CountingReadFailure) assertEquals(1, close.reads, scenario)
                if (scenario == "suppressed") assertContentEquals(arrayOf(fatal), close.suppressed)
            }
        }
    }

    @Test
    fun `schema cleanup keeps an already rejected read even without suppression`() {
        for (flagged in listOf(false, true)) {
            for (fatalClose in listOf(false, true)) {
                val read = UnsuppressibleReadFailure { if (it == 1) LinkageError("read fatal") else null }
                val close = CountingReadFailure {
                    if (fatalClose) LinkageError("close fatal") else null
                }
                checkUnsuppressibleCleanup(read, close, flagged, read)
                assertEquals(1, read.reads)
                assertEquals(0, close.reads)
            }
        }
    }

    private fun checkUnsuppressibleCleanup(
        read: UnsuppressibleReadFailure,
        close: Throwable,
        flagged: Boolean,
        expected: Throwable
    ) {
        val stream = ResourceStream(onRead = {
            if (flagged) Thread.currentThread().interrupt()
            throw read
        }, onClose = {
            Thread.interrupted()
            throw close
        })
        try {
            assertSame(expected, assertFails { SchemaResourceLoader(source = { stream }).load(schema) })
            assertEquals(flagged, Thread.currentThread().isInterrupted)
            assertContentEquals(emptyArray(), read.suppressed)
            assertEquals(1, stream.reads)
            assertEquals(1, stream.closes)
        } finally {
            Thread.interrupted()
        }
    }

    private class UnsuppressibleReadFailure(
        private val causeAtRead: (Int) -> Throwable? = { null }
    ) : RuntimeException("read", null, false, false) {
        var reads = 0
            private set
        override val cause: Throwable?
            get() = causeAtRead(++reads)
    }

    private class CountingReadFailure(private val causeAtRead: () -> Throwable? = { null }) : IOException("read") {
        var reads = 0
            private set
        override val cause: Throwable?
            get() {
                reads++
                return causeAtRead()
            }
    }

    @Test
    fun `JSON callback conversion retains a fatal Jackson exception by identity`() {
        for (flagged in listOf(false, true)) {
            try {
                val original = StreamConstraintsException(secret).apply { addSuppressed(LinkageError()) }
                assertSame(original, assertFails { JsonDataBuilder().build { fail(original, flagged) } })
                assertEquals(flagged, Thread.currentThread().isInterrupted)
            } finally {
                Thread.interrupted()
            }
        }
    }

    private fun forEachFault(check: (IOException, Boolean, Boolean) -> Unit) {
        for (timeout in listOf(false, true)) {
            for (graph in listOf("ordinary", "cause", "suppressed")) {
                for (flagged in listOf(false, true)) {
                    val fault = if (timeout) SocketTimeoutException(secret) else IOException(secret)
                    when (graph) {
                        "cause" -> fault.initCause(LinkageError())
                        "suppressed" -> fault.addSuppressed(LinkageError())
                    }
                    try {
                        check(fault, flagged, graph != "ordinary")
                        assertEquals(flagged, Thread.currentThread().isInterrupted, "$timeout/$graph/$flagged")
                    } finally {
                        Thread.interrupted()
                    }
                }
            }
        }
    }

    private class ChangingFatalIo : IOException(secret) {
        var reads = 0
        override val cause: Throwable?
            get() = if (++reads == 1) LinkageError() else null
    }

    private class ResourceStream(
        private val onRead: () -> Unit,
        private val onClose: () -> Unit
    ) : ByteArrayInputStream(schemaJson.toByteArray()) {
        var reads = 0
        var closes = 0
        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            reads++
            onRead()
            return super.read(bytes, offset, length)
        }
        override fun close() {
            closes++
            onClose()
        }
    }

    private class RecordingSink(
        private val fault: IOException? = null,
        private val flagged: Boolean = false,
        private val flushFault: Boolean = false
    ) : OutputStream() {
        val bytes = ByteArrayOutputStream()
        var writes = 0
        var flushes = 0
        val text: String get() = bytes.toString(Charsets.UTF_8)
        override fun write(value: Int) = error("expected bulk write")
        override fun write(buffer: ByteArray) {
            writes++
            if (fault != null && !flushFault) {
                bytes.write(buffer, 0, prefixSize)
                fail(fault, flagged)
            }
            bytes.write(buffer)
        }
        override fun flush() {
            flushes++
            if (fault != null && flushFault) fail(fault, flagged)
        }
        override fun close() = error("output is caller owned")
    }

    companion object {
        private val schema = SnapshotSchema("thermora.sealed-housing.legacy.input", 1)
        private const val schemaJson = """{"${'$'}id":"urn:thermora.sealed-housing.legacy.input:1","${'$'}schema":"https://json-schema.org/draft/2020-12/schema"}"""
        private const val secret = "private I/O exception"
        private const val interruptedMessage = "CLI execution was interrupted\n"
        private const val prefixSize = 7

        private fun fail(fault: Exception, flagged: Boolean): Nothing {
            if (flagged) Thread.currentThread().interrupt()
            throw fault
        }
    }
}
