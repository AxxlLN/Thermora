package com.thermora.cli.execution.encoding

import com.thermora.application.ports.codec.SnapshotCodecError
import com.thermora.application.ports.codec.SnapshotCodecResult
import com.thermora.application.ports.snapshot.SnapshotPayload
import com.thermora.application.ports.snapshot.SnapshotSchema
import com.thermora.calculation.api.metadata.CalculationModelDescriptor
import com.thermora.calculation.api.metadata.CalculationModelId
import com.thermora.calculation.api.model.CalculationInput
import com.thermora.calculation.api.model.CalculationModel
import com.thermora.calculation.api.model.CalculationOutput
import com.thermora.calculation.api.validation.ValidationReport
import com.thermora.cli.binding.ModelBinding
import com.thermora.cli.execution.calculation.CalculationExecutionResult
import com.thermora.cli.protocol.ProtocolLimits
import com.thermora.cli.protocol.json.ProtocolJsonFactory
import com.thermora.cli.protocol.response.ResponseEncodeError
import com.thermora.cli.testing.RecordingSnapshotCodec
import com.thermora.cli.testing.TestInput
import com.thermora.cli.testing.TestModelFixture
import com.thermora.cli.testing.TestOutput
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import com.thermora.foundation.common.result.CalculationResult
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

class CalculationOutputEncoderTest {

    private val encoder = CalculationOutputEncoder()

    private val outputSchema = SnapshotSchema(
        TestModelFixture.OUTPUT_SCHEMA_ID,
        TestModelFixture.SCHEMA_VERSION
    )

    // ---------------------------------------------------------
    // Successful encoding
    // ---------------------------------------------------------

    @Test
    fun `encode should return successful encoded output`() {

        val fixture = TestModelFixture()

        val result = success(
            encoder.encode(executionResult(fixture))
        )

        assertEquals(
            """{"value":84.0}""",
            result.payload.content
        )

        assertEquals(
            fixture.outputSchema,
            result.payload.schema
        )

        assertTrue(result.diagnostics.isEmpty())
    }

    @Test
    fun `encode should preserve original model descriptor`() {

        val fixture = TestModelFixture(
            modelId = "custom-model",
            modelVersion = "2.1.0"
        )

        val result = success(
            encoder.encode(executionResult(fixture))
        )

        assertSame(fixture.descriptor, result.descriptor)

        assertEquals(
            "custom-model",
            result.descriptor.id.value
        )

        assertEquals(
            "2.1.0",
            result.descriptor.version
        )
    }

    @Test
    fun `encode should preserve original snapshot payload`() {

        val payload = SnapshotPayload(
            schema = outputSchema,
            content = """{"value":1.2300e+02}"""
        )

        val fixture = TestModelFixture(
            encodeOutput = {
                SnapshotCodecResult.Success(payload)
            }
        )

        val result = success(
            encoder.encode(executionResult(fixture))
        )

        assertSame(payload, result.payload)
    }

    @Test
    fun `encode should preserve original JSON representation`() {

        val content = """
            {
                "value": -0.0,
                "number": 1.2300e+02,
                "text": "\u0061"
            }
        """.trimIndent()

        assertPayloadAccepted(content)
    }

    @Test
    fun `encode should invoke output codec exactly once`() {

        val fixture = TestModelFixture()

        success(
            encoder.encode(executionResult(fixture))
        )

        assertEquals(1, fixture.outputCodec.encodeCalls)
    }

    @Test
    fun `encode should pass original output instance to codec`() {

        val fixture = TestModelFixture()

        val output = TestOutput(123.45)

        success(
            encoder.encode(
                executionResult(fixture, output)
            )
        )

        assertSame(
            output,
            fixture.outputCodec.encodeArguments.single()
        )
    }

    // ---------------------------------------------------------
    // Diagnostics
    // ---------------------------------------------------------

    @Test
    fun `encode should preserve original raw diagnostics`() {

        val diagnostic = Diagnostic(
            code = "PRIVATE_TEST_DIAGNOSTIC",
            message = "Original internal diagnostic",
            severity = DiagnosticSeverity.WARNING,
            source = "internal.calculation",
            details = mapOf(
                "temperature" to "337.15",
                "unit" to "K"
            )
        )

        val fixture = TestModelFixture()

        val result = success(
            encoder.encode(
                executionResult(
                    fixture = fixture,
                    diagnostics = listOf(diagnostic)
                )
            )
        )

        assertSame(
            diagnostic,
            result.diagnostics.single()
        )
    }

    @Test
    fun `encode should preserve diagnostic order and duplicates`() {

        val fixture = TestModelFixture()

        val first = diagnostic("FIRST")
        val second = diagnostic("SECOND")

        val result = success(
            encoder.encode(
                executionResult(
                    fixture = fixture,
                    diagnostics = listOf(first, second, first)
                )
            )
        )

        assertEquals(3, result.diagnostics.size)

        assertSame(first, result.diagnostics[0])
        assertSame(second, result.diagnostics[1])
        assertSame(first, result.diagnostics[2])
    }

    @Test
    fun `encode should preserve diagnostics on codec failure`() {

        val warning = diagnostic("CALCULATION_WARNING")

        val fixture = TestModelFixture(
            encodeOutput = {
                SnapshotCodecResult.Failure(
                    SnapshotCodecError.INTERNAL_ERROR,
                    "Private codec error"
                )
            }
        )

        val result = failure(
            encoder.encode(
                executionResult(
                    fixture = fixture,
                    diagnostics = listOf(warning)
                )
            )
        )

        assertSame(warning, result.diagnostics.single())
    }

    @Test
    fun `encode should preserve diagnostics on response failure`() {

        val warning = diagnostic("CALCULATION_WARNING")

        val fixture = payloadFixture("[]")

        val result = failure(
            encoder.encode(
                executionResult(
                    fixture = fixture,
                    diagnostics = listOf(warning)
                )
            )
        )

        assertEquals(
            CalculationOutputEncodingError.ResponseFailure(
                ResponseEncodeError.INVALID_RESPONSE
            ),
            result.error
        )

        assertSame(warning, result.diagnostics.single())
    }

    // ---------------------------------------------------------
    // Codec failures
    // ---------------------------------------------------------

    @Test
    fun `encode should preserve every codec failure category`() {

        SnapshotCodecError.entries.forEach { error ->

            val fixture = TestModelFixture(
                encodeOutput = {
                    SnapshotCodecResult.Failure(
                        error,
                        "Private codec message"
                    )
                }
            )

            val result = failure(
                encoder.encode(executionResult(fixture))
            )

            assertEquals(
                CalculationOutputEncodingError.CodecFailure(error),
                result.error
            )

            assertEquals(1, fixture.outputCodec.encodeCalls)
            assertNoUnrelatedCalls(fixture)
        }
    }

    // ---------------------------------------------------------
    // Schema compatibility
    // ---------------------------------------------------------

    @Test
    fun `encode should accept matching schema ID and version`() {

        val schema = SnapshotSchema(
            outputSchema.id,
            outputSchema.version
        )

        val fixture = payloadFixture(
            content = "{}",
            schema = schema
        )

        val result = success(
            encoder.encode(executionResult(fixture))
        )

        assertSame(schema, result.payload.schema)
    }

    @Test
    fun `encode should reject mismatched output schema ID`() {

        assertCodecFailure(
            schema = SnapshotSchema(
                "thermora.foreign.output",
                outputSchema.version
            ),
            expected = SnapshotCodecError.SCHEMA_MISMATCH
        )
    }

    @Test
    fun `encode should reject mismatched output schema version`() {

        assertCodecFailure(
            schema = SnapshotSchema(
                outputSchema.id,
                outputSchema.version + 1
            ),
            expected = SnapshotCodecError.UNSUPPORTED_SCHEMA
        )
    }

    @Test
    fun `encode should prioritize schema ID over schema version`() {

        assertCodecFailure(
            schema = SnapshotSchema(
                "thermora.foreign.output",
                outputSchema.version + 1
            ),
            expected = SnapshotCodecError.SCHEMA_MISMATCH
        )
    }

    @Test
    fun `encode should verify schema before JSON structure`() {

        assertCodecFailure(
            schema = SnapshotSchema(
                "thermora.foreign.output",
                outputSchema.version
            ),
            content = "not-json",
            expected = SnapshotCodecError.SCHEMA_MISMATCH
        )
    }

    @Test
    fun `encode should verify schema version before payload size`() {

        val fixture = payloadFixture(
            content = """{"value":12345}""",
            schema = SnapshotSchema(
                outputSchema.id,
                outputSchema.version + 1
            )
        )

        val result = failure(
            CalculationOutputEncoder(maxBytes = 2)
                .encode(executionResult(fixture))
        )

        assertEquals(
            CalculationOutputEncodingError.CodecFailure(
                SnapshotCodecError.UNSUPPORTED_SCHEMA
            ),
            result.error
        )
    }

    // ---------------------------------------------------------
    // Valid JSON objects
    // ---------------------------------------------------------

    @Test
    fun `encode should accept empty JSON object`() {

        assertPayloadAccepted("{}")
    }

    @Test
    fun `encode should accept surrounding JSON whitespace`() {

        assertPayloadAccepted(" \t\r\n{}\r\n ")
    }

    @Test
    fun `encode should accept nested JSON objects`() {

        assertPayloadAccepted(
            """{"outer":{"inner":{"value":42}}}"""
        )
    }

    @Test
    fun `encode should accept nested JSON arrays`() {

        assertPayloadAccepted(
            """{"values":[1,[2,3],{"value":4},[],{}]}"""
        )
    }

    @Test
    fun `encode should accept JSON primitive values inside object`() {

        assertPayloadAccepted(
            """{"a":null,"b":true,"c":false,"d":42,"e":"text"}"""
        )
    }

    @Test
    fun `encode should allow repeated names in separate objects`() {

        assertPayloadAccepted(
            """{"first":{"value":1},"second":{"value":2}}"""
        )
    }

    // ---------------------------------------------------------
    // Invalid JSON structure
    // ---------------------------------------------------------

    @Test
    fun `encode should reject malformed JSON`() {

        listOf(
            "not-json",
            """{value:1}""",
            """{"value":}""",
            """{"value":01}""",
            """{"value":NaN}""",
            """{"value":Infinity}""",
            """{"value":+1}""",
            """{"value":1,}""",
            """{"value":[1,]}""",
            """{/* comment */ "value":1}""",
            """{'value':1}"""
        ).forEach { content ->

            assertPayloadRejected(content)
        }
    }

    @Test
    fun `encode should reject incomplete JSON`() {

        listOf(
            "{",
            """{"value":""",
            """{"value":[""",
            """{"value":"unterminated"""
        ).forEach { content ->

            assertPayloadRejected(content)
        }
    }

    @Test
    fun `encode should reject root arrays`() {

        listOf(
            "[]",
            "[1,2,3]",
            "[{}]"
        ).forEach { content ->

            assertPayloadRejected(content)
        }
    }

    @Test
    fun `encode should reject root primitive values`() {

        listOf(
            "null",
            "true",
            "false",
            "42",
            "-0.0",
            "\"text\""
        ).forEach { content ->

            assertPayloadRejected(content)
        }
    }

    @Test
    fun `encode should reject multiple root objects`() {

        assertPayloadRejected("{} {}")
    }

    @Test
    fun `encode should reject trailing root values`() {

        listOf(
            "{} true",
            "{} null",
            "{} []",
            "{} 42",
            "{} trailing"
        ).forEach { content ->

            assertPayloadRejected(content)
        }
    }

    @Test
    fun `encode should reject JSON field injection`() {

        listOf(
            """{},"injected":true""",
            """{}},"diagnostics":[]""",
            """{},"schemaVersion":999"""
        ).forEach { content ->

            assertPayloadRejected(content)
        }
    }

    // ---------------------------------------------------------
    // Duplicate fields
    // ---------------------------------------------------------

    @Test
    fun `encode should reject duplicate root fields`() {

        assertPayloadRejected(
            """{"value":1,"value":2}"""
        )
    }

    @Test
    fun `encode should reject duplicate nested fields`() {

        assertPayloadRejected(
            """{"nested":{"value":1,"value":2}}"""
        )
    }

    @Test
    fun `encode should reject duplicate fields inside arrays`() {

        assertPayloadRejected(
            """{"items":[{"value":1,"value":2}]}"""
        )
    }

    @Test
    fun `encode should reject duplicate escaped field names`() {

        assertPayloadRejected(
            """{"name":1,"n\u0061me":2}"""
        )
    }

    @Test
    fun `encode should reject duplicate supplementary Unicode names`() {

        assertPayloadRejected(
            """{"🚀":1,"\uD83D\uDE80":2}"""
        )
    }

    // ---------------------------------------------------------
    // Unicode and UTF-8
    // ---------------------------------------------------------

    @Test
    fun `encode should reject unescaped control characters`() {

        listOf(
            '\u0000',
            '\u0001',
            '\u001F',
            '\n',
            '\r',
            '\t'
        ).forEach { character ->

            assertPayloadRejected(
                "{\"value\":\"$character\"}"
            )
        }
    }

    @Test
    fun `encode should accept escaped control characters`() {

        assertPayloadAccepted(
            """{"value":"\u0000\n\r\t"}"""
        )
    }

    @Test
    fun `encode should reject malformed literal UTF16`() {

        listOf(
            "\uD800",
            "\uDC00",
            "\uDC00\uD800",
            "\uD800x"
        ).forEach { invalid ->

            assertPayloadRejected(
                "{\"value\":\"$invalid\"}"
            )

            assertPayloadRejected(
                "{\"$invalid\":1}"
            )
        }
    }

    @Test
    fun `encode should reject malformed escaped Unicode`() {

        listOf(
            "\\uD800",
            "\\uDC00",
            "\\uDC00\\uD800",
            "\\uD800\\uD801",
            "\\u123G"
        ).forEach { invalid ->

            assertPayloadRejected(
                "{\"value\":\"$invalid\"}"
            )

            assertPayloadRejected(
                "{\"$invalid\":1}"
            )
        }
    }

    @Test
    fun `encode should accept valid multibyte Unicode`() {

        assertPayloadAccepted(
            """{"message":"Тепловой расчёт 温度"}"""
        )
    }

    @Test
    fun `encode should accept literal supplementary characters`() {

        assertPayloadAccepted(
            """{"message":"Температура 🌡️ 🚀"}"""
        )
    }

    @Test
    fun `encode should accept escaped surrogate pairs`() {

        assertPayloadAccepted(
            """{"value":"\uD83D\uDE80"}"""
        )
    }

    @Test
    fun `encode should reject mixed literal and escaped surrogate pairs`() {

        val high = '\uD83D'
        val low = '\uDE80'

        listOf(
            "$high\\uDE80",
            "\\uD83D$low"
        ).forEach { pair ->

            assertPayloadRejected(
                "{\"value\":\"$pair\"}"
            )
        }
    }

    @Test
    fun `encode should reject leading BOM`() {

        assertPayloadRejected("\uFEFF{}")
    }

    @Test
    fun `encode should accept BOM character inside JSON string`() {

        assertPayloadAccepted(
            "{\"value\":\"\uFEFF\"}"
        )
    }

    // ---------------------------------------------------------
    // UTF-8 byte limits
    // ---------------------------------------------------------

    @Test
    fun `encode should accept payload exactly at configured byte limit`() {

        val content = """{"value":42}"""

        assertPayloadAccepted(
            content = content,
            encoder = CalculationOutputEncoder(
                maxBytes = content.encodeToByteArray().size
            )
        )
    }

    @Test
    fun `encode should reject payload one byte above configured limit`() {

        val content = """{"value":42}"""

        assertPayloadRejected(
            content = content,
            expected = ResponseEncodeError.RESPONSE_TOO_LARGE,
            encoder = CalculationOutputEncoder(
                maxBytes = content.encodeToByteArray().size - 1
            )
        )
    }

    @Test
    fun `encode should count UTF8 bytes instead of UTF16 characters`() {

        val content = """{"value":"Я温🚀"}"""

        val bytes = content.encodeToByteArray().size

        assertTrue(bytes > content.length)

        assertPayloadAccepted(
            content = content,
            encoder = CalculationOutputEncoder(
                maxBytes = bytes
            )
        )

        assertPayloadRejected(
            content = content,
            expected = ResponseEncodeError.RESPONSE_TOO_LARGE,
            encoder = CalculationOutputEncoder(
                maxBytes = bytes - 1
            )
        )
    }

    @Test
    fun `encode should count original JSON whitespace`() {

        val content = " ".repeat(32) + "{}"

        assertPayloadRejected(
            content = content,
            expected = ResponseEncodeError.RESPONSE_TOO_LARGE,
            encoder = CalculationOutputEncoder(
                maxBytes = 2
            )
        )
    }

    @Test
    fun `encode should count original JSON escape sequences`() {

        val content = """{"value":"\u0061"}"""

        assertPayloadRejected(
            content = content,
            expected = ResponseEncodeError.RESPONSE_TOO_LARGE,
            encoder = CalculationOutputEncoder(
                maxBytes = """{"value":"a"}""".length
            )
        )
    }

    @Test
    fun `encode should accept exact protocol maximum payload size`() {

        val limit = ProtocolJsonFactory.MAX_RESPONSE_JSON_BYTES

        val prefix = "{\"value\":\""
        val suffix = "\"}"

        val content = prefix +
                "a".repeat(limit - prefix.length - suffix.length) +
                suffix

        assertEquals(
            limit,
            content.encodeToByteArray().size
        )

        assertPayloadAccepted(content)
    }

    @Test
    fun `encode should reject payload above protocol maximum`() {

        val limit = ProtocolJsonFactory.MAX_RESPONSE_JSON_BYTES

        val prefix = "{\"value\":\""
        val suffix = "\"}"

        val content = prefix +
                "a".repeat(
                    limit - prefix.length - suffix.length + 1
                ) +
                suffix

        assertEquals(
            limit + 1,
            content.encodeToByteArray().size
        )

        assertPayloadRejected(
            content,
            ResponseEncodeError.RESPONSE_TOO_LARGE
        )
    }

    // ---------------------------------------------------------
    // Structural limits
    // ---------------------------------------------------------

    @Test
    fun `encode should accept exact JSON nesting depth limit`() {

        assertPayloadAccepted(
            nestedPayload(
                ProtocolLimits.MAX_JSON_DEPTH - 1
            )
        )
    }

    @Test
    fun `encode should reject exceeded JSON nesting depth`() {

        assertPayloadRejected(
            content = nestedPayload(
                ProtocolLimits.MAX_JSON_DEPTH
            ),
            expected = ResponseEncodeError.RESPONSE_LIMIT_EXCEEDED
        )
    }

    @Test
    fun `encode should not apply request array length limit`() {

        val array = List(
            ProtocolLimits.MAX_PAYLOAD_ARRAY_LENGTH + 1
        ) { "0" }.joinToString(",")

        assertPayloadAccepted(
            """{"values":[$array]}"""
        )
    }

    @Test
    fun `encode should not apply request string length limit`() {

        val value = "a".repeat(
            ProtocolLimits.MAX_PAYLOAD_STRING_LENGTH + 1
        )

        assertPayloadAccepted(
            """{"value":"$value"}"""
        )
    }

    @Test
    fun `encode should not apply request field name length limit`() {

        val name = "a".repeat(
            ProtocolLimits.MAX_PAYLOAD_FIELD_NAME_LENGTH + 1
        )

        assertPayloadAccepted(
            """{"$name":1}"""
        )
    }

    @Test
    fun `encode should not apply request number length limit`() {

        val number = "7".repeat(
            ProtocolLimits.MAX_NUMBER_LENGTH + 1
        )

        assertPayloadAccepted(
            """{"value":$number}"""
        )
    }

    @Test
    fun `encode should not apply request nesting depth limit`() {

        assertPayloadAccepted(
            nestedPayload(
                ProtocolLimits.MAX_PAYLOAD_DEPTH
            )
        )
    }

    @Test
    fun `encode should not apply request payload byte limit`() {

        val content = "{\"value\":\"" +
                "a".repeat(
                    ProtocolLimits.MAX_PAYLOAD_BYTES + 1
                ) +
                "\"}"

        assertTrue(
            content.encodeToByteArray().size >
                    ProtocolLimits.MAX_PAYLOAD_BYTES
        )

        assertPayloadAccepted(content)
    }

    // ---------------------------------------------------------
    // Encoder configuration
    // ---------------------------------------------------------

    @Test
    fun `encoder should reject zero byte limit`() {

        assertFailsWith<IllegalArgumentException> {

            CalculationOutputEncoder(maxBytes = 0)
        }
    }

    @Test
    fun `encoder should reject negative byte limit`() {

        assertFailsWith<IllegalArgumentException> {

            CalculationOutputEncoder(maxBytes = -1)
        }
    }

    @Test
    fun `encoder should reject limit above protocol maximum`() {

        assertFailsWith<IllegalArgumentException> {

            CalculationOutputEncoder(
                maxBytes =
                    ProtocolJsonFactory.MAX_RESPONSE_JSON_BYTES + 1
            )
        }
    }

    @Test
    fun `encoder should accept minimum supported configuration`() {

        val encoder = CalculationOutputEncoder(maxBytes = 1)

        assertPayloadRejected(
            content = "{}",
            expected = ResponseEncodeError.RESPONSE_TOO_LARGE,
            encoder = encoder
        )
    }

    // ---------------------------------------------------------
    // Exception semantics
    // ---------------------------------------------------------

    @Test
    fun `encode should propagate cancellation unchanged`() {

        val exception = CancellationException(
            "Encoding cancelled"
        )

        val fixture = TestModelFixture(
            encodeOutput = { throw exception }
        )

        val actual = assertFailsWith<CancellationException> {

            encoder.encode(executionResult(fixture))
        }

        assertSame(exception, actual)
        assertEquals(1, fixture.outputCodec.encodeCalls)
    }

    @Test
    fun `encode should propagate unexpected exception unchanged`() {

        val exception = IllegalStateException(
            "Unexpected codec exception"
        )

        val fixture = TestModelFixture(
            encodeOutput = { throw exception }
        )

        val actual = assertFailsWith<IllegalStateException> {

            encoder.encode(executionResult(fixture))
        }

        assertSame(exception, actual)
        assertEquals(1, fixture.outputCodec.encodeCalls)
    }

    @Test
    fun `encode should propagate JVM Error unchanged`() {

        val exception = AssertionError(
            "Unexpected JVM error"
        )

        val fixture = TestModelFixture(
            encodeOutput = { throw exception }
        )

        val actual = assertFailsWith<AssertionError> {

            encoder.encode(executionResult(fixture))
        }

        assertSame(exception, actual)
    }

    // ---------------------------------------------------------
    // Interruption semantics
    // ---------------------------------------------------------

    @Test
    fun `encode should reject interrupted thread before codec invocation`() {

        val fixture = TestModelFixture()

        withPreservedInterruptState {

            Thread.currentThread().interrupt()

            assertFailsWith<InterruptedException> {

                encoder.encode(executionResult(fixture))
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(0, fixture.outputCodec.encodeCalls)
            assertNoUnrelatedCalls(fixture)
        }
    }

    @Test
    fun `encode should reject successful codec result after interruption`() {

        val fixture = TestModelFixture(
            encodeOutput = {

                Thread.currentThread().interrupt()

                SnapshotCodecResult.Success(
                    SnapshotPayload(
                        schema = outputSchema,
                        content = "{}"
                    )
                )
            }
        )

        withPreservedInterruptState {

            assertFailsWith<InterruptedException> {

                encoder.encode(executionResult(fixture))
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, fixture.outputCodec.encodeCalls)
        }
    }

    @Test
    fun `encode should reject failed codec result after interruption`() {

        val fixture = TestModelFixture(
            encodeOutput = {

                Thread.currentThread().interrupt()

                SnapshotCodecResult.Failure(
                    SnapshotCodecError.INTERNAL_ERROR,
                    "Codec failure"
                )
            }
        )

        withPreservedInterruptState {

            assertFailsWith<InterruptedException> {

                encoder.encode(executionResult(fixture))
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, fixture.outputCodec.encodeCalls)
        }
    }

    @Test
    fun `encode should restore interrupt flag when codec throws`() {

        val exception = InterruptedException(
            "Codec interrupted"
        )

        val fixture = TestModelFixture(
            encodeOutput = { throw exception }
        )

        withPreservedInterruptState {

            assertFalse(
                Thread.currentThread().isInterrupted
            )

            val actual = assertFailsWith<InterruptedException> {

                encoder.encode(executionResult(fixture))
            }

            assertSame(exception, actual)

            assertTrue(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Test
    fun `encode should remain reusable after interruption is cleared`() {

        val fixture = TestModelFixture()

        val execution = executionResult(fixture)

        withPreservedInterruptState {

            Thread.currentThread().interrupt()

            assertFailsWith<InterruptedException> {

                encoder.encode(execution)
            }

            assertEquals(0, fixture.outputCodec.encodeCalls)

            assertTrue(Thread.interrupted())

            success(encoder.encode(execution))

            assertEquals(1, fixture.outputCodec.encodeCalls)

            assertFalse(
                Thread.currentThread().isInterrupted
            )
        }
    }

    // ---------------------------------------------------------
    // Component isolation
    // ---------------------------------------------------------

    @Test
    fun `encode should not invoke input codec`() {

        val fixture = TestModelFixture(
            decodeInput = {
                error("Input decoding must not be invoked")
            },
            encodeInput = {
                error("Input encoding must not be invoked")
            }
        )

        success(
            encoder.encode(executionResult(fixture))
        )

        assertEquals(0, fixture.inputCodec.decodeCalls)
        assertEquals(0, fixture.inputCodec.encodeCalls)
    }

    @Test
    fun `encode should not invoke output decoding`() {

        val fixture = TestModelFixture(
            decodeOutput = {
                error("Output decoding must not be invoked")
            }
        )

        success(
            encoder.encode(executionResult(fixture))
        )

        assertEquals(0, fixture.outputCodec.decodeCalls)
        assertEquals(1, fixture.outputCodec.encodeCalls)
    }

    @Test
    fun `encode should not repeat physical validation`() {

        val fixture = TestModelFixture(
            validate = {
                error("Physical validation must not be invoked")
            }
        )

        success(
            encoder.encode(executionResult(fixture))
        )

        assertEquals(0, fixture.model.validateCalls)
    }

    @Test
    fun `encode should not repeat calculation`() {

        val fixture = TestModelFixture(
            calculate = {
                error("Calculation must not be invoked")
            }
        )

        success(
            encoder.encode(executionResult(fixture))
        )

        assertEquals(0, fixture.model.calculateCalls)
    }

    // ---------------------------------------------------------
    // Reusability
    // ---------------------------------------------------------

    @Test
    fun `encode should support repeated encoding of same output`() {

        val fixture = TestModelFixture()

        val execution = executionResult(fixture)

        repeat(3) {

            val result = success(
                encoder.encode(execution)
            )

            assertEquals(
                """{"value":84.0}""",
                result.payload.content
            )
        }

        assertEquals(3, fixture.outputCodec.encodeCalls)
        assertNoUnrelatedCalls(fixture)
    }

    @Test
    fun `encode should preserve independent sequential outputs`() {

        val fixture = TestModelFixture()

        listOf(10.0, 20.0, 30.0).forEach { value ->

            val output = TestOutput(value)

            val result = success(
                encoder.encode(
                    executionResult(fixture, output)
                )
            )

            assertEquals(
                """{"value":$value}""",
                result.payload.content
            )
        }

        assertEquals(3, fixture.outputCodec.encodeCalls)
        assertNoUnrelatedCalls(fixture)
    }

    @Test
    fun `encode should remain reusable after codec failure`() {

        val fixture = TestModelFixture(
            encodeOutput = { output ->

                if (output.value < 0.0) {

                    SnapshotCodecResult.Failure(
                        SnapshotCodecError.INVALID_VALUE,
                        "Invalid output"
                    )

                } else {

                    SnapshotCodecResult.Success(
                        SnapshotPayload(
                            schema = outputSchema,
                            content = """{"value":${output.value}}"""
                        )
                    )
                }
            }
        )

        failure(
            encoder.encode(
                executionResult(
                    fixture,
                    TestOutput(-1.0)
                )
            )
        )

        val result = success(
            encoder.encode(
                executionResult(
                    fixture,
                    TestOutput(10.0)
                )
            )
        )

        assertEquals(
            """{"value":10.0}""",
            result.payload.content
        )

        assertEquals(2, fixture.outputCodec.encodeCalls)
    }

    @Test
    fun `encode should remain reusable after invalid JSON`() {

        assertPayloadRejected("[]")

        assertPayloadAccepted(
            """{"value":42}"""
        )
    }

    @Test
    fun `encode should remain reusable after exceeded byte limit`() {

        val encoder = CalculationOutputEncoder(maxBytes = 2)

        assertPayloadRejected(
            content = """{"value":42}""",
            expected = ResponseEncodeError.RESPONSE_TOO_LARGE,
            encoder = encoder
        )

        assertPayloadAccepted(
            content = "{}",
            encoder = encoder
        )
    }

    // ---------------------------------------------------------
    // Generic type safety
    // ---------------------------------------------------------

    @Test
    fun `encode should support heterogeneous model output types`() {

        val fixture = TestModelFixture()

        val alternativeSchema = SnapshotSchema(
            "thermora.alternative.output",
            1
        )

        val model = object :
            CalculationModel<TestInput, AlternativeOutput> {

            override val descriptor =
                CalculationModelDescriptor(
                    id = CalculationModelId("alternative-model"),
                    name = "Alternative Model",
                    version = "1.0.0",
                    description = "Alternative encoding test model"
                )

            override val inputType = TestInput::class

            override val outputType = AlternativeOutput::class

            override fun validate(
                input: TestInput
            ): ValidationReport =
                error("Validation must not be invoked")

            override fun calculate(
                input: TestInput
            ): CalculationResult<AlternativeOutput> =
                error("Calculation must not be invoked")
        }

        val alternativeCodec = RecordingSnapshotCodec(
            schema = alternativeSchema,
            valueType = AlternativeOutput::class,
            decodeBehavior = {
                error("Decoding must not be invoked")
            },
            encodeBehavior = { output ->

                SnapshotCodecResult.Success(
                    SnapshotPayload(
                        schema = alternativeSchema,
                        content = """{"result":"${output.value}"}"""
                    )
                )
            }
        )

        val binding = ModelBinding(
            model = model,
            inputCodec = fixture.inputCodec,
            outputCodec = alternativeCodec
        )

        val alternativeOutput = AlternativeOutput("example")

        val executions:
                List<CalculationExecutionResult.Success<*, *>> =
            listOf(
                executionResult(fixture),
                CalculationExecutionResult.Success(
                    binding = binding,
                    output = alternativeOutput
                )
            )

        val results = executions.map {

            success(encoder.encode(it))
        }

        assertSame(
            fixture.descriptor,
            results[0].descriptor
        )

        assertSame(
            model.descriptor,
            results[1].descriptor
        )

        assertEquals(
            """{"value":84.0}""",
            results[0].payload.content
        )

        assertEquals(
            """{"result":"example"}""",
            results[1].payload.content
        )

        assertSame(
            alternativeOutput,
            alternativeCodec.encodeArguments.single()
        )

        assertEquals(1, fixture.outputCodec.encodeCalls)
        assertEquals(1, alternativeCodec.encodeCalls)
        assertEquals(0, alternativeCodec.decodeCalls)

        assertNoUnrelatedCalls(fixture)
    }

    // ---------------------------------------------------------
    // Concurrent encoding
    // ---------------------------------------------------------

    @Test
    fun `encode should preserve independent concurrent outputs`() {

        val requestCount = 8

        val entered = CountDownLatch(requestCount)
        val release = CountDownLatch(1)

        val outputs = List(requestCount) { index ->

            TestOutput(index.toDouble())
        }

        val fixture = TestModelFixture(
            encodeOutput = { output ->

                entered.countDown()

                check(
                    release.await(10, TimeUnit.SECONDS)
                ) {
                    "Encoding release timed out"
                }

                SnapshotCodecResult.Success(
                    SnapshotPayload(
                        schema = outputSchema,
                        content = """{"value":${output.value}}"""
                    )
                )
            }
        )

        val pool = Executors.newFixedThreadPool(requestCount)

        try {

            val futures = outputs.mapIndexed { index, output ->

                pool.submit<CalculationOutputEncodingResult> {

                    encoder.encode(
                        executionResult(
                            fixture = fixture,
                            output = output,
                            diagnostics = listOf(
                                diagnostic("REQUEST_$index")
                            )
                        )
                    )
                }
            }

            assertTrue(
                entered.await(10, TimeUnit.SECONDS),
                "Not all requests entered encoding"
            )

            release.countDown()

            futures.forEachIndexed { index, future ->

                val result = success(
                    future.get(10, TimeUnit.SECONDS)
                )

                assertEquals(
                    """{"value":${outputs[index].value}}""",
                    result.payload.content
                )

                assertSame(
                    fixture.descriptor,
                    result.descriptor
                )

                assertEquals(
                    "REQUEST_$index",
                    result.diagnostics.single().code
                )
            }

            assertEquals(
                requestCount,
                fixture.outputCodec.encodeCalls
            )

            outputs.forEach { output ->

                assertEquals(
                    1,
                    fixture.outputCodec.encodeArguments.count {
                        it === output
                    }
                )
            }

            assertNoUnrelatedCalls(fixture)

        } finally {

            release.countDown()

            pool.shutdownNow()

            assertTrue(
                pool.awaitTermination(
                    10,
                    TimeUnit.SECONDS
                ),
                "Encoding worker pool did not terminate"
            )
        }
    }

    // ---------------------------------------------------------
    // Test helpers
    // ---------------------------------------------------------

    private fun executionResult(
        fixture: TestModelFixture,
        output: TestOutput = TestOutput(),
        diagnostics: List<Diagnostic> = emptyList()
    ): CalculationExecutionResult.Success<TestInput, TestOutput> =
        CalculationExecutionResult.Success(
            binding = fixture.binding,
            output = output,
            diagnostics = diagnostics
        )

    private fun payloadFixture(
        content: String,
        schema: SnapshotSchema = outputSchema
    ): TestModelFixture =
        TestModelFixture(
            encodeOutput = {

                SnapshotCodecResult.Success(
                    SnapshotPayload(
                        schema = schema,
                        content = content
                    )
                )
            }
        )

    private fun success(
        result: CalculationOutputEncodingResult
    ): CalculationOutputEncodingResult.Success =
        assertIs<CalculationOutputEncodingResult.Success>(
            result
        )

    private fun failure(
        result: CalculationOutputEncodingResult
    ): CalculationOutputEncodingResult.Failure =
        assertIs<CalculationOutputEncodingResult.Failure>(
            result
        )

    private fun assertPayloadAccepted(
        content: String,
        encoder: CalculationOutputEncoder = this.encoder
    ) {

        val fixture = payloadFixture(content)

        val result = success(
            encoder.encode(executionResult(fixture))
        )

        assertEquals(content, result.payload.content)
        assertEquals(outputSchema, result.payload.schema)

        assertEquals(1, fixture.outputCodec.encodeCalls)
        assertNoUnrelatedCalls(fixture)
    }

    private fun assertPayloadRejected(
        content: String,
        expected: ResponseEncodeError =
            ResponseEncodeError.INVALID_RESPONSE,
        encoder: CalculationOutputEncoder = this.encoder
    ) {

        val fixture = payloadFixture(content)

        val result = failure(
            encoder.encode(executionResult(fixture))
        )

        assertEquals(
            CalculationOutputEncodingError.ResponseFailure(
                expected
            ),
            result.error
        )

        assertEquals(1, fixture.outputCodec.encodeCalls)
        assertNoUnrelatedCalls(fixture)
    }

    private fun assertCodecFailure(
        schema: SnapshotSchema,
        expected: SnapshotCodecError,
        content: String = "{}"
    ) {

        val fixture = payloadFixture(
            content = content,
            schema = schema
        )

        val result = failure(
            encoder.encode(executionResult(fixture))
        )

        assertEquals(
            CalculationOutputEncodingError.CodecFailure(
                expected
            ),
            result.error
        )

        assertEquals(1, fixture.outputCodec.encodeCalls)
        assertNoUnrelatedCalls(fixture)
    }

    private fun nestedPayload(
        arrayDepth: Int
    ): String =
        "{\"value\":" +
                "[".repeat(arrayDepth) +
                "0" +
                "]".repeat(arrayDepth) +
                "}"

    private fun assertNoUnrelatedCalls(
        fixture: TestModelFixture
    ) {

        assertEquals(0, fixture.inputCodec.decodeCalls)
        assertEquals(0, fixture.inputCodec.encodeCalls)

        assertEquals(0, fixture.outputCodec.decodeCalls)

        assertEquals(0, fixture.model.validateCalls)
        assertEquals(0, fixture.model.calculateCalls)
    }

    private fun diagnostic(
        code: String
    ): Diagnostic =
        Diagnostic(
            code = code,
            message = "Test diagnostic: $code",
            severity = DiagnosticSeverity.WARNING,
            source = "calculation-output-encoder-test"
        )

    private inline fun withPreservedInterruptState(
        block: () -> Unit
    ) {

        val initiallyInterrupted = Thread.interrupted()

        try {

            block()

        } finally {

            Thread.interrupted()

            if (initiallyInterrupted) {

                Thread.currentThread().interrupt()
            }
        }
    }

    private data class AlternativeOutput(
        val value: String
    ) : CalculationOutput
}
