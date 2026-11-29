package com.thermora.cli.schema

import com.thermora.application.ports.snapshot.SnapshotSchema
import com.thermora.cli.binding.DefaultModelBindings
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SchemaResourceLoaderLifecycleTest {

    companion object {

        private val SCHEMA = SnapshotSchema(
            id = "thermora.sealed-housing.legacy.input",
            version = 1
        )

        private const val VALID_JSON =
            """{"${'$'}schema":"https://json-schema.org/draft/2020-12/schema","${'$'}id":"urn:thermora.sealed-housing.legacy.input:1","type":"object"}"""
    }

    // Resource ownership

    @Test
    fun `closes resource after successful loading`() {

        val stream = TrackingInputStream()

        assertIs<SchemaLoadResult.Success>(
            loaderFor(stream).load(SCHEMA)
        )

        assertEquals(1, stream.closeCalls)
    }

    @Test
    fun `closes resource after invalid JSON`() {

        val stream = TrackingInputStream(
            bytes = "{".toByteArray(Charsets.UTF_8)
        )

        assertFailure(
            SchemaLoadError.INVALID_SCHEMA_JSON,
            loaderFor(stream).load(SCHEMA)
        )

        assertEquals(1, stream.closeCalls)
    }

    @Test
    fun `closes resource after invalid UTF8`() {

        val stream = TrackingInputStream(
            bytes = byteArrayOf(
                0xC3.toByte(),
                0x28.toByte()
            )
        )

        assertFailure(
            SchemaLoadError.INVALID_RESOURCE_ENCODING,
            loaderFor(stream).load(SCHEMA)
        )

        assertEquals(1, stream.closeCalls)
    }

    @Test
    fun `closes resource after size limit exceeded`() {

        val stream = TrackingInputStream()

        assertFailure(
            SchemaLoadError.RESOURCE_TOO_LARGE,
            loaderFor(
                stream = stream,
                maxBytes = 1
            ).load(SCHEMA)
        )

        assertEquals(1, stream.closeCalls)
    }

    @Test
    fun `closes resource after schema identity mismatch`() {

        val stream = TrackingInputStream(
            bytes = VALID_JSON.replace(
                "legacy.input:1",
                "legacy.input:2"
            ).toByteArray(Charsets.UTF_8)
        )

        assertFailure(
            SchemaLoadError.SCHEMA_ID_MISMATCH,
            loaderFor(stream).load(SCHEMA)
        )

        assertEquals(1, stream.closeCalls)
    }

    // IOException handling

    @Test
    fun `maps resource opening IOException to read failure`() {

        val loader = SchemaResourceLoader(
            source = SchemaResourceSource {

                throw IOException(
                    "PRIVATE_RESOURCE_PATH"
                )
            }
        )

        assertFailure(
            SchemaLoadError.RESOURCE_READ_FAILED,
            loader.load(SCHEMA)
        )
    }

    @Test
    fun `maps resource reading IOException to read failure`() {

        val stream = TrackingInputStream(
            readFailure = IOException(
                "PRIVATE_READ_FAILURE"
            )
        )

        assertFailure(
            SchemaLoadError.RESOURCE_READ_FAILED,
            loaderFor(stream).load(SCHEMA)
        )

        assertEquals(1, stream.closeCalls)
    }

    @Test
    fun `maps resource closing IOException to read failure`() {

        val stream = TrackingInputStream(
            closeFailure = IOException(
                "PRIVATE_CLOSE_FAILURE"
            )
        )

        assertFailure(
            SchemaLoadError.RESOURCE_READ_FAILED,
            loaderFor(stream).load(SCHEMA)
        )

        assertEquals(1, stream.closeCalls)
    }

    @Test
    fun `handles simultaneous read and close IOException`() {

        val stream = TrackingInputStream(
            readFailure = IOException("READ_FAILURE"),
            closeFailure = IOException("CLOSE_FAILURE")
        )

        assertFailure(
            SchemaLoadError.RESOURCE_READ_FAILED,
            loaderFor(stream).load(SCHEMA)
        )

        assertEquals(1, stream.closeCalls)
    }

    // Socket timeout handling

    @Test
    fun `maps resource opening timeout to read failure`() {

        val loader = SchemaResourceLoader(
            source = SchemaResourceSource {

                throw SocketTimeoutException(
                    "PRIVATE_TIMEOUT"
                )
            }
        )

        assertFailure(
            SchemaLoadError.RESOURCE_READ_FAILED,
            loader.load(SCHEMA)
        )
    }

    @Test
    fun `maps resource reading timeout to read failure`() {

        val stream = TrackingInputStream(
            readFailure = SocketTimeoutException()
        )

        assertFailure(
            SchemaLoadError.RESOURCE_READ_FAILED,
            loaderFor(stream).load(SCHEMA)
        )

        assertEquals(1, stream.closeCalls)
    }

    @Test
    fun `maps resource closing timeout to read failure`() {

        val stream = TrackingInputStream(
            closeFailure = SocketTimeoutException()
        )

        assertFailure(
            SchemaLoadError.RESOURCE_READ_FAILED,
            loaderFor(stream).load(SCHEMA)
        )

        assertEquals(1, stream.closeCalls)
    }

    // InterruptedIOException propagation

    @Test
    fun `propagates opening InterruptedIOException unchanged`() {

        val expected = InterruptedIOException(
            "OPEN_INTERRUPTED"
        )

        val loader = SchemaResourceLoader(
            source = SchemaResourceSource {
                throw expected
            }
        )

        val actual =
            assertFailsWith<InterruptedIOException> {

                loader.load(SCHEMA)
            }

        assertSame(expected, actual)
    }

    @Test
    fun `propagates reading InterruptedIOException unchanged`() {

        val expected = InterruptedIOException(
            "READ_INTERRUPTED"
        )

        val stream = TrackingInputStream(
            readFailure = expected
        )

        val actual =
            assertFailsWith<InterruptedIOException> {

                loaderFor(stream).load(SCHEMA)
            }

        assertSame(expected, actual)
        assertEquals(1, stream.closeCalls)
    }

    @Test
    fun `propagates closing InterruptedIOException unchanged`() {

        val expected = InterruptedIOException(
            "CLOSE_INTERRUPTED"
        )

        val stream = TrackingInputStream(
            closeFailure = expected
        )

        val actual =
            assertFailsWith<InterruptedIOException> {

                loaderFor(stream).load(SCHEMA)
            }

        assertSame(expected, actual)
        assertEquals(1, stream.closeCalls)
    }

    // InterruptedException handling

    @Test
    fun `does not open resource when thread is interrupted`() {

        var calls = 0

        val loader = SchemaResourceLoader(
            source = SchemaResourceSource {

                calls++

                error("Source must not be called")
            }
        )

        try {

            Thread.currentThread().interrupt()

            assertFailsWith<InterruptedException> {

                loader.load(SCHEMA)
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(0, calls)

        } finally {

            Thread.interrupted()
        }
    }

    @Test
    fun `restores interrupt flag after opening InterruptedException`() {

        val expected = InterruptedException(
            "OPEN_INTERRUPTED"
        )

        val loader = SchemaResourceLoader(
            source = SchemaResourceSource {
                throw expected
            }
        )

        try {

            val actual =
                assertFailsWith<InterruptedException> {

                    loader.load(SCHEMA)
                }

            assertSame(expected, actual)

            assertTrue(
                Thread.currentThread().isInterrupted
            )

        } finally {

            Thread.interrupted()
        }
    }

    @Test
    fun `restores interrupt flag after reading InterruptedException`() {

        val expected = InterruptedException(
            "READ_INTERRUPTED"
        )

        val stream = TrackingInputStream(
            readFailure = expected
        )

        try {

            val actual =
                assertFailsWith<InterruptedException> {

                    loaderFor(stream).load(SCHEMA)
                }

            assertSame(expected, actual)

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, stream.closeCalls)

        } finally {

            Thread.interrupted()
        }
    }

    @Test
    fun `restores interrupt flag after closing InterruptedException`() {

        val expected = InterruptedException(
            "CLOSE_INTERRUPTED"
        )

        val stream = TrackingInputStream(
            closeFailure = expected
        )

        try {

            val actual =
                assertFailsWith<InterruptedException> {

                    loaderFor(stream).load(SCHEMA)
                }

            assertSame(expected, actual)

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, stream.closeCalls)

        } finally {

            Thread.interrupted()
        }
    }

    @Test
    fun `closes resource when source interrupts thread before returning stream`() {

        val stream = TrackingInputStream()

        val loader = SchemaResourceLoader(
            source = SchemaResourceSource {

                Thread.currentThread().interrupt()

                stream
            }
        )

        try {

            assertFailsWith<InterruptedException> {

                loader.load(SCHEMA)
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(0, stream.readCalls)
            assertEquals(1, stream.closeCalls)

        } finally {

            Thread.interrupted()
        }
    }

    // Cancellation propagation

    @Test
    fun `propagates opening cancellation unchanged`() {

        val expected = CancellationException(
            "OPEN_CANCELLED"
        )

        val loader = SchemaResourceLoader(
            source = SchemaResourceSource {
                throw expected
            }
        )

        val actual =
            assertFailsWith<CancellationException> {

                loader.load(SCHEMA)
            }

        assertSame(expected, actual)
    }

    @Test
    fun `propagates reading cancellation unchanged`() {

        val expected = CancellationException(
            "READ_CANCELLED"
        )

        val stream = TrackingInputStream(
            readFailure = expected
        )

        val actual =
            assertFailsWith<CancellationException> {

                loaderFor(stream).load(SCHEMA)
            }

        assertSame(expected, actual)
        assertEquals(1, stream.closeCalls)
    }

    @Test
    fun `propagates closing cancellation unchanged`() {

        val expected = CancellationException(
            "CLOSE_CANCELLED"
        )

        val stream = TrackingInputStream(
            closeFailure = expected
        )

        val actual =
            assertFailsWith<CancellationException> {

                loaderFor(stream).load(SCHEMA)
            }

        assertSame(expected, actual)
        assertEquals(1, stream.closeCalls)
    }

    // Unexpected exception propagation

    @Test
    fun `does not convert unexpected runtime exception to resource failure`() {

        val expected = IllegalStateException(
            "UNEXPECTED_FAILURE"
        )

        val stream = TrackingInputStream(
            readFailure = expected
        )

        val actual =
            assertFailsWith<IllegalStateException> {

                loaderFor(stream).load(SCHEMA)
            }

        assertSame(expected, actual)
        assertEquals(1, stream.closeCalls)
    }

    @Test
    fun `propagates JVM Error unchanged`() {

        val expected = AssertionError(
            "UNEXPECTED_ERROR"
        )

        val stream = TrackingInputStream(
            readFailure = expected
        )

        val actual =
            assertFailsWith<AssertionError> {

                loaderFor(stream).load(SCHEMA)
            }

        assertSame(expected, actual)
        assertEquals(1, stream.closeCalls)
    }

    @Test
    fun `preserves primary exception when resource closing also fails`() {

        val expected = CancellationException(
            "READ_CANCELLED"
        )

        val closeFailure = IOException(
            "CLOSE_FAILED"
        )

        val stream = TrackingInputStream(
            readFailure = expected,
            closeFailure = closeFailure
        )

        val actual =
            assertFailsWith<CancellationException> {

                loaderFor(stream).load(SCHEMA)
            }

        assertSame(expected, actual)

        assertEquals(1, actual.suppressed.size)

        assertSame(
            closeFailure,
            actual.suppressed.single()
        )

        assertEquals(1, stream.closeCalls)
    }

    // Stream behavior

    @Test
    fun `supports resource stream returning zero from bulk read`() {

        val delegate = ByteArrayInputStream(
            VALID_JSON.toByteArray(Charsets.UTF_8)
        )

        var zeroReturned = false

        val stream = object : InputStream() {

            override fun read(): Int =
                delegate.read()

            override fun read(
                bytes: ByteArray,
                offset: Int,
                length: Int
            ): Int {

                if (!zeroReturned) {

                    zeroReturned = true

                    return 0
                }

                return delegate.read(
                    bytes,
                    offset,
                    length
                )
            }

            override fun close() {

                delegate.close()
            }
        }

        val result = assertIs<SchemaLoadResult.Success>(
            loaderFor(stream).load(SCHEMA)
        )

        assertTrue(zeroReturned)
        assertEquals(VALID_JSON, result.json)
    }

    @Test
    fun `opens fresh resource on every load`() {

        val streams =
            mutableListOf<TrackingInputStream>()

        val loader = SchemaResourceLoader(
            source = SchemaResourceSource {

                TrackingInputStream().also {

                    streams.add(it)
                }
            }
        )

        repeat(10) {

            val result =
                assertIs<SchemaLoadResult.Success>(
                    loader.load(SCHEMA)
                )

            assertEquals(
                VALID_JSON,
                result.json
            )
        }

        assertEquals(10, streams.size)
        assertEquals(10, streams.toSet().size)

        assertTrue(
            streams.all { it.closeCalls == 1 }
        )
    }

    @Test
    fun `does not cache failed resource loading`() {

        var calls = 0

        val loader = SchemaResourceLoader(
            source = SchemaResourceSource {

                calls++

                if (calls == 1) {

                    null

                } else {

                    TrackingInputStream()
                }
            }
        )

        assertFailure(
            SchemaLoadError.RESOURCE_NOT_FOUND,
            loader.load(SCHEMA)
        )

        assertIs<SchemaLoadResult.Success>(
            loader.load(SCHEMA)
        )

        assertEquals(2, calls)
    }

    // Concurrent loading

    @Test
    fun `supports concurrent loading of all runtime schemas`() {

        val loader = SchemaResourceLoader()

        val schemas = DefaultModelBindings.create()
            .flatMap { binding ->

                listOf(
                    binding.inputSchema,
                    binding.outputSchema
                )
            }

        assertEquals(12, schemas.size)

        val expected = schemas.associateWith { schema ->

            assertIs<SchemaLoadResult.Success>(
                loader.load(schema)
            ).json
        }

        val executor =
            Executors.newFixedThreadPool(8)

        try {

            val tasks = List(20) {

                schemas.map { schema ->

                    Callable {

                        val result =
                            assertIs<SchemaLoadResult.Success>(
                                loader.load(schema)
                            )

                        assertEquals(
                            expected.getValue(schema),
                            result.json
                        )

                        assertFalse(
                            Thread.currentThread()
                                .isInterrupted
                        )
                    }
                }

            }.flatten()

            assertEquals(240, tasks.size)

            val futures = executor.invokeAll(
                tasks,
                30,
                TimeUnit.SECONDS
            )

            for (future in futures) {

                assertFalse(future.isCancelled)

                future.get()
            }

        } finally {

            executor.shutdownNow()

            assertTrue(
                executor.awaitTermination(
                    10,
                    TimeUnit.SECONDS
                )
            )
        }
    }

    // Test helpers

    private fun loaderFor(
        stream: InputStream,
        maxBytes: Int =
            SchemaResourceLoader.MAX_RESOURCE_BYTES
    ): SchemaResourceLoader =
        SchemaResourceLoader(
            source = SchemaResourceSource {
                stream
            },
            maxResourceBytes = maxBytes
        )

    private fun assertFailure(
        expected: SchemaLoadError,
        actual: SchemaLoadResult
    ) {

        val failure =
            assertIs<SchemaLoadResult.Failure>(actual)

        assertEquals(
            expected,
            failure.error
        )
    }

    private class TrackingInputStream(
        bytes: ByteArray =
            VALID_JSON.toByteArray(Charsets.UTF_8),
        private val readFailure: Throwable? = null,
        private val closeFailure: Throwable? = null
    ) : InputStream() {

        private val delegate =
            ByteArrayInputStream(bytes)

        var readCalls = 0
            private set

        var closeCalls = 0
            private set

        override fun read(): Int {

            readCalls++

            readFailure?.let {
                throw it
            }

            return delegate.read()
        }

        override fun read(
            bytes: ByteArray,
            offset: Int,
            length: Int
        ): Int {

            readCalls++

            readFailure?.let {
                throw it
            }

            return delegate.read(
                bytes,
                offset,
                length
            )
        }

        override fun close() {

            closeCalls++

            delegate.close()

            closeFailure?.let {
                throw it
            }
        }
    }
}