package com.thermora.cli.execution.request

import com.thermora.application.ports.codec.SnapshotCodecError
import com.thermora.application.ports.codec.SnapshotCodecResult
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.protocol.error.ProtocolErrorCode
import com.thermora.cli.testing.TestInput
import com.thermora.cli.testing.TestModelFixture
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RequestPreparerLifecycleTest {

    // ---------------------------------------------------------
    // Stream ownership
    // ---------------------------------------------------------

    @Test
    fun `prepare should not close stream after success`() {

        val fixture = TestModelFixture()

        val stream = TrackingInputStream(
            request().toByteArray(Charsets.UTF_8)
        )

        val result = RequestPreparer(
            bindings = fixture.registry
        ).prepare(stream)

        assertIs<RequestPreparationResult.Success>(result)

        assertEquals(0, stream.closeCalls)

        assertEquals(1, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should not close stream after protocol failure`() {

        val fixture = TestModelFixture()

        val stream = TrackingInputStream(
            "{".toByteArray(Charsets.UTF_8)
        )

        val result = RequestPreparer(
            bindings = fixture.registry
        ).prepare(stream)

        val failure =
            assertIs<RequestPreparationResult.Failure>(result)

        assertEquals(
            ProtocolErrorCode.INVALID_JSON,
            failure.error.error.code
        )

        assertEquals(0, stream.closeCalls)

        assertEquals(0, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should not close stream after dispatch failure`() {

        val fixture = TestModelFixture()

        val stream = TrackingInputStream(
            request(modelId = "unknown-model")
                .toByteArray(Charsets.UTF_8)
        )

        val result = RequestPreparer(
            bindings = fixture.registry
        ).prepare(stream)

        val failure =
            assertIs<RequestPreparationResult.Failure>(result)

        assertEquals(
            ProtocolErrorCode.MODEL_NOT_FOUND,
            failure.error.error.code
        )

        assertEquals(0, stream.closeCalls)

        assertEquals(0, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should not close stream after codec failure`() {

        val fixture = TestModelFixture(
            decodeInput = {
                SnapshotCodecResult.Failure(
                    error = SnapshotCodecError.INVALID_VALUE,
                    message = "Private codec failure"
                )
            }
        )

        val stream = TrackingInputStream(
            request().toByteArray(Charsets.UTF_8)
        )

        val result = RequestPreparer(
            bindings = fixture.registry
        ).prepare(stream)

        val failure =
            assertIs<RequestPreparationResult.Failure>(result)

        assertEquals(
            ProtocolErrorCode.INVALID_INPUT_VALUE,
            failure.error.error.code
        )

        assertEquals(0, stream.closeCalls)

        assertEquals(1, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should not close stream after unexpected exception`() {

        val expected = IllegalStateException(
            "Unexpected codec failure"
        )

        val fixture = TestModelFixture(
            decodeInput = {
                throw expected
            }
        )

        val stream = TrackingInputStream(
            request().toByteArray(Charsets.UTF_8)
        )

        val actual =
            assertFailsWith<IllegalStateException> {

                RequestPreparer(
                    bindings = fixture.registry
                ).prepare(stream)
            }

        assertSame(expected, actual)

        assertEquals(0, stream.closeCalls)

        assertEquals(1, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    // ---------------------------------------------------------
    // Transport lifecycle
    // ---------------------------------------------------------

    @Test
    fun `prepare should not close stream after IO failure`() {

        val fixture = TestModelFixture()

        val stream = FailingInputStream(
            IOException("Private IO failure")
        )

        val result = RequestPreparer(
            bindings = fixture.registry
        ).prepare(stream)

        val failure =
            assertIs<RequestPreparationResult.Failure>(result)

        assertEquals(
            ProtocolErrorCode.INPUT_READ_FAILED,
            failure.error.error.code
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            failure.error.exitCode
        )

        assertEquals(null, failure.requestId)

        assertEquals(0, stream.closeCalls)

        assertEquals(0, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should map socket timeout to input read failure`() {

        val fixture = TestModelFixture()

        val stream = FailingInputStream(
            SocketTimeoutException("Private timeout")
        )

        val result = RequestPreparer(
            bindings = fixture.registry
        ).prepare(stream)

        val failure =
            assertIs<RequestPreparationResult.Failure>(result)

        assertEquals(
            ProtocolErrorCode.INPUT_READ_FAILED,
            failure.error.error.code
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            failure.error.exitCode
        )

        assertEquals(null, failure.requestId)

        assertEquals(0, stream.closeCalls)

        assertEquals(0, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should propagate interrupted IO exception`() {

        val expected = InterruptedIOException(
            "Interrupted transport"
        )

        val fixture = TestModelFixture()

        val stream = FailingInputStream(expected)

        val actual =
            assertFailsWith<InterruptedIOException> {

                RequestPreparer(
                    bindings = fixture.registry
                ).prepare(stream)
            }

        assertSame(expected, actual)

        assertEquals(0, stream.closeCalls)

        assertEquals(0, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    // ---------------------------------------------------------
    // Interruption
    // ---------------------------------------------------------

    @Test
    fun `prepare should reject already interrupted thread`() {

        val fixture = TestModelFixture()

        val stream = TrackingInputStream(
            request().toByteArray(Charsets.UTF_8)
        )

        try {

            Thread.currentThread().interrupt()

            assertFailsWith<InterruptedException> {

                RequestPreparer(
                    bindings = fixture.registry
                ).prepare(stream)
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(0, stream.readCalls)

            assertEquals(0, stream.closeCalls)

            assertEquals(0, fixture.inputCodec.decodeCalls)

            assertNoExecution(fixture)

        } finally {

            Thread.interrupted()
        }
    }

    @Test
    fun `prepare should restore interrupt flag after transport interruption`() {

        val expected = InterruptedException(
            "Transport interrupted"
        )

        val fixture = TestModelFixture()

        val stream = FailingInputStream(expected)

        try {

            val actual =
                assertFailsWith<InterruptedException> {

                    RequestPreparer(
                        bindings = fixture.registry
                    ).prepare(stream)
                }

            assertSame(expected, actual)

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(0, stream.closeCalls)

            assertEquals(0, fixture.inputCodec.decodeCalls)

            assertNoExecution(fixture)

        } finally {

            Thread.interrupted()
        }
    }

    @Test
    fun `prepare should restore interrupt flag after codec interruption`() {

        val expected = InterruptedException(
            "Codec interrupted"
        )

        val fixture = TestModelFixture(
            decodeInput = {
                throw expected
            }
        )

        try {

            val actual =
                assertFailsWith<InterruptedException> {
                    prepare(fixture)
                }

            assertSame(expected, actual)

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, fixture.inputCodec.decodeCalls)

            assertNoExecution(fixture)

        } finally {

            Thread.interrupted()
        }
    }

    @Test
    fun `prepare should reject codec success after interruption`() {

        val fixture = TestModelFixture(
            decodeInput = {

                Thread.currentThread().interrupt()

                SnapshotCodecResult.Success(
                    TestInput(125.0)
                )
            }
        )

        try {

            assertFailsWith<InterruptedException> {
                prepare(fixture)
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, fixture.inputCodec.decodeCalls)

            assertNoExecution(fixture)

        } finally {

            Thread.interrupted()
        }
    }

    @Test
    fun `prepare should reject codec failure after interruption`() {

        val fixture = TestModelFixture(
            decodeInput = {

                Thread.currentThread().interrupt()

                SnapshotCodecResult.Failure(
                    error = SnapshotCodecError.INVALID_VALUE,
                    message = "Invalid input"
                )
            }
        )

        try {

            assertFailsWith<InterruptedException> {
                prepare(fixture)
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, fixture.inputCodec.decodeCalls)

            assertNoExecution(fixture)

        } finally {

            Thread.interrupted()
        }
    }

    @Test
    fun `prepare should detect interruption during stream reading`() {

        val fixture = TestModelFixture()

        val stream = object : InputStream() {

            override fun read(): Int {

                Thread.currentThread().interrupt()

                return -1
            }
        }

        try {

            assertFailsWith<InterruptedException> {

                RequestPreparer(
                    bindings = fixture.registry
                ).prepare(stream)
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(0, fixture.inputCodec.decodeCalls)

            assertNoExecution(fixture)

        } finally {

            Thread.interrupted()
        }
    }

    // ---------------------------------------------------------
    // Cancellation
    // ---------------------------------------------------------

    @Test
    fun `prepare should propagate transport cancellation`() {

        val expected = CancellationException(
            "Transport cancelled"
        )

        val fixture = TestModelFixture()

        val stream = FailingInputStream(expected)

        val actual =
            assertFailsWith<CancellationException> {

                RequestPreparer(
                    bindings = fixture.registry
                ).prepare(stream)
            }

        assertSame(expected, actual)

        assertFalse(
            Thread.currentThread().isInterrupted
        )

        assertEquals(0, stream.closeCalls)

        assertEquals(0, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should propagate codec cancellation`() {

        val expected = CancellationException(
            "Codec cancelled"
        )

        val fixture = TestModelFixture(
            decodeInput = {
                throw expected
            }
        )

        val actual =
            assertFailsWith<CancellationException> {
                prepare(fixture)
            }

        assertSame(expected, actual)

        assertFalse(
            Thread.currentThread().isInterrupted
        )

        assertEquals(1, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    // ---------------------------------------------------------
    // Unexpected exceptions
    // ---------------------------------------------------------

    @Test
    fun `prepare should propagate unexpected transport exception`() {

        val expected = IllegalStateException(
            "Unexpected transport exception"
        )

        val fixture = TestModelFixture()

        val stream = FailingInputStream(expected)

        val actual =
            assertFailsWith<IllegalStateException> {

                RequestPreparer(
                    bindings = fixture.registry
                ).prepare(stream)
            }

        assertSame(expected, actual)

        assertEquals(0, stream.closeCalls)

        assertEquals(0, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should propagate unexpected codec argument exception`() {

        val expected = IllegalArgumentException(
            "Unexpected codec argument failure"
        )

        val fixture = TestModelFixture(
            decodeInput = {
                throw expected
            }
        )

        val actual =
            assertFailsWith<IllegalArgumentException> {
                prepare(fixture)
            }

        assertSame(expected, actual)

        assertEquals(1, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should propagate codec IO exception`() {

        val expected = IOException(
            "Unexpected codec IO failure"
        )

        val fixture = TestModelFixture(
            decodeInput = {
                throw expected
            }
        )

        val actual =
            assertFailsWith<IOException> {
                prepare(fixture)
            }

        assertSame(expected, actual)

        assertEquals(1, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should propagate codec interrupted IO exception`() {

        val expected = InterruptedIOException(
            "Codec IO interrupted"
        )

        val fixture = TestModelFixture(
            decodeInput = {
                throw expected
            }
        )

        val actual =
            assertFailsWith<InterruptedIOException> {
                prepare(fixture)
            }

        assertSame(expected, actual)

        assertEquals(1, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should propagate JVM error from transport`() {

        val expected = AssertionError(
            "Transport error"
        )

        val fixture = TestModelFixture()

        val stream = FailingInputStream(expected)

        val actual =
            assertFailsWith<AssertionError> {

                RequestPreparer(
                    bindings = fixture.registry
                ).prepare(stream)
            }

        assertSame(expected, actual)

        assertEquals(0, stream.closeCalls)

        assertEquals(0, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should propagate JVM error from codec`() {

        val expected = AssertionError(
            "Codec error"
        )

        val fixture = TestModelFixture(
            decodeInput = {
                throw expected
            }
        )

        val actual =
            assertFailsWith<AssertionError> {
                prepare(fixture)
            }

        assertSame(expected, actual)

        assertEquals(1, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    // ---------------------------------------------------------
    // Reusability
    // ---------------------------------------------------------

    @Test
    fun `prepare should remain reusable after unexpected exception`() {

        val expected = IllegalStateException(
            "Controlled codec exception"
        )

        val fixture = TestModelFixture(
            decodeInput = { payload ->

                if (payload.content == """{"value":1}""") {
                    throw expected
                }

                SnapshotCodecResult.Success(
                    TestInput(2.0)
                )
            }
        )

        val preparer = RequestPreparer(
            bindings = fixture.registry
        )

        val actual =
            assertFailsWith<IllegalStateException> {

                preparer.prepare(
                    request(
                        requestId = "failed-request",
                        payload = """{"value":1}"""
                    ).byteInputStream(Charsets.UTF_8)
                )
            }

        assertSame(expected, actual)

        val result = preparer.prepare(
            request(
                requestId = "successful-request",
                payload = """{"value":2}"""
            ).byteInputStream(Charsets.UTF_8)
        )

        val success =
            assertIs<RequestPreparationResult.Success>(result)

        assertEquals(
            "successful-request",
            success.request.requestId
        )

        val input =
            assertIs<TestInput>(success.request.input)

        assertEquals(2.0, input.value)

        assertEquals(2, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    // ---------------------------------------------------------
    // Concurrent preparation
    // ---------------------------------------------------------

    @Test
    fun `prepare should support concurrent successful requests`() {

        val requestCount = 128

        val fixture = TestModelFixture(
            decodeInput = { payload ->

                val value = payload.content
                    .substringAfter(":")
                    .substringBefore("}")
                    .toDouble()

                SnapshotCodecResult.Success(
                    TestInput(value)
                )
            }
        )

        val preparer = RequestPreparer(
            bindings = fixture.registry
        )

        val executor = Executors.newFixedThreadPool(8)

        val start = CountDownLatch(1)

        try {

            val futures = (1..requestCount).map { index ->

                executor.submit(
                    Callable {

                        check(
                            start.await(
                                10,
                                TimeUnit.SECONDS
                            )
                        )

                        preparer.prepare(
                            request(
                                requestId = "request-$index",
                                payload = """{"value":$index}"""
                            ).byteInputStream(Charsets.UTF_8)
                        )
                    }
                )
            }

            start.countDown()

            futures.forEachIndexed { index, future ->

                val expectedIndex = index + 1

                val result = future.get(
                    10,
                    TimeUnit.SECONDS
                )

                val success =
                    assertIs<RequestPreparationResult.Success>(
                        result
                    )

                assertEquals(
                    "request-$expectedIndex",
                    success.request.requestId
                )

                assertSame<Any>(
                    fixture.binding,
                    success.request.binding
                )

                val input =
                    assertIs<TestInput>(success.request.input)

                assertEquals(
                    expectedIndex.toDouble(),
                    input.value
                )
            }

            assertEquals(
                requestCount,
                fixture.inputCodec.decodeCalls
            )

            assertEquals(
                (1..requestCount).map {
                    """{"value":$it}"""
                }.toSet(),
                fixture.inputCodec.decodeArguments
                    .map { it.content }
                    .toSet()
            )

            assertNoExecution(fixture)

        } finally {

            start.countDown()

            executor.shutdownNow()

            assertTrue(
                executor.awaitTermination(
                    10,
                    TimeUnit.SECONDS
                )
            )
        }
    }

    @Test
    fun `prepare should isolate concurrent successes and failures`() {

        val requestCount = 120

        val fixture = TestModelFixture(
            decodeInput = { payload ->

                val value = payload.content
                    .substringAfter(":")
                    .substringBefore("}")
                    .toDouble()

                SnapshotCodecResult.Success(
                    TestInput(value)
                )
            }
        )

        val preparer = RequestPreparer(
            bindings = fixture.registry
        )

        val executor = Executors.newFixedThreadPool(8)

        val start = CountDownLatch(1)

        try {

            val futures = (1..requestCount).map { index ->

                executor.submit(
                    Callable {

                        check(
                            start.await(
                                10,
                                TimeUnit.SECONDS
                            )
                        )

                        val modelId =
                            if (index % 3 == 0) {
                                "unknown-model"
                            } else {
                                TestModelFixture.MODEL_ID
                            }

                        preparer.prepare(
                            request(
                                requestId = "mixed-$index",
                                modelId = modelId,
                                payload = """{"value":$index}"""
                            ).byteInputStream(Charsets.UTF_8)
                        )
                    }
                )
            }

            start.countDown()

            futures.forEachIndexed { index, future ->

                val expectedIndex = index + 1

                val result = future.get(
                    10,
                    TimeUnit.SECONDS
                )

                if (expectedIndex % 3 == 0) {

                    val failure =
                        assertIs<RequestPreparationResult.Failure>(
                            result
                        )

                    assertEquals(
                        "mixed-$expectedIndex",
                        failure.requestId
                    )

                    assertEquals(
                        ProtocolErrorCode.MODEL_NOT_FOUND,
                        failure.error.error.code
                    )

                    assertEquals(
                        CliExitCode.INVALID_REQUEST,
                        failure.error.exitCode
                    )

                } else {

                    val success =
                        assertIs<RequestPreparationResult.Success>(
                            result
                        )

                    assertEquals(
                        "mixed-$expectedIndex",
                        success.request.requestId
                    )

                    val input =
                        assertIs<TestInput>(
                            success.request.input
                        )

                    assertEquals(
                        expectedIndex.toDouble(),
                        input.value
                    )
                }
            }

            assertEquals(
                80,
                fixture.inputCodec.decodeCalls
            )

            assertEquals(
                (1..requestCount)
                    .filter { it % 3 != 0 }
                    .map { """{"value":$it}""" }
                    .toSet(),
                fixture.inputCodec.decodeArguments
                    .map { it.content }
                    .toSet()
            )

            assertNoExecution(fixture)

        } finally {

            start.countDown()

            executor.shutdownNow()

            assertTrue(
                executor.awaitTermination(
                    10,
                    TimeUnit.SECONDS
                )
            )
        }
    }

    // ---------------------------------------------------------
    // Test helpers
    // ---------------------------------------------------------

    private fun prepare(
        fixture: TestModelFixture,
        json: String = request()
    ): RequestPreparationResult =
        RequestPreparer(
            bindings = fixture.registry
        ).prepare(
            json.byteInputStream(Charsets.UTF_8)
        )

    private fun request(
        requestId: String = TestModelFixture.REQUEST_ID,
        modelId: String = TestModelFixture.MODEL_ID,
        payload: String = """{"value":42.0}"""
    ): String =
        """
        {
            "protocolVersion":1,
            "requestId":"$requestId",
            "modelId":"$modelId",
            "modelVersion":"${TestModelFixture.MODEL_VERSION}",
            "input":{
                "schemaId":"${TestModelFixture.INPUT_SCHEMA_ID}",
                "schemaVersion":${TestModelFixture.SCHEMA_VERSION},
                "payload":$payload
            }
        }
        """.trimIndent()

    private fun assertNoExecution(
        fixture: TestModelFixture
    ) {

        assertEquals(0, fixture.inputCodec.encodeCalls)

        assertEquals(0, fixture.outputCodec.decodeCalls)

        assertEquals(0, fixture.outputCodec.encodeCalls)

        assertEquals(0, fixture.model.validateCalls)

        assertEquals(0, fixture.model.calculateCalls)
    }

    private class TrackingInputStream(
        bytes: ByteArray
    ) : ByteArrayInputStream(bytes) {

        var readCalls: Int = 0
            private set

        var closeCalls: Int = 0
            private set

        override fun read(): Int {

            readCalls++

            return super.read()
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int
        ): Int {

            readCalls++

            return super.read(
                buffer,
                offset,
                length
            )
        }

        override fun close() {

            closeCalls++

            super.close()
        }
    }

    private class FailingInputStream(
        private val failure: Throwable
    ) : InputStream() {

        var closeCalls: Int = 0
            private set

        override fun read(): Int {
            throw failure
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int
        ): Int {
            throw failure
        }

        override fun close() {
            closeCalls++
        }
    }
}