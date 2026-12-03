package com.thermora.cli.execution.request

import com.thermora.application.ports.codec.SnapshotCodecError
import com.thermora.application.ports.codec.SnapshotCodecResult
import com.thermora.application.ports.snapshot.SnapshotSchema
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.testing.TestInput
import com.thermora.cli.testing.TestModelFixture
import com.thermora.cli.transport.BoundedInputReader
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertFalse
import java.util.concurrent.CancellationException
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RequestPreparerTest {

    // ---------------------------------------------------------
    // Successful preparation
    // ---------------------------------------------------------

    @Test
    fun `prepare should return typed request`() {

        val expectedInput = TestInput(125.0)

        val fixture = TestModelFixture(
            decodeInput = {
                SnapshotCodecResult.Success(expectedInput)
            }
        )

        val result = prepare(fixture)

        val success =
            assertIs<RequestPreparationResult.Success>(result)

        assertEquals(
            TestModelFixture.REQUEST_ID,
            success.request.requestId
        )

        assertSame(
            fixture.binding,
            success.request.binding
        )

        assertSame(
            expectedInput,
            success.request.input
        )

        assertEquals(1, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should preserve original payload text`() {

        val fixture = TestModelFixture()

        val payload = """
            {
                "second": 1.2300e+02,
                "first": -0.0,
                "text": "\u0041",
                "nested": {
                    "enabled": true,
                    "values": [1, 2, null]
                }
            }
        """.trimIndent()

        val result = prepare(
            fixture = fixture,
            json = request(payload = payload)
        )

        assertIs<RequestPreparationResult.Success>(result)

        val decoded =
            fixture.inputCodec.decodeArguments.single()

        assertEquals(payload, decoded.content)

        assertEquals(
            fixture.inputSchema,
            decoded.schema
        )

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should support custom model and schema versions`() {

        val fixture = TestModelFixture(
            modelId = "custom-model",
            modelVersion = "2.3.4",
            inputSchema = SnapshotSchema(
                id = "thermora.custom.input",
                version = 7
            )
        )

        val result = prepare(
            fixture,
            request(
                modelId = "custom-model",
                modelVersion = "2.3.4",
                schemaId = "thermora.custom.input",
                schemaVersion = 7
            )
        )

        val success =
            assertIs<RequestPreparationResult.Success>(result)

        assertSame(
            fixture.binding,
            success.request.binding
        )

        assertEquals(
            fixture.inputSchema,
            fixture.inputCodec.decodeArguments.single().schema
        )

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should preserve trusted request identifier`() {

        val fixture = TestModelFixture()

        val requestId = "Project_42.calc-001"

        val result = prepare(
            fixture,
            request(requestId = requestId)
        )

        val success =
            assertIs<RequestPreparationResult.Success>(result)

        assertEquals(
            requestId,
            success.request.requestId
        )

        assertNoExecution(fixture)
    }

    // ---------------------------------------------------------
    // Transport failures
    // ---------------------------------------------------------

    @Test
    fun `prepare should reject empty request`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(fixture, ""),
            requestId = null,
            code = "EMPTY_REQUEST",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should reject whitespace only request`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(fixture, " \t\r\n "),
            requestId = null,
            code = "EMPTY_REQUEST",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should reject invalid UTF-8`() {

        val fixture = TestModelFixture()

        val input = ByteArrayInputStream(
            byteArrayOf(
                0xC3.toByte(),
                0x28.toByte()
            )
        )

        val result = RequestPreparer(
            bindings = fixture.registry
        ).prepare(input)

        assertFailure(
            result = result,
            requestId = null,
            code = "INVALID_UTF8",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should reject UTF-8 BOM`() {

        val fixture = TestModelFixture()

        val bytes = byteArrayOf(
            0xEF.toByte(),
            0xBB.toByte(),
            0xBF.toByte()
        ) + request().toByteArray(Charsets.UTF_8)

        val result = RequestPreparer(
            bindings = fixture.registry
        ).prepare(ByteArrayInputStream(bytes))

        assertFailure(
            result = result,
            requestId = null,
            code = "UNEXPECTED_BOM",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should reject oversized request`() {

        val fixture = TestModelFixture()

        val result = RequestPreparer(
            bindings = fixture.registry,
            inputReader = BoundedInputReader(
                maxRequestBytes = 16
            )
        ).prepare(
            request().byteInputStream(Charsets.UTF_8)
        )

        assertFailure(
            result = result,
            requestId = null,
            code = "REQUEST_TOO_LARGE",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should map input stream IO failure`() {

        val fixture = TestModelFixture()

        val input = object : InputStream() {

            override fun read(): Int {
                throw IOException("Private transport failure")
            }
        }

        val result = RequestPreparer(
            bindings = fixture.registry
        ).prepare(input)

        val failure = assertFailure(
            result = result,
            requestId = null,
            code = "INPUT_READ_FAILED",
            exitCode = CliExitCode.INTERNAL_ERROR
        )

        assertEquals(
            "Failed to read request from input stream",
            failure.error.error.message
        )

        assertNoDecoding(fixture)
    }

    // ---------------------------------------------------------
    // Protocol failures
    // ---------------------------------------------------------

    @Test
    fun `prepare should reject malformed JSON`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(fixture, """{"requestId":"""),
            requestId = null,
            code = "INVALID_JSON",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should reject trailing JSON document`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(
                fixture,
                request() + " {}"
            ),
            requestId = null,
            code = "INVALID_JSON",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should reject duplicate request identifier`() {

        val fixture = TestModelFixture()

        val json = request().replace(
            "\"requestId\":",
            "\"requestId\":\"duplicate\",\"requestId\":"
        )

        assertFailure(
            result = prepare(fixture, json),
            requestId = null,
            code = "INVALID_JSON",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should reject invalid request identifier`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(
                fixture,
                request(requestId = "invalid request id")
            ),
            requestId = null,
            code = "INVALID_REQUEST_ID",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should reject unsupported protocol version`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(
                fixture,
                request(protocolVersion = 2)
            ),
            requestId = TestModelFixture.REQUEST_ID,
            code = "UNSUPPORTED_PROTOCOL_VERSION",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should reject invalid model identifier`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(
                fixture,
                request(modelId = "Invalid Model")
            ),
            requestId = TestModelFixture.REQUEST_ID,
            code = "INVALID_MODEL_ID",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should reject unknown envelope field`() {

        val fixture = TestModelFixture()

        val json = request().replace(
            "\"protocolVersion\":",
            "\"unexpected\":true,\"protocolVersion\":"
        )

        assertFailure(
            result = prepare(fixture, json),
            requestId = TestModelFixture.REQUEST_ID,
            code = "INVALID_REQUEST",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    // ---------------------------------------------------------
    // Model resolution
    // ---------------------------------------------------------

    @Test
    fun `prepare should reject unknown model`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(
                fixture,
                request(modelId = "unknown-model")
            ),
            requestId = TestModelFixture.REQUEST_ID,
            code = "MODEL_NOT_FOUND",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should reject incompatible model version`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(
                fixture,
                request(modelVersion = "2.0.0")
            ),
            requestId = TestModelFixture.REQUEST_ID,
            code = "MODEL_VERSION_MISMATCH",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should require exact model version equality`() {

        val fixture = TestModelFixture()

        val versions = listOf(
            "1.0",
            "1.0.1",
            "1.0.0-SNAPSHOT",
            "1.0.0+build.1",
            " 1.0.0",
            "1.0.0 "
        )

        for (version in versions) {

            assertFailure(
                result = prepare(
                    fixture,
                    request(modelVersion = version)
                ),
                requestId = TestModelFixture.REQUEST_ID,
                code = "MODEL_VERSION_MISMATCH",
                exitCode = CliExitCode.INVALID_REQUEST
            )
        }

        assertNoDecoding(fixture)
    }

    // ---------------------------------------------------------
    // Schema compatibility
    // ---------------------------------------------------------

    @Test
    fun `prepare should reject incompatible schema identifier`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(
                fixture,
                request(schemaId = "thermora.other.input")
            ),
            requestId = TestModelFixture.REQUEST_ID,
            code = "INPUT_SCHEMA_MISMATCH",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should reject output schema as input schema`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(
                fixture,
                request(
                    schemaId = fixture.outputSchema.id
                )
            ),
            requestId = TestModelFixture.REQUEST_ID,
            code = "INPUT_SCHEMA_MISMATCH",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should reject unsupported schema version`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(
                fixture,
                request(schemaVersion = 2)
            ),
            requestId = TestModelFixture.REQUEST_ID,
            code = "UNSUPPORTED_INPUT_SCHEMA",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    // ---------------------------------------------------------
    // Input codec failures
    // ---------------------------------------------------------

    @Test
    fun `prepare should map all input codec failures`() {

        val cases = listOf(

            Triple(
                SnapshotCodecError.SCHEMA_MISMATCH,
                "INPUT_SCHEMA_MISMATCH",
                CliExitCode.INVALID_REQUEST
            ),

            Triple(
                SnapshotCodecError.UNSUPPORTED_SCHEMA,
                "UNSUPPORTED_INPUT_SCHEMA",
                CliExitCode.INVALID_REQUEST
            ),

            Triple(
                SnapshotCodecError.INVALID_PAYLOAD,
                "INVALID_INPUT_PAYLOAD",
                CliExitCode.INVALID_REQUEST
            ),

            Triple(
                SnapshotCodecError.INVALID_VALUE,
                "INVALID_INPUT_VALUE",
                CliExitCode.INVALID_REQUEST
            ),

            Triple(
                SnapshotCodecError.INTERNAL_ERROR,
                "INPUT_DECODING_FAILED",
                CliExitCode.INTERNAL_ERROR
            )
        )

        assertEquals(
            SnapshotCodecError.entries.toSet(),
            cases.map { it.first }.toSet()
        )

        for ((codecError, protocolCode, exitCode) in cases) {

            val fixture = TestModelFixture(
                decodeInput = {
                    SnapshotCodecResult.Failure(
                        error = codecError,
                        message = "Private codec failure"
                    )
                }
            )

            val failure = assertFailure(
                result = prepare(fixture),
                requestId = TestModelFixture.REQUEST_ID,
                code = protocolCode,
                exitCode = exitCode
            )

            assertFalse(
                failure.error.error.message.contains(
                    "Private codec failure"
                )
            )

            assertEquals(
                1,
                fixture.inputCodec.decodeCalls
            )

            assertNoExecution(fixture)
        }
    }

    // ---------------------------------------------------------
    // Failure precedence
    // ---------------------------------------------------------

    @Test
    fun `protocol failure should precede model resolution`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(
                fixture,
                request(
                    protocolVersion = 2,
                    modelId = "unknown-model",
                    modelVersion = "9.0.0",
                    schemaId = "wrong.schema",
                    schemaVersion = 99
                )
            ),
            requestId = TestModelFixture.REQUEST_ID,
            code = "UNSUPPORTED_PROTOCOL_VERSION",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `unknown model should precede compatibility failures`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(
                fixture,
                request(
                    modelId = "unknown-model",
                    modelVersion = "9.0.0",
                    schemaId = "wrong.schema",
                    schemaVersion = 99
                )
            ),
            requestId = TestModelFixture.REQUEST_ID,
            code = "MODEL_NOT_FOUND",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `model version failure should precede schema failures`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(
                fixture,
                request(
                    modelVersion = "9.0.0",
                    schemaId = "wrong.schema",
                    schemaVersion = 99
                )
            ),
            requestId = TestModelFixture.REQUEST_ID,
            code = "MODEL_VERSION_MISMATCH",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `schema identifier failure should precede schema version failure`() {

        val fixture = TestModelFixture()

        assertFailure(
            result = prepare(
                fixture,
                request(
                    schemaId = "wrong.schema",
                    schemaVersion = 99
                )
            ),
            requestId = TestModelFixture.REQUEST_ID,
            code = "INPUT_SCHEMA_MISMATCH",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    @Test
    fun `schema version failure should precede codec failure`() {

        val fixture = TestModelFixture(
            decodeInput = {
                error("Codec must not be invoked")
            }
        )

        assertFailure(
            result = prepare(
                fixture,
                request(schemaVersion = 99)
            ),
            requestId = TestModelFixture.REQUEST_ID,
            code = "UNSUPPORTED_INPUT_SCHEMA",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertNoDecoding(fixture)
    }

    // ---------------------------------------------------------
    // Isolation
    // ---------------------------------------------------------

    @Test
    fun `prepare should not execute physical model`() {

        val fixture = TestModelFixture(
            validate = {
                error("Validation must not be invoked")
            },
            calculate = {
                error("Calculation must not be invoked")
            },
            encodeInput = {
                error("Input encoding must not be invoked")
            },
            decodeOutput = {
                error("Output decoding must not be invoked")
            },
            encodeOutput = {
                error("Output encoding must not be invoked")
            }
        )

        assertIs<RequestPreparationResult.Success>(
            prepare(fixture)
        )

        assertEquals(
            1,
            fixture.inputCodec.decodeCalls
        )

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should not retain previous request state`() {

        val fixture = TestModelFixture()

        val preparer = RequestPreparer(
            bindings = fixture.registry
        )

        val first = preparer.prepare(
            request(requestId = "first")
                .byteInputStream(Charsets.UTF_8)
        )

        val second = preparer.prepare(
            request(
                requestId = "second",
                modelId = "unknown-model"
            ).byteInputStream(Charsets.UTF_8)
        )

        val third = preparer.prepare(
            request(requestId = "third")
                .byteInputStream(Charsets.UTF_8)
        )

        assertEquals(
            "first",
            assertIs<RequestPreparationResult.Success>(
                first
            ).request.requestId
        )

        assertFailure(
            result = second,
            requestId = "second",
            code = "MODEL_NOT_FOUND",
            exitCode = CliExitCode.INVALID_REQUEST
        )

        assertEquals(
            "third",
            assertIs<RequestPreparationResult.Success>(
                third
            ).request.requestId
        )

        assertEquals(
            2,
            fixture.inputCodec.decodeCalls
        )

        assertNoExecution(fixture)
    }

    // ---------------------------------------------------------
// Trusted request identifier reporting
// ---------------------------------------------------------

    @Test
    fun `prepare should report trusted request identifier exactly once`() {

        val fixture = TestModelFixture()

        val identifiers = mutableListOf<String>()

        val result = RequestPreparer(
            bindings = fixture.registry,
            onTrustedRequestId = { identifiers.add(it) }
        ).prepare(
            request().byteInputStream(Charsets.UTF_8)
        )

        assertIs<RequestPreparationResult.Success>(result)

        assertEquals(
            listOf(TestModelFixture.REQUEST_ID),
            identifiers
        )
    }

    @Test
    fun `prepare should report identifier before input decoding`() {

        val identifiers = mutableListOf<String>()

        val fixture = TestModelFixture(
            decodeInput = {

                assertEquals(
                    listOf(TestModelFixture.REQUEST_ID),
                    identifiers
                )

                SnapshotCodecResult.Success(TestInput(42.0))
            }
        )

        val result = RequestPreparer(
            bindings = fixture.registry,
            onTrustedRequestId = { identifiers.add(it) }
        ).prepare(
            request().byteInputStream(Charsets.UTF_8)
        )

        assertIs<RequestPreparationResult.Success>(result)

        assertEquals(1, identifiers.size)
        assertEquals(1, fixture.inputCodec.decodeCalls)
    }

    @Test
    fun `prepare should report identifier for unsupported protocol version`() {

        assertReportedIdentifier(
            json = request(protocolVersion = 2),
            expected = TestModelFixture.REQUEST_ID
        )
    }

    @Test
    fun `prepare should report identifier for invalid model identifier`() {

        assertReportedIdentifier(
            json = request(modelId = "Invalid Model"),
            expected = TestModelFixture.REQUEST_ID
        )
    }

    @Test
    fun `prepare should report identifier for unknown envelope field`() {

        val json = request().replace(
            "\"protocolVersion\":",
            "\"unexpected\":true,\"protocolVersion\":"
        )

        assertReportedIdentifier(
            json = json,
            expected = TestModelFixture.REQUEST_ID
        )
    }

    @Test
    fun `prepare should report identifier for unknown model`() {

        assertReportedIdentifier(
            json = request(modelId = "unknown-model"),
            expected = TestModelFixture.REQUEST_ID
        )
    }

    @Test
    fun `prepare should report identifier for compatibility failures`() {

        val requests = listOf(
            request(modelVersion = "9.0.0"),
            request(schemaId = "wrong.schema"),
            request(schemaVersion = 99)
        )

        for (json in requests) {

            assertReportedIdentifier(
                json = json,
                expected = TestModelFixture.REQUEST_ID
            )
        }
    }

    @Test
    fun `prepare should not report identifier for empty request`() {

        assertReportedIdentifier(
            json = "",
            expected = null
        )
    }

    @Test
    fun `prepare should not report identifier for malformed JSON`() {

        assertReportedIdentifier(
            json = """{"requestId":"trusted-id","input":""",
            expected = null
        )
    }

    @Test
    fun `prepare should not report identifier for duplicate identifier`() {

        val json = request().replace(
            "\"requestId\":",
            "\"requestId\":\"duplicate\",\"requestId\":"
        )

        assertReportedIdentifier(
            json = json,
            expected = null
        )
    }

    @Test
    fun `prepare should not report identifier for trailing JSON document`() {

        assertReportedIdentifier(
            json = request() + " {}",
            expected = null
        )
    }

    @Test
    fun `prepare should not report invalid request identifier`() {

        val identifiers = listOf(
            "",
            "invalid request id",
            "invalid/id",
            "a".repeat(4096)
        )

        for (identifier in identifiers) {

            assertReportedIdentifier(
                json = request(requestId = identifier),
                expected = null
            )
        }
    }

    @Test
    fun `prepare should not report identifier after transport failure`() {

        val fixture = TestModelFixture()

        val identifiers = mutableListOf<String>()

        val input = object : InputStream() {

            override fun read(): Int {

                throw IOException("Private transport failure")
            }
        }

        val result = RequestPreparer(
            bindings = fixture.registry,
            onTrustedRequestId = { identifiers.add(it) }
        ).prepare(input)

        assertIs<RequestPreparationResult.Failure>(result)

        assertTrue(identifiers.isEmpty())

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should report identifier before unexpected codec exception`() {

        val identifiers = mutableListOf<String>()

        val original = IllegalStateException(
            "Private codec failure"
        )

        val fixture = TestModelFixture(
            decodeInput = {
                throw original
            }
        )

        val preparer = RequestPreparer(
            bindings = fixture.registry,
            onTrustedRequestId = { identifiers.add(it) }
        )

        val thrown = assertFailsWith<IllegalStateException> {

            preparer.prepare(
                request().byteInputStream(Charsets.UTF_8)
            )
        }

        assertSame(original, thrown)

        assertEquals(
            listOf(TestModelFixture.REQUEST_ID),
            identifiers
        )

        assertEquals(1, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
    }

    @Test
    fun `prepare should propagate unexpected callback exception`() {

        val fixture = TestModelFixture()

        val original = IllegalStateException(
            "Private callback failure"
        )

        var calls = 0

        val preparer = RequestPreparer(
            bindings = fixture.registry,
            onTrustedRequestId = {

                calls++

                throw original
            }
        )

        val thrown = assertFailsWith<IllegalStateException> {

            preparer.prepare(
                request().byteInputStream(Charsets.UTF_8)
            )
        }

        assertSame(original, thrown)

        assertEquals(1, calls)

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should propagate callback cancellation`() {

        val fixture = TestModelFixture()

        val original = CancellationException(
            "Private cancellation"
        )

        val preparer = RequestPreparer(
            bindings = fixture.registry,
            onTrustedRequestId = {
                throw original
            }
        )

        val thrown = assertFailsWith<CancellationException> {

            preparer.prepare(
                request().byteInputStream(Charsets.UTF_8)
            )
        }

        assertSame(original, thrown)

        assertNoDecoding(fixture)
    }

    @Test
    fun `prepare should stop when identifier callback interrupts thread`() {

        val previous = Thread.interrupted()

        try {

            val fixture = TestModelFixture()

            val identifiers = mutableListOf<String>()

            val preparer = RequestPreparer(
                bindings = fixture.registry,
                onTrustedRequestId = {

                    identifiers.add(it)

                    Thread.currentThread().interrupt()
                }
            )

            assertFailsWith<InterruptedException> {

                preparer.prepare(
                    request().byteInputStream(Charsets.UTF_8)
                )
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(
                listOf(TestModelFixture.REQUEST_ID),
                identifiers
            )

            assertNoDecoding(fixture)

        } finally {

            Thread.interrupted()

            if (previous) {
                Thread.currentThread().interrupt()
            }
        }
    }

    @Test
    fun `prepare should report independent identifiers for sequential requests`() {

        val fixture = TestModelFixture()

        val identifiers = mutableListOf<String>()

        val preparer = RequestPreparer(
            bindings = fixture.registry,
            onTrustedRequestId = { identifiers.add(it) }
        )

        val first = preparer.prepare(
            request(requestId = "first")
                .byteInputStream(Charsets.UTF_8)
        )

        val second = preparer.prepare(
            request(
                requestId = "second",
                modelId = "unknown-model"
            ).byteInputStream(Charsets.UTF_8)
        )

        val third = preparer.prepare(
            request(requestId = "invalid id")
                .byteInputStream(Charsets.UTF_8)
        )

        val fourth = preparer.prepare(
            request(requestId = "fourth")
                .byteInputStream(Charsets.UTF_8)
        )

        assertIs<RequestPreparationResult.Success>(first)
        assertIs<RequestPreparationResult.Failure>(second)
        assertIs<RequestPreparationResult.Failure>(third)
        assertIs<RequestPreparationResult.Success>(fourth)

        assertEquals(
            listOf("first", "second", "fourth"),
            identifiers
        )

        assertEquals(2, fixture.inputCodec.decodeCalls)

        assertNoExecution(fixture)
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
        protocolVersion: Int = 1,
        requestId: String = TestModelFixture.REQUEST_ID,
        modelId: String = TestModelFixture.MODEL_ID,
        modelVersion: String = TestModelFixture.MODEL_VERSION,
        schemaId: String = TestModelFixture.INPUT_SCHEMA_ID,
        schemaVersion: Int = TestModelFixture.SCHEMA_VERSION,
        payload: String = """{"value":42.0}"""
    ): String =
        """
        {
            "protocolVersion":$protocolVersion,
            "requestId":"$requestId",
            "modelId":"$modelId",
            "modelVersion":"$modelVersion",
            "input":{
                "schemaId":"$schemaId",
                "schemaVersion":$schemaVersion,
                "payload":$payload
            }
        }
        """.trimIndent()

    private fun assertFailure(
        result: RequestPreparationResult,
        requestId: String?,
        code: String,
        exitCode: CliExitCode
    ): RequestPreparationResult.Failure {

        val failure =
            assertIs<RequestPreparationResult.Failure>(result)

        assertEquals(
            requestId,
            failure.requestId
        )

        assertEquals(
            code,
            failure.error.error.code.name
        )

        assertEquals(
            exitCode,
            failure.error.exitCode
        )

        return failure
    }

    private fun assertNoDecoding(
        fixture: TestModelFixture
    ) {

        assertEquals(
            0,
            fixture.inputCodec.decodeCalls
        )

        assertNoExecution(fixture)
    }

    private fun assertNoExecution(
        fixture: TestModelFixture
    ) {

        assertEquals(0, fixture.inputCodec.encodeCalls)

        assertEquals(0, fixture.outputCodec.decodeCalls)

        assertEquals(0, fixture.outputCodec.encodeCalls)

        assertEquals(0, fixture.model.validateCalls)

        assertEquals(0, fixture.model.calculateCalls)
    }

    private fun assertReportedIdentifier(
        json: String,
        expected: String?
    ) {

        val fixture = TestModelFixture()

        val identifiers = mutableListOf<String>()

        val result = RequestPreparer(
            bindings = fixture.registry,
            onTrustedRequestId = { identifiers.add(it) }
        ).prepare(
            json.byteInputStream(Charsets.UTF_8)
        )

        val failure =
            assertIs<RequestPreparationResult.Failure>(result)

        assertEquals(
            expected,
            failure.requestId
        )

        assertEquals(
            listOfNotNull(expected),
            identifiers
        )

        assertNoDecoding(fixture)
    }
}