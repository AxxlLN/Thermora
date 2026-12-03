package com.thermora.cli.execution.response

import com.thermora.cli.diagnostics.SafeErrorReporter
import com.fasterxml.jackson.core.JsonToken
import com.thermora.application.ports.codec.SnapshotCodecError
import com.thermora.application.ports.snapshot.SnapshotPayload
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.calculation.CalculationExecutionResult
import com.thermora.cli.execution.encoding.CalculationOutputEncoder
import com.thermora.cli.execution.encoding.CalculationOutputEncodingError
import com.thermora.cli.execution.encoding.CalculationOutputEncodingResult
import com.thermora.cli.execution.error.MappedError
import com.thermora.cli.protocol.ProtocolLimits
import com.thermora.cli.protocol.error.ProtocolError
import com.thermora.cli.protocol.error.ProtocolErrorCode
import com.thermora.cli.protocol.error.ProtocolErrorStage
import com.thermora.cli.protocol.json.JsonDataBuilder
import com.thermora.cli.protocol.json.ProtocolJsonFactory
import com.thermora.cli.protocol.json.ResponseEncodeError
import com.thermora.cli.protocol.response.ResponseEnvelope
import com.thermora.cli.transport.BoundedOutputWriter
import com.thermora.cli.testing.TestModelFixture
import com.thermora.cli.testing.TestOutput
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import com.thermora.foundation.common.result.CalculationResult
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CalculationResponseMapperTest {

    private val mapper = CalculationResponseMapper()

    private val fixture = TestModelFixture()

    // Successful responses

    @Test
    fun `should map successful calculation to success response`() {

        val mapped = mapper.mapSuccess(
            requestId = REQUEST_ID,
            result = encodedSuccess()
        )

        val response = assertIs<ResponseEnvelope.Success>(
            mapped.response
        )

        assertEquals(
            CliExitCode.SUCCESS,
            mapped.intendedExit
        )

        assertEquals(REQUEST_ID, response.requestId)
        assertEquals(1, response.protocolVersion)
        assertTrue(response.diagnostics.isEmpty())
    }

    @Test
    fun `should preserve model and schema metadata`() {

        val response = successResponse(
            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = encodedSuccess()
            )
        )

        ProtocolJsonFactory
            .createResponseDataParser(response.data)
            .use { parser ->

                assertEquals(
                    JsonToken.START_OBJECT,
                    parser.nextToken()
                )

                assertEquals(
                    JsonToken.FIELD_NAME,
                    parser.nextToken()
                )
                assertEquals("modelId", parser.currentName())

                assertEquals(
                    JsonToken.VALUE_STRING,
                    parser.nextToken()
                )
                assertEquals(
                    fixture.descriptor.id.value,
                    parser.text
                )

                assertEquals(
                    JsonToken.FIELD_NAME,
                    parser.nextToken()
                )
                assertEquals(
                    "modelVersion",
                    parser.currentName()
                )

                assertEquals(
                    JsonToken.VALUE_STRING,
                    parser.nextToken()
                )
                assertEquals(
                    fixture.descriptor.version,
                    parser.text
                )

                assertEquals(
                    JsonToken.FIELD_NAME,
                    parser.nextToken()
                )
                assertEquals("output", parser.currentName())

                assertEquals(
                    JsonToken.START_OBJECT,
                    parser.nextToken()
                )

                assertEquals(
                    JsonToken.FIELD_NAME,
                    parser.nextToken()
                )
                assertEquals(
                    "schemaId",
                    parser.currentName()
                )

                assertEquals(
                    JsonToken.VALUE_STRING,
                    parser.nextToken()
                )
                assertEquals(
                    fixture.outputSchema.id,
                    parser.text
                )

                assertEquals(
                    JsonToken.FIELD_NAME,
                    parser.nextToken()
                )
                assertEquals(
                    "schemaVersion",
                    parser.currentName()
                )

                assertEquals(
                    JsonToken.VALUE_NUMBER_INT,
                    parser.nextToken()
                )
                assertEquals(
                    fixture.outputSchema.version,
                    parser.intValue
                )

                assertEquals(
                    JsonToken.FIELD_NAME,
                    parser.nextToken()
                )
                assertEquals(
                    "payload",
                    parser.currentName()
                )

                assertEquals(
                    JsonToken.START_OBJECT,
                    parser.nextToken()
                )

                parser.skipChildren()

                assertEquals(
                    JsonToken.END_OBJECT,
                    parser.nextToken()
                )

                assertEquals(
                    JsonToken.END_OBJECT,
                    parser.nextToken()
                )

                assertNull(parser.nextToken())
            }
    }

    @Test
    fun `should embed payload as object instead of string`() {

        val response = successResponse(
            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = encodedSuccess(
                    json = """{"value":84.0}"""
                )
            )
        )

        assertTrue(
            response.data.contains(
                "\"payload\":{\"value\":84.0}"
            )
        )

        assertFalse(
            response.data.contains(
                "\"payload\":\""
            )
        )
    }

    @Test
    fun `should preserve nested payload structure`() {

        val json =
            """{"nested":{"values":[1,2,3],"enabled":true}}"""

        val response = successResponse(
            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = encodedSuccess(json)
            )
        )

        assertTrue(
            response.data.contains(
                "\"payload\":$json"
            )
        )
    }

    @Test
    fun `should preserve numeric lexical representation`() {

        val json =
            """{"a":1.2300,"b":1e+100,"c":-0.0,"d":1e10000}"""

        val response = successResponse(
            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = encodedSuccess(json)
            )
        )

        assertTrue(
            response.data.contains(
                "\"payload\":$json"
            )
        )
    }

    @Test
    fun `should preserve escaped payload representation`() {

        val json =
            """{"value":"\u0041\n\uD83D\uDE00"}"""

        val response = successResponse(
            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = encodedSuccess(json)
            )
        )

        assertTrue(
            response.data.contains(
                "\"payload\":$json"
            )
        )
    }

    @Test
    fun `should support empty output object`() {

        val response = successResponse(
            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = encodedSuccess("{}")
            )
        )

        assertTrue(
            response.data.contains("\"payload\":{}")
        )
    }

    @Test
    fun `should support Unicode output content`() {

        val json = """{"value":"Температура😀"}"""

        val response = successResponse(
            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = encodedSuccess(json)
            )
        )

        assertTrue(
            response.data.contains(
                "\"payload\":$json"
            )
        )
    }

    @Test
    fun `should accept actual output encoder result`() {

        val encoded = CalculationOutputEncoder().encode(
            CalculationExecutionResult.Success(
                binding = fixture.binding,
                output = TestOutput()
            )
        )

        val success =
            assertIs<CalculationOutputEncodingResult.Success>(
                encoded
            )

        val mapped = mapper.mapSuccess(
            requestId = REQUEST_ID,
            result = success
        )

        assertEquals(
            CliExitCode.SUCCESS,
            mapped.intendedExit
        )

        assertIs<ResponseEnvelope.Success>(
            mapped.response
        )
    }

    // Calculation failure mapping

    @Test
    fun `should map physical failure to calculation failure`() {

        val mapped = mapper.mapCalculationFailure(
            requestId = REQUEST_ID,
            result = calculationFailure(
                diagnostic("PHYSICAL_MODEL_FAILURE")
            )
        )

        assertCalculationFailure(mapped)
    }

    @Test
    fun `should map empty Core failure to calculation failure`() {

        assertCalculationFailure(
            mapper.mapCalculationFailure(
                requestId = REQUEST_ID,
                result = calculationFailure()
            )
        )
    }

    @Test
    fun `should map numerical failure to calculation failure`() {

        assertCalculationFailure(
            mapper.mapCalculationFailure(
                requestId = REQUEST_ID,
                result = calculationFailure(
                    diagnostic("NUMERICAL_NON_CONVERGENCE")
                )
            )
        )
    }

    @Test
    fun `should map every reserved Core error to internal failure`() {

        reservedCodes.forEach { code ->

            val mapped = mapper.mapCalculationFailure(
                requestId = REQUEST_ID,
                result = calculationFailure(
                    diagnostic(code)
                )
            )

            assertInternalFailure(mapped)
        }
    }

    @Test
    fun `should not classify reserved warning as internal failure`() {

        reservedCodes.forEach { code ->

            assertCalculationFailure(
                mapper.mapCalculationFailure(
                    requestId = REQUEST_ID,
                    result = calculationFailure(
                        diagnostic(
                            code,
                            DiagnosticSeverity.WARNING
                        )
                    )
                )
            )
        }
    }

    @Test
    fun `should not classify reserved info as internal failure`() {

        reservedCodes.forEach { code ->

            assertCalculationFailure(
                mapper.mapCalculationFailure(
                    requestId = REQUEST_ID,
                    result = calculationFailure(
                        diagnostic(
                            code,
                            DiagnosticSeverity.INFO
                        )
                    )
                )
            )
        }
    }

    @Test
    fun `should prioritize internal error in mixed diagnostics`() {

        val physical = diagnostic(
            "PHYSICAL_MODEL_FAILURE"
        )

        val internal = diagnostic(
            "CALCULATION_EXECUTION_FAILED"
        )

        val warning = diagnostic(
            "MODEL_WARNING",
            DiagnosticSeverity.WARNING
        )

        listOf(
            listOf(physical, internal, warning),
            listOf(internal, warning, physical),
            listOf(warning, physical, internal)
        ).forEach { diagnostics ->

            val mapped = mapper.mapCalculationFailure(
                requestId = REQUEST_ID,
                result = calculationFailure(
                    *diagnostics.toTypedArray()
                )
            )

            assertInternalFailure(mapped)
        }
    }

    @Test
    fun `should preserve original calculation diagnostics`() {

        val original = diagnostic(
            "CALCULATION_EXECUTION_FAILED"
        )

        val result = calculationFailure(original)

        mapper.mapCalculationFailure(
            requestId = REQUEST_ID,
            result = result
        )

        assertSame(
            original,
            result.diagnostics.single()
        )

        assertEquals(
            "CALCULATION_EXECUTION_FAILED",
            original.code
        )

        assertEquals(
            SECRET,
            original.message
        )

        assertEquals(
            SECRET,
            original.source
        )

        assertEquals(
            mapOf("secret" to SECRET),
            original.details
        )
    }

    // Encoding failure mapping

    @Test
    fun `should map every codec error to output encoding failure`() {

        SnapshotCodecError.entries.forEach { error ->

            val mapped = mapper.mapEncodingFailure(
                requestId = REQUEST_ID,
                result = encodingFailure(
                    CalculationOutputEncodingError
                        .CodecFailure(error)
                )
            )

            assertOutputEncodingFailure(mapped)
        }
    }

    @Test
    fun `should map invalid response to output encoding failure`() {

        assertOutputEncodingFailure(
            mapper.mapEncodingFailure(
                requestId = REQUEST_ID,
                result = responseFailure(
                    ResponseEncodeError.INVALID_RESPONSE
                )
            )
        )
    }

    @Test
    fun `should map structural limit failure to output encoding failure`() {

        assertOutputEncodingFailure(
            mapper.mapEncodingFailure(
                requestId = REQUEST_ID,
                result = responseFailure(
                    ResponseEncodeError.RESPONSE_LIMIT_EXCEEDED
                )
            )
        )
    }

    @Test
    fun `should map response size failure to response too large`() {

        assertResponseTooLarge(
            mapper.mapEncodingFailure(
                requestId = REQUEST_ID,
                result = responseFailure(
                    ResponseEncodeError.RESPONSE_TOO_LARGE
                )
            )
        )
    }

    @Test
    fun `encoding failure classification should not depend on calculation diagnostics`() {

        val result = encodingFailure(
            error = CalculationOutputEncodingError
                .CodecFailure(
                    SnapshotCodecError.INVALID_VALUE
                ),
            diagnostics = listOf(
                diagnostic(
                    "CALCULATION_EXECUTION_FAILED"
                )
            )
        )

        assertOutputEncodingFailure(
            mapper.mapEncodingFailure(
                requestId = REQUEST_ID,
                result = result
            )
        )
    }

    // Already classified failures

    @Test
    fun `should preserve classified protocol error identity`() {

        val error = ProtocolError(
            stage = ProtocolErrorStage.INTERNAL,
            code = ProtocolErrorCode.INTERNAL_ERROR,
            message = "An internal error occurred"
        )

        val mapped = mapper.mapFailure(
            requestId = REQUEST_ID,
            failure = MappedError(
                error = error,
                exitCode = CliExitCode.INTERNAL_ERROR
            )
        )

        val response = failureResponse(mapped)

        assertSame(error, response.error)
        assertEquals(REQUEST_ID, response.requestId)

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            mapped.intendedExit
        )
    }

    @Test
    fun `should support null trusted request identifier`() {

        val mapped = mapper.mapFailure(
            requestId = null,
            failure = classifiedFailure()
        )

        assertNull(
            failureResponse(mapped).requestId
        )
    }

    @Test
    fun `should preserve invalid request exit code`() {

        val error = ProtocolError(
            stage = ProtocolErrorStage.PROTOCOL,
            code = ProtocolErrorCode.INVALID_JSON,
            message = "Invalid request JSON"
        )

        val mapped = mapper.mapFailure(
            requestId = null,
            failure = MappedError(
                error = error,
                exitCode = CliExitCode.INVALID_REQUEST
            )
        )

        assertSame(
            error,
            failureResponse(mapped).error
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            mapped.intendedExit
        )
    }

    @Test
    fun `should reject inconsistent classified failure exit code`() {

        assertFailsWith<IllegalArgumentException> {

            mapper.mapFailure(
                requestId = REQUEST_ID,
                failure = classifiedFailure().copy(
                    exitCode = CliExitCode.SUCCESS
                )
            )
        }
    }

    // Public diagnostic projection

    @Test
    fun `should sanitize unknown diagnostics on success`() {

        val mapped = mapper.mapSuccess(
            requestId = REQUEST_ID,
            result = encodedSuccess(
                diagnostics = listOf(
                    diagnostic(
                        "UNKNOWN_PRIVATE_DIAGNOSTIC",
                        DiagnosticSeverity.WARNING
                    )
                )
            )
        )

        assertUnclassified(
            diagnostic = successResponse(mapped)
                .diagnostics.single(),
            severity = DiagnosticSeverity.WARNING
        )
    }

    @Test
    fun `should sanitize unknown diagnostics on calculation failure`() {

        val mapped = mapper.mapCalculationFailure(
            requestId = REQUEST_ID,
            result = calculationFailure(
                diagnostic("UNKNOWN_PRIVATE_DIAGNOSTIC")
            )
        )

        assertUnclassified(
            diagnostic = failureResponse(mapped)
                .diagnostics.single(),
            severity = DiagnosticSeverity.ERROR
        )
    }

    @Test
    fun `should sanitize unknown diagnostics on encoding failure`() {

        val mapped = mapper.mapEncodingFailure(
            requestId = REQUEST_ID,
            result = encodingFailure(
                error = CalculationOutputEncodingError
                    .CodecFailure(
                        SnapshotCodecError.INVALID_VALUE
                    ),
                diagnostics = listOf(
                    diagnostic("UNKNOWN_PRIVATE_DIAGNOSTIC")
                )
            )
        )

        assertUnclassified(
            diagnostic = failureResponse(mapped)
                .diagnostics.single(),
            severity = DiagnosticSeverity.ERROR
        )
    }

    @Test
    fun `should sanitize diagnostics on classified failure`() {

        val mapped = mapper.mapFailure(
            requestId = REQUEST_ID,
            failure = classifiedFailure(),
            diagnostics = listOf(
                diagnostic("UNKNOWN_PRIVATE_DIAGNOSTIC")
            )
        )

        assertUnclassified(
            diagnostic = failureResponse(mapped)
                .diagnostics.single(),
            severity = DiagnosticSeverity.ERROR
        )
    }

    @Test
    fun `should preserve diagnostic order and severity`() {

        val diagnostics = listOf(
            diagnostic(
                "PRIVATE_INFO",
                DiagnosticSeverity.INFO
            ),
            diagnostic(
                "PRIVATE_WARNING",
                DiagnosticSeverity.WARNING
            ),
            diagnostic(
                "PRIVATE_ERROR",
                DiagnosticSeverity.ERROR
            )
        )

        val mapped = mapper.mapCalculationFailure(
            requestId = REQUEST_ID,
            result = calculationFailure(
                *diagnostics.toTypedArray()
            )
        )

        val projected =
            failureResponse(mapped).diagnostics

        assertEquals(3, projected.size)

        assertEquals(
            listOf(
                DiagnosticSeverity.INFO,
                DiagnosticSeverity.WARNING,
                DiagnosticSeverity.ERROR
            ),
            projected.map { it.severity }
        )
    }

    @Test
    fun `should preserve duplicate diagnostics`() {

        val warning = diagnostic(
            "PRIVATE_WARNING",
            DiagnosticSeverity.WARNING
        )

        val mapped = mapper.mapSuccess(
            requestId = REQUEST_ID,
            result = encodedSuccess(
                diagnostics = listOf(
                    warning,
                    warning,
                    warning
                )
            )
        )

        val projected =
            successResponse(mapped).diagnostics

        assertEquals(3, projected.size)

        projected.forEach {

            assertUnclassified(
                diagnostic = it,
                severity = DiagnosticSeverity.WARNING
            )
        }
    }

    @Test
    fun `should expose immutable response diagnostics`() {

        val mapped = mapper.mapSuccess(
            requestId = REQUEST_ID,
            result = encodedSuccess(
                diagnostics = listOf(
                    diagnostic("PRIVATE_WARNING")
                )
            )
        )

        val diagnostics =
            successResponse(mapped).diagnostics

        assertFailsWith<UnsupportedOperationException> {

            (diagnostics as MutableList<Diagnostic>).clear()
        }
    }

    @Test
    fun `should not expose original internal diagnostic content`() {

        val mapped = mapper.mapCalculationFailure(
            requestId = REQUEST_ID,
            result = calculationFailure(
                diagnostic(
                    "CALCULATION_EXECUTION_FAILED"
                )
            )
        )

        assertInternalFailure(mapped)

        val response = failureResponse(mapped)

        response.diagnostics.forEach { diagnostic ->

            assertFalse(
                diagnostic.message.contains(SECRET)
            )

            assertFalse(
                diagnostic.source?.contains(SECRET) == true
            )

            assertFalse(
                diagnostic.details.values.any {
                    it.contains(SECRET)
                }
            )
        }
    }

    // Independent payload validation

    @Test
    fun `should reject forged success containing array root`() {

        assertRejectedPayload("[]")
    }

    @Test
    fun `should reject forged success containing primitive root`() {

        listOf(
            "null",
            "true",
            "42",
            "\"value\""
        ).forEach(::assertRejectedPayload)
    }

    @Test
    fun `should reject forged success containing malformed JSON`() {

        assertRejectedPayload(
            """{"value":}"""
        )
    }

    @Test
    fun `should reject forged success containing multiple roots`() {

        assertRejectedPayload("{} {}")
    }

    @Test
    fun `should reject forged success containing trailing content`() {

        assertRejectedPayload("{} trailing")
    }

    @Test
    fun `should reject sibling field injection into output object`() {

        assertRejectedPayload(
            """{},"injected":true"""
        )
    }

    @Test
    fun `should reject duplicate payload fields`() {

        assertRejectedPayload(
            """{"value":1,"value":2}"""
        )
    }

    @Test
    fun `should reject nested duplicate payload fields`() {

        assertRejectedPayload(
            """{"nested":{"value":1,"value":2}}"""
        )
    }

    @Test
    fun `should reject escaped duplicate payload fields`() {

        assertRejectedPayload(
            """{"value":1,"\u0076alue":2}"""
        )
    }

    @Test
    fun `should reject invalid literal Unicode in forged payload`() {

        assertRejectedPayload(
            "{\"value\":\"\uD800\"}"
        )
    }

    @Test
    fun `should reject invalid escaped Unicode in forged payload`() {

        assertRejectedPayload(
            """{"value":"\uD800"}"""
        )
    }

    @Test
    fun `should reject leading byte order mark in forged payload`() {

        assertRejectedPayload("\uFEFF{}")
    }

    @Test
    fun `should reject forged payload above response byte limit`() {

        val json = "{}" + " ".repeat(
            ProtocolJsonFactory.MAX_RESPONSE_JSON_BYTES
        )

        val mapped = mapper.mapSuccess(
            requestId = REQUEST_ID,
            result = encodedSuccess(json)
        )

        assertResponseTooLarge(mapped)

        assertTrue(
            failureResponse(mapped).diagnostics.isEmpty()
        )
    }

    @Test
    fun `should reject forged payload above structural depth limit`() {

        val json = nestedObject(
            ProtocolLimits.MAX_JSON_DEPTH + 1
        )

        assertRejectedPayload(json)
    }

    @Test
    fun `should deliver public diagnostics when independent payload validation fails`() {

        val mapped = mapper.mapSuccess(
            requestId = REQUEST_ID,
            result = encodedSuccess(
                json = """{},"injected":true""",
                diagnostics = originalDiagnostics()
            )
        )

        assertOutputEncodingFailure(mapped)

        assertDeliveredDiagnostics(mapped)
    }

    // Response data builder limits

    @Test
    fun `should map data builder byte limit failure`() {

        val limitedMapper = CalculationResponseMapper(
            dataBuilder = JsonDataBuilder(
                maxBytes = 16
            )
        )

        val mapped = limitedMapper.mapSuccess(
            requestId = REQUEST_ID,
            result = encodedSuccess()
        )

        assertResponseTooLarge(mapped)
    }

    @Test
    fun `should accept data object at exact byte limit`() {

        val result = encodedSuccess(
            """{"value":"Температура😀"}"""
        )

        val initial = successResponse(
            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = result
            )
        )

        val exactBytes = initial.data.toByteArray(
            Charsets.UTF_8
        ).size

        val limitedMapper = CalculationResponseMapper(
            dataBuilder = JsonDataBuilder(
                maxBytes = exactBytes
            )
        )

        val response = successResponse(
            limitedMapper.mapSuccess(
                requestId = REQUEST_ID,
                result = result
            )
        )

        assertEquals(initial.data, response.data)
    }

    @Test
    fun `should reject data object one byte above limit`() {

        val result = encodedSuccess()

        val initial = successResponse(
            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = result
            )
        )

        val bytes = initial.data.toByteArray(
            Charsets.UTF_8
        ).size

        val limitedMapper = CalculationResponseMapper(
            dataBuilder = JsonDataBuilder(
                maxBytes = bytes - 1
            )
        )

        assertResponseTooLarge(
            limitedMapper.mapSuccess(
                requestId = REQUEST_ID,
                result = result
            )
        )
    }

    @Test
    fun `should deliver public diagnostics when enclosing data exceeds depth`() {

        for (depth in ProtocolLimits.MAX_JSON_DEPTH - 1..ProtocolLimits.MAX_JSON_DEPTH) {
            val mapped = mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = encodedSuccess(
                    nestedObject(depth),
                    diagnostics = originalDiagnostics()
                )
            )

            assertOutputEncodingFailure(mapped)
            assertDeliveredDiagnostics(mapped)
        }
    }

    @Test
    fun `should accept payload at maximum data nesting depth`() {

        val result = encodedSuccess(
            nestedObject(
                ProtocolLimits.MAX_JSON_DEPTH - 2
            )
        )

        assertIs<ResponseEnvelope.Success>(
            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = result
            ).response
        )
    }

    @Test
    fun `should deliver public diagnostics when data construction exceeds byte limit`() {

        val limitedMapper = CalculationResponseMapper(
            dataBuilder = JsonDataBuilder(
                maxBytes = 16
            )
        )

        val mapped = limitedMapper.mapSuccess(
            requestId = REQUEST_ID,
            result = encodedSuccess(
                diagnostics = originalDiagnostics()
            )
        )

        assertResponseTooLarge(mapped)

        assertDeliveredDiagnostics(mapped)
    }

    @Test
    fun `should retain original byte error when diagnostic count requires fallback`() {
        val mapped = CalculationResponseMapper(JsonDataBuilder(maxBytes = 16))
            .mapSuccess(
                requestId = REQUEST_ID,
                result = encodedSuccess(
                    diagnostics = List(ProtocolLimits.MAX_DIAGNOSTICS + 1) {
                        diagnostic("PRIVATE_WARNING", DiagnosticSeverity.WARNING)
                    }
                )
            )

        assertResponseTooLarge(mapped)
        assertEquals(ProtocolLimits.MAX_DIAGNOSTICS + 1, mapped.response.diagnostics.size)
        assertDeliveredFailure(mapped, diagnosticsJson = "[]")
    }

    @Test
    fun `should retain original encoding error when diagnostics exceed transport byte budget`() {
        val mapped = mapper.mapSuccess(
            requestId = REQUEST_ID,
            result = encodedSuccess(
                json = """{},"injected":true""",
                diagnostics = originalDiagnostics()
            )
        )

        assertOutputEncodingFailure(mapped)
        assertEquals(2, mapped.response.diagnostics.size)
        assertDeliveredFailure(mapped, diagnosticsJson = "[]", maxBytes = 256)
    }

    // Responsibility boundaries

    @Test
    fun `mapping should not execute model or invoke codecs`() {

        mapper.mapSuccess(
            requestId = REQUEST_ID,
            result = encodedSuccess()
        )

        mapper.mapCalculationFailure(
            requestId = REQUEST_ID,
            result = calculationFailure(
                diagnostic("MODEL_FAILURE")
            )
        )

        mapper.mapEncodingFailure(
            requestId = REQUEST_ID,
            result = responseFailure(
                ResponseEncodeError.INVALID_RESPONSE
            )
        )

        assertEquals(0, fixture.model.validateCalls)
        assertEquals(0, fixture.model.calculateCalls)

        assertEquals(0, fixture.inputCodec.encodeCalls)
        assertEquals(0, fixture.inputCodec.decodeCalls)

        assertEquals(0, fixture.outputCodec.encodeCalls)
        assertEquals(0, fixture.outputCodec.decodeCalls)
    }

    @Test
    fun `mapping should not encode model output again`() {

        val encoded = assertIs<
                CalculationOutputEncodingResult.Success
                >(
            CalculationOutputEncoder().encode(
                CalculationExecutionResult.Success(
                    binding = fixture.binding,
                    output = TestOutput()
                )
            )
        )

        assertEquals(
            1,
            fixture.outputCodec.encodeCalls
        )

        repeat(16) {

            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = encoded
            )
        }

        assertEquals(
            1,
            fixture.outputCodec.encodeCalls
        )
    }

    // Interruption semantics

    @Test
    fun `success mapping should propagate interruption`() {

        assertInterrupted {

            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = encodedSuccess()
            )
        }
    }

    @Test
    fun `calculation failure mapping should propagate interruption`() {

        assertInterrupted {

            mapper.mapCalculationFailure(
                requestId = REQUEST_ID,
                result = calculationFailure()
            )
        }
    }

    @Test
    fun `encoding failure mapping should propagate interruption`() {

        assertInterrupted {

            mapper.mapEncodingFailure(
                requestId = REQUEST_ID,
                result = responseFailure(
                    ResponseEncodeError.INVALID_RESPONSE
                )
            )
        }
    }

    @Test
    fun `classified failure mapping should propagate interruption`() {

        assertInterrupted {

            mapper.mapFailure(
                requestId = REQUEST_ID,
                failure = classifiedFailure()
            )
        }
    }

    @Test
    fun `mapper should remain usable after interruption`() {

        assertInterrupted {

            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = encodedSuccess()
            )
        }

        assertIs<ResponseEnvelope.Success>(
            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = encodedSuccess()
            ).response
        )
    }

    // Reuse and concurrency

    @Test
    fun `mapper should remain usable after invalid payload`() {

        assertRejectedPayload(
            """{},"injected":true"""
        )

        assertIs<ResponseEnvelope.Success>(
            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = encodedSuccess()
            ).response
        )
    }

    @Test
    fun `mapping should be deterministic`() {

        val result = encodedSuccess(
            diagnostics = listOf(
                diagnostic(
                    "PRIVATE_WARNING",
                    DiagnosticSeverity.WARNING
                )
            )
        )

        val first = successResponse(
            mapper.mapSuccess(
                requestId = REQUEST_ID,
                result = result
            )
        )

        repeat(128) {

            val next = successResponse(
                mapper.mapSuccess(
                    requestId = REQUEST_ID,
                    result = result
                )
            )

            assertEquals(first.data, next.data)

            assertEquals(
                first.requestId,
                next.requestId
            )

            assertEquals(
                first.diagnostics,
                next.diagnostics
            )
        }
    }

    @Test
    fun `should support concurrent mapping operations`() {

        val executor = Executors.newFixedThreadPool(8)

        try {

            val tasks = (0 until 256).map { index ->

                Callable {

                    val requestId = "request-$index"

                    val mapped = when (index % 4) {

                        0 -> mapper.mapSuccess(
                            requestId = requestId,
                            result = encodedSuccess(
                                """{"value":$index}"""
                            )
                        )

                        1 -> mapper.mapCalculationFailure(
                            requestId = requestId,
                            result = calculationFailure(
                                diagnostic("MODEL_FAILURE")
                            )
                        )

                        2 -> mapper.mapEncodingFailure(
                            requestId = requestId,
                            result = responseFailure(
                                ResponseEncodeError.RESPONSE_TOO_LARGE
                            )
                        )

                        else -> mapper.mapFailure(
                            requestId = requestId,
                            failure = classifiedFailure()
                        )
                    }

                    assertEquals(
                        requestId,
                        mapped.response.requestId
                    )

                    when (index % 4) {

                        0 -> {

                            assertEquals(
                                CliExitCode.SUCCESS,
                                mapped.intendedExit
                            )

                            assertTrue(
                                successResponse(mapped)
                                    .data.contains(
                                        "\"payload\":{\"value\":$index}"
                                    )
                            )
                        }

                        1 -> assertEquals(
                            CliExitCode.CALCULATION_FAILED,
                            mapped.intendedExit
                        )

                        else -> assertEquals(
                            CliExitCode.INTERNAL_ERROR,
                            mapped.intendedExit
                        )
                    }
                }
            }

            val futures = executor.invokeAll(
                tasks,
                10,
                TimeUnit.SECONDS
            )

            futures.forEach { future ->

                assertTrue(!future.isCancelled)

                future.get()
            }

        } finally {

            executor.shutdownNow()

            assertTrue(
                executor.awaitTermination(
                    5,
                    TimeUnit.SECONDS
                )
            )
        }
    }

    // Test helpers

    private fun encodedSuccess(
        json: String = """{"value":84.0}""",
        diagnostics: List<Diagnostic> = emptyList()
    ): CalculationOutputEncodingResult.Success =

        CalculationOutputEncodingResult.Success(
            descriptor = fixture.descriptor,
            payload = SnapshotPayload(
                schema = fixture.outputSchema,
                content = json
            ),
            diagnostics = diagnostics
        )

    private fun calculationFailure(
        vararg diagnostics: Diagnostic
    ): CalculationExecutionResult.Failure =

        CalculationExecutionResult.Failure(
            failure = CalculationResult.Failure(
                diagnostics.toList()
            )
        )

    private fun encodingFailure(
        error: CalculationOutputEncodingError,
        diagnostics: List<Diagnostic> = emptyList()
    ): CalculationOutputEncodingResult.Failure =

        CalculationOutputEncodingResult.Failure(
            error = error,
            diagnostics = diagnostics
        )

    private fun responseFailure(
        error: ResponseEncodeError
    ): CalculationOutputEncodingResult.Failure =

        encodingFailure(
            CalculationOutputEncodingError
                .ResponseFailure(error)
        )

    private fun classifiedFailure(): MappedError =

        MappedError(
            error = ProtocolError(
                stage = ProtocolErrorStage.INTERNAL,
                code = ProtocolErrorCode.INTERNAL_ERROR,
                message = "An internal error occurred"
            ),
            exitCode = CliExitCode.INTERNAL_ERROR
        )

    private fun diagnostic(
        code: String,
        severity: DiagnosticSeverity =
            DiagnosticSeverity.ERROR
    ): Diagnostic =

        Diagnostic(
            code = code,
            message = SECRET,
            severity = severity,
            source = SECRET,
            details = mapOf(
                "secret" to SECRET
            )
        )

    private fun successResponse(
        mapped: MappedCalculationResponse
    ): ResponseEnvelope.Success =

        assertIs<ResponseEnvelope.Success>(
            mapped.response
        )

    private fun failureResponse(
        mapped: MappedCalculationResponse
    ): ResponseEnvelope.Failure =

        assertIs<ResponseEnvelope.Failure>(
            mapped.response
        )

    private fun assertCalculationFailure(
        mapped: MappedCalculationResponse
    ) {

        assertFailure(
            mapped = mapped,
            stage = ProtocolErrorStage.CALCULATION,
            code = ProtocolErrorCode.CALCULATION_FAILED,
            message = "Calculation could not be completed",
            exitCode = CliExitCode.CALCULATION_FAILED
        )
    }

    private fun assertInternalFailure(
        mapped: MappedCalculationResponse
    ) {

        assertFailure(
            mapped = mapped,
            stage = ProtocolErrorStage.INTERNAL,
            code = ProtocolErrorCode.INTERNAL_ERROR,
            message = "An internal error occurred",
            exitCode = CliExitCode.INTERNAL_ERROR
        )
    }

    private fun assertOutputEncodingFailure(
        mapped: MappedCalculationResponse
    ) {

        assertFailure(
            mapped = mapped,
            stage = ProtocolErrorStage.OUTPUT,
            code = ProtocolErrorCode.OUTPUT_ENCODING_FAILED,
            message = "Response could not be encoded",
            exitCode = CliExitCode.INTERNAL_ERROR
        )
    }

    private fun assertResponseTooLarge(
        mapped: MappedCalculationResponse
    ) {

        assertFailure(
            mapped = mapped,
            stage = ProtocolErrorStage.OUTPUT,
            code = ProtocolErrorCode.RESPONSE_TOO_LARGE,
            message = "Response exceeds the UTF-8 byte limit",
            exitCode = CliExitCode.INTERNAL_ERROR
        )
    }

    private fun assertFailure(
        mapped: MappedCalculationResponse,
        stage: ProtocolErrorStage,
        code: ProtocolErrorCode,
        message: String,
        exitCode: CliExitCode
    ) {

        val response = failureResponse(mapped)

        assertEquals(1, response.protocolVersion)
        assertEquals(REQUEST_ID, response.requestId)

        assertEquals(stage, response.error.stage)
        assertEquals(code, response.error.code)
        assertEquals(message, response.error.message)

        assertEquals(exitCode, mapped.intendedExit)
    }

    private fun assertUnclassified(
        diagnostic: Diagnostic,
        severity: DiagnosticSeverity
    ) {

        assertEquals(
            "UNCLASSIFIED_DIAGNOSTIC",
            diagnostic.code
        )

        assertEquals(
            "An unclassified diagnostic was reported.",
            diagnostic.message
        )

        assertEquals(
            severity,
            diagnostic.severity
        )

        assertNull(diagnostic.source)

        assertTrue(
            diagnostic.details.isEmpty()
        )
    }

    private fun assertRejectedPayload(json: String) {

        val mapped = mapper.mapSuccess(
            requestId = REQUEST_ID,
            result = encodedSuccess(json)
        )

        assertOutputEncodingFailure(mapped)
    }

    private fun originalDiagnostics(): List<Diagnostic> = listOf(
        diagnostic("CALCULATION_EXECUTION_FAILED", DiagnosticSeverity.WARNING),
        diagnostic("PRIVATE_WARNING", DiagnosticSeverity.ERROR)
    )

    private fun assertDeliveredDiagnostics(mapped: MappedCalculationResponse) {
        val diagnostics = mapped.response.diagnostics
        assertEquals(
            listOf(
                Diagnostic(
                    code = "CALCULATION_EXECUTION_FAILED",
                    message = "Calculation could not be completed.",
                    severity = DiagnosticSeverity.WARNING
                ),
                Diagnostic(
                    code = "UNCLASSIFIED_DIAGNOSTIC",
                    message = "An unclassified diagnostic was reported.",
                    severity = DiagnosticSeverity.ERROR
                )
            ),
            diagnostics
        )
        assertDeliveredFailure(
            mapped,
            diagnosticsJson =
                """[{"code":"CALCULATION_EXECUTION_FAILED","message":"Calculation could not be completed.","severity":"warning","source":null,"details":{}},""" +
                    """{"code":"UNCLASSIFIED_DIAGNOSTIC","message":"An unclassified diagnostic was reported.","severity":"error","source":null,"details":{}}]"""
        )
    }

    private fun assertDeliveredFailure(
        mapped: MappedCalculationResponse,
        diagnosticsJson: String,
        maxBytes: Int = 2 * 1024 * 1024
    ) {
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        val writer = MachineResponseWriter(
            output = stdout,
            errorReporter = SafeErrorReporter(PrintStream(stderr, true, Charsets.UTF_8)),
            writer = BoundedOutputWriter(maxBytes)
        )
        val error = failureResponse(mapped).error
        val exit = writer.write(mapped.response, mapped.intendedExit)

        assertEquals(CliExitCode.INTERNAL_ERROR, exit)
        assertEquals("", stderr.toString(Charsets.UTF_8))
        assertEquals(
            """{"protocolVersion":1,"requestId":"$REQUEST_ID","status":"failure","error":{"stage":"output","code":"${error.code}","message":"${error.message}"},"diagnostics":$diagnosticsJson}""" + "\n",
            stdout.toString(Charsets.UTF_8)
        )
        assertTrue(stdout.size() <= maxBytes)
        assertFalse(writer.canWriteResponse)
    }

    private fun assertInterrupted(
        operation: () -> Unit
    ) {

        val thread = Thread.currentThread()

        try {

            thread.interrupt()

            assertFailsWith<InterruptedException> {

                operation()
            }

            assertTrue(thread.isInterrupted)

        } finally {

            Thread.interrupted()
        }
    }

    private fun nestedObject(depth: Int): String =

        "{\"nested\":".repeat(depth - 1) +
                "{}" +
                "}".repeat(depth - 1)

    private companion object {

        const val REQUEST_ID =
            "calculation-request-001"

        const val SECRET =
            "/private/thermora/internal/secret.json"

        val reservedCodes = listOf(
            "CALCULATION_MODEL_NOT_FOUND",
            "CALCULATION_INPUT_TYPE_MISMATCH",
            "CALCULATION_OUTPUT_TYPE_MISMATCH",
            "CALCULATION_EXECUTION_FAILED",
            "CALCULATION_INVALID_OUTPUT",
            "CALCULATION_MODEL_ALREADY_REGISTERED"
        )
    }
}
