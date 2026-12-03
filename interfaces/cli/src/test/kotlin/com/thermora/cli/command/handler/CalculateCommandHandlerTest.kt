package com.thermora.cli.command.handler

import com.thermora.cli.diagnostics.SafeErrorReporter
import com.fasterxml.jackson.core.JsonToken
import com.thermora.application.core.ThermoraCoreFactory
import com.thermora.application.ports.codec.SnapshotCodecError
import com.thermora.application.ports.codec.SnapshotCodecResult
import com.thermora.application.ports.snapshot.SnapshotPayload
import com.thermora.cli.command.CommandArguments
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.calculation.CalculationExecutor
import com.thermora.cli.execution.encoding.CalculationOutputEncoder
import com.thermora.cli.execution.request.RequestPreparer
import com.thermora.cli.execution.response.CalculationResponseMapper
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.protocol.json.JsonDataBuilder
import com.thermora.cli.protocol.json.ProtocolJsonFactory
import com.thermora.cli.testing.TestModelFixture
import com.thermora.cli.testing.TestOutput
import com.thermora.calculation.api.validation.ValidationReport
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import com.thermora.foundation.common.result.CalculationResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.PrintStream
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CalculateCommandHandlerTest {

    // Successful calculation pipeline

    @Test
    fun `should execute successful calculation`() {

        val fixture = Fixture()

        val exitCode = fixture.execute()

        assertEquals(CliExitCode.SUCCESS, exitCode)

        fixture.assertSuccess()
        fixture.assertCalls(1, 1, 1, 1)
    }

    @Test
    fun `should preserve trusted request identifier`() {

        val fixture = Fixture(
            request = requestJson(
                requestId = "custom-calculation-123"
            )
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            "custom-calculation-123",
            fixture.response()["requestId"]
        )
    }

    @Test
    fun `should preserve model and output schema metadata`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        val response = fixture.response()

        assertEquals(
            TestModelFixture.MODEL_ID,
            response["data.modelId"]
        )

        assertEquals(
            TestModelFixture.MODEL_VERSION,
            response["data.modelVersion"]
        )

        assertEquals(
            TestModelFixture.OUTPUT_SCHEMA_ID,
            response["data.output.schemaId"]
        )

        assertEquals(
            TestModelFixture.SCHEMA_VERSION.toString(),
            response["data.output.schemaVersion"]
        )
    }

    @Test
    fun `should serialize calculated output value`() {

        val model = TestModelFixture(
            calculate = {
                CalculationResult.Success(
                    TestOutput(123.75)
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            "123.75",
            fixture.response()["data.output.payload.value"]
        )

        fixture.assertCalls(1, 1, 1, 1)
    }

    @Test
    fun `should pass decoded input to validation and calculation`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        fixture.assertCalls(1, 1, 1, 1)

        assertEquals(
            0,
            fixture.model.inputCodec.encodeCalls
        )

        assertEquals(
            0,
            fixture.model.outputCodec.decodeCalls
        )
    }

    @Test
    fun `should write exactly one complete JSON response`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        fixture.response()

        val bytes = fixture.output.toByteArray()

        assertTrue(bytes.isNotEmpty())

        assertEquals(
            '\n'.code.toByte(),
            bytes.last()
        )

        assertEquals(
            1,
            bytes.count {
                it == '\n'.code.toByte()
            }
        )
    }

    @Test
    fun `successful calculation should not write to stderr`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            0,
            fixture.stderr.size()
        )
    }

    // Request preparation failures

    @Test
    fun `should reject empty request`() {

        val fixture = Fixture(request = "")

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "transport",
            code = "EMPTY_REQUEST",
            requestId = null
        )

        fixture.assertCalls(0, 0, 0, 0)
    }

    @Test
    fun `should reject malformed request JSON`() {

        val fixture = Fixture(
            request = """{"protocolVersion":"""
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "protocol",
            code = "INVALID_JSON",
            requestId = null
        )

        fixture.assertCalls(0, 0, 0, 0)
    }

    @Test
    fun `should reject unknown model without invoking codecs`() {

        val fixture = Fixture(
            request = requestJson(
                modelId = "unknown-model"
            )
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "dispatch",
            code = "MODEL_NOT_FOUND"
        )

        fixture.assertCalls(0, 0, 0, 0)
    }

    @Test
    fun `should reject incompatible model version`() {

        val fixture = Fixture(
            request = requestJson(
                modelVersion = "99.0.0"
            )
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "dispatch",
            code = "MODEL_VERSION_MISMATCH"
        )

        fixture.assertCalls(0, 0, 0, 0)
    }

    @Test
    fun `should reject incompatible input schema identifier`() {

        val fixture = Fixture(
            request = requestJson(
                schemaId = "thermora.unknown.input"
            )
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "dispatch",
            code = "INPUT_SCHEMA_MISMATCH"
        )

        fixture.assertCalls(0, 0, 0, 0)
    }

    @Test
    fun `should reject unsupported input schema version`() {

        val fixture = Fixture(
            request = requestJson(
                schemaVersion = 99
            )
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "dispatch",
            code = "UNSUPPORTED_INPUT_SCHEMA"
        )

        fixture.assertCalls(0, 0, 0, 0)
    }

    @Test
    fun `should reject invalid input payload reported by codec`() {

        val model = TestModelFixture(
            decodeInput = {
                SnapshotCodecResult.Failure(
                    error = SnapshotCodecError.INVALID_PAYLOAD,
                    message = SECRET
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "input",
            code = "INVALID_INPUT_PAYLOAD"
        )

        fixture.assertCalls(1, 0, 0, 0)
        fixture.assertNoSecret()
    }

    @Test
    fun `should reject invalid input value reported by codec`() {

        val model = TestModelFixture(
            decodeInput = {
                SnapshotCodecResult.Failure(
                    error = SnapshotCodecError.INVALID_VALUE,
                    message = SECRET
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "input",
            code = "INVALID_INPUT_VALUE"
        )

        fixture.assertCalls(1, 0, 0, 0)
        fixture.assertNoSecret()
    }

    @Test
    fun `should map internal input codec failure`() {

        val model = TestModelFixture(
            decodeInput = {
                SnapshotCodecResult.Failure(
                    error = SnapshotCodecError.INTERNAL_ERROR,
                    message = SECRET
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "input",
            code = "INPUT_DECODING_FAILED"
        )

        fixture.assertCalls(1, 0, 0, 0)
        fixture.assertNoSecret()
    }

    // Physical validation

    @Test
    fun `should not calculate physically invalid input`() {

        val model = TestModelFixture(
            validate = {
                ValidationReport.of(
                    diagnostic("INVALID_PHYSICAL_INPUT")
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.CALCULATION_FAILED,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "calculation",
            code = "CALCULATION_FAILED"
        )

        fixture.assertCalls(1, 1, 0, 0)
    }

    @Test
    fun `should calculate input containing validation warning`() {

        val model = TestModelFixture(
            validate = {
                ValidationReport.of(
                    diagnostic(
                        code = "PRIVATE_VALIDATION_WARNING",
                        severity = DiagnosticSeverity.WARNING
                    )
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        fixture.assertSuccess()
        fixture.assertCalls(1, 1, 1, 1)

        assertEquals(
            "warning",
            fixture.response()["diagnostics.0.severity"]
        )
    }

    @Test
    fun `should calculate input containing informational diagnostic`() {

        val model = TestModelFixture(
            validate = {
                ValidationReport.of(
                    diagnostic(
                        code = "PRIVATE_VALIDATION_INFO",
                        severity = DiagnosticSeverity.INFO
                    )
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        fixture.assertCalls(1, 1, 1, 1)

        assertEquals(
            "info",
            fixture.response()["diagnostics.0.severity"]
        )
    }

    // Calculation failures

    @Test
    fun `should map numerical non convergence`() {

        val model = TestModelFixture(
            calculate = {
                CalculationResult.Failure(
                    listOf(
                        diagnostic("NUMERICAL_NON_CONVERGENCE")
                    )
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.CALCULATION_FAILED,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "calculation",
            code = "CALCULATION_FAILED"
        )

        fixture.assertCalls(1, 1, 1, 0)
    }

    @Test
    fun `should map calculation failure without diagnostics`() {

        val model = TestModelFixture(
            calculate = {
                CalculationResult.Failure(emptyList())
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.CALCULATION_FAILED,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "calculation",
            code = "CALCULATION_FAILED"
        )

        fixture.assertCalls(1, 1, 1, 0)
    }

    @Test
    fun `should map reserved Core error to internal failure`() {

        val model = TestModelFixture(
            calculate = {
                CalculationResult.Failure(
                    listOf(
                        diagnostic(
                            "CALCULATION_EXECUTION_FAILED"
                        )
                    )
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "internal",
            code = "INTERNAL_ERROR"
        )

        fixture.assertCalls(1, 1, 1, 0)
        fixture.assertNoSecret()
    }

    @Test
    fun `should map unexpected model exception converted by Core`() {

        val model = TestModelFixture(
            calculate = {
                throw IllegalStateException(SECRET)
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "internal",
            code = "INTERNAL_ERROR"
        )

        fixture.assertCalls(1, 1, 1, 0)
        fixture.assertNoSecret()
    }

    @Test
    fun `should prioritize internal error over physical error`() {

        val model = TestModelFixture(
            calculate = {
                CalculationResult.Failure(
                    listOf(
                        diagnostic("PHYSICAL_FAILURE"),
                        diagnostic(
                            "CALCULATION_EXECUTION_FAILED"
                        )
                    )
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "internal",
            code = "INTERNAL_ERROR"
        )

        fixture.assertCalls(1, 1, 1, 0)
    }

    // Output codec failures

    @Test
    fun `should map all output codec errors`() {

        SnapshotCodecError.entries.forEach { error ->

            val model = TestModelFixture(
                encodeOutput = {
                    SnapshotCodecResult.Failure(
                        error = error,
                        message = SECRET
                    )
                }
            )

            val fixture = Fixture(model = model)

            assertEquals(
                CliExitCode.INTERNAL_ERROR,
                fixture.execute(),
                error.name
            )

            fixture.assertFailure(
                stage = "output",
                code = "OUTPUT_ENCODING_FAILED"
            )

            fixture.assertCalls(1, 1, 1, 1)
            fixture.assertNoSecret()
        }
    }

    @Test
    fun `should reject output schema identifier mismatch`() {

        val model = TestModelFixture(
            encodeOutput = {
                SnapshotCodecResult.Success(
                    SnapshotPayload(
                        schema =
                            com.thermora.application.ports.snapshot
                                .SnapshotSchema(
                                    "thermora.incompatible.output",
                                    1
                                ),
                        content = "{}"
                    )
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "output",
            code = "OUTPUT_ENCODING_FAILED"
        )

        fixture.assertCalls(1, 1, 1, 1)
    }

    @Test
    fun `should reject output schema version mismatch`() {

        val model = TestModelFixture(
            encodeOutput = {
                SnapshotCodecResult.Success(
                    SnapshotPayload(
                        schema =
                            com.thermora.application.ports.snapshot
                                .SnapshotSchema(
                                    TestModelFixture.OUTPUT_SCHEMA_ID,
                                    99
                                ),
                        content = "{}"
                    )
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "output",
            code = "OUTPUT_ENCODING_FAILED"
        )

        fixture.assertCalls(1, 1, 1, 1)
    }

    // Invalid output JSON

    @Test
    fun `should reject malformed output JSON`() {

        assertInvalidOutput(
            """{"value":}"""
        )
    }

    @Test
    fun `should reject output array root`() {

        assertInvalidOutput("[]")
    }

    @Test
    fun `should reject output primitive root`() {

        assertInvalidOutput("42")
    }

    @Test
    fun `should reject multiple output JSON roots`() {

        assertInvalidOutput("{} {}")
    }

    @Test
    fun `should reject duplicate output fields`() {

        assertInvalidOutput(
            """{"value":1,"value":2}"""
        )
    }

    @Test
    fun `should reject output sibling field injection`() {

        assertInvalidOutput(
            """{},"injected":true"""
        )
    }

    @Test
    fun `should reject invalid output Unicode`() {

        assertInvalidOutput(
            "{\"value\":\"\uD800\"}"
        )
    }

    @Test
    fun `should reject escaped unpaired surrogate`() {

        assertInvalidOutput(
            """{"value":"\uD800"}"""
        )
    }

    @Test
    fun `should reject output byte order mark`() {

        assertInvalidOutput("\uFEFF{}")
    }

    // Response limits

    @Test
    fun `should map output encoder byte limit failure`() {

        val fixture = Fixture(
            outputEncoder = CalculationOutputEncoder(
                maxBytes = 2
            )
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "output",
            code = "RESPONSE_TOO_LARGE"
        )

        fixture.assertCalls(1, 1, 1, 1)
    }

    @Test
    fun `should map response data builder byte limit failure`() {

        val fixture = Fixture(
            responseMapper = CalculationResponseMapper(
                dataBuilder = JsonDataBuilder(
                    maxBytes = 16
                )
            )
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "output",
            code = "RESPONSE_TOO_LARGE"
        )

        fixture.assertCalls(1, 1, 1, 1)
    }

    @Test
    fun `should reject output exceeding structural depth limit`() {

        val json =
            "{\"nested\":".repeat(40) +
                    "{}" +
                    "}".repeat(40)

        assertInvalidOutput(json)
    }

    @Test
    fun `should map enclosing response data depth failure`() {

        val json =
            "{\"nested\":".repeat(39) +
                    "{}" +
                    "}".repeat(39)

        assertInvalidOutput(json)
    }

    // Public diagnostic projection

    @Test
    fun `should sanitize validation diagnostics on success`() {

        val model = TestModelFixture(
            validate = {
                ValidationReport.of(
                    diagnostic(
                        "PRIVATE_VALIDATION_WARNING",
                        DiagnosticSeverity.WARNING
                    )
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        fixture.assertUnclassifiedDiagnostic(
            index = 0,
            severity = "warning"
        )

        fixture.assertNoSecret()
    }

    @Test
    fun `should sanitize calculation diagnostics on success`() {

        val model = TestModelFixture(
            calculate = {
                CalculationResult.Success(
                    value = TestOutput(),
                    diagnostics = listOf(
                        diagnostic(
                            "PRIVATE_CALCULATION_INFO",
                            DiagnosticSeverity.INFO
                        )
                    )
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        fixture.assertUnclassifiedDiagnostic(
            index = 0,
            severity = "info"
        )

        fixture.assertNoSecret()
    }

    @Test
    fun `should preserve validation and calculation diagnostic order`() {

        val model = TestModelFixture(
            validate = {
                ValidationReport.of(
                    diagnostic(
                        "PRIVATE_VALIDATION_WARNING",
                        DiagnosticSeverity.WARNING
                    )
                )
            },
            calculate = {
                CalculationResult.Success(
                    value = TestOutput(),
                    diagnostics = listOf(
                        diagnostic(
                            "PRIVATE_CALCULATION_INFO",
                            DiagnosticSeverity.INFO
                        )
                    )
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        fixture.assertUnclassifiedDiagnostic(
            index = 0,
            severity = "warning"
        )

        fixture.assertUnclassifiedDiagnostic(
            index = 1,
            severity = "info"
        )

        assertFalse(
            fixture.response().keys.any {
                it.startsWith("diagnostics.2.")
            }
        )
    }

    @Test
    fun `should sanitize diagnostics on physical failure`() {

        val model = TestModelFixture(
            calculate = {
                CalculationResult.Failure(
                    listOf(
                        diagnostic("PRIVATE_PHYSICAL_FAILURE")
                    )
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.CALCULATION_FAILED,
            fixture.execute()
        )

        fixture.assertUnclassifiedDiagnostic(
            index = 0,
            severity = "error"
        )

        fixture.assertNoSecret()
    }

    @Test
    fun `should preserve diagnostics when output codec fails`() {

        val model = TestModelFixture(
            calculate = {
                CalculationResult.Success(
                    value = TestOutput(),
                    diagnostics = listOf(
                        diagnostic(
                            "PRIVATE_CALCULATION_WARNING",
                            DiagnosticSeverity.WARNING
                        )
                    )
                )
            },
            encodeOutput = {
                SnapshotCodecResult.Failure(
                    error = SnapshotCodecError.INVALID_VALUE,
                    message = SECRET
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "output",
            code = "OUTPUT_ENCODING_FAILED"
        )

        fixture.assertUnclassifiedDiagnostic(
            index = 0,
            severity = "warning"
        )

        fixture.assertNoSecret()
    }

    // Transport failures

    @Test
    fun `should return actual writer exit code when output write fails`() {

        val output = FailingOutputStream()

        val fixture = Fixture(
            destination = output
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        fixture.assertCalls(1, 1, 1, 1)

        assertEquals(1, output.writeAttempts)

        assertFalse(output.closed)
    }

    @Test
    fun `should return internal error when output flush fails`() {

        val output = FlushFailingOutputStream()

        val fixture = Fixture(
            destination = output
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        fixture.assertCalls(1, 1, 1, 1)

        assertEquals(1, output.flushAttempts)

        assertFalse(output.closed)
    }

    @Test
    fun `should not retry response after partial output failure`() {

        val output = PartialFailingOutputStream()

        val fixture = Fixture(
            destination = output
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        assertEquals(1, output.writeAttempts)

        assertTrue(output.bytes.size() > 0)

        fixture.assertCalls(1, 1, 1, 1)
    }

    @Test
    fun `transport failure should override calculation failure exit code`() {

        val model = TestModelFixture(
            calculate = {
                CalculationResult.Failure(
                    listOf(
                        diagnostic("PHYSICAL_FAILURE")
                    )
                )
            }
        )

        val output = FailingOutputStream()

        val fixture = Fixture(
            model = model,
            destination = output
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        fixture.assertCalls(1, 1, 1, 0)

        assertEquals(1, output.writeAttempts)
    }

    @Test
    fun `transport failure should override invalid request exit code`() {

        val output = FailingOutputStream()

        val fixture = Fixture(
            request = "",
            destination = output
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        fixture.assertCalls(0, 0, 0, 0)

        assertEquals(1, output.writeAttempts)
    }

    // Writer lifecycle

    @Test
    fun `should not read request when response writer is unavailable`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertFalse(
            fixture.writer.canWriteResponse
        )

        val readsBefore =
            fixture.input.readAttempts

        val outputBefore =
            fixture.output.toByteArray()

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        assertEquals(
            readsBefore,
            fixture.input.readAttempts
        )

        assertTrue(
            outputBefore.contentEquals(
                fixture.output.toByteArray()
            )
        )

        fixture.assertCalls(1, 1, 1, 1)
    }

    @Test
    fun `should not execute again after failed response delivery`() {

        val output = FailingOutputStream()

        val fixture = Fixture(
            destination = output
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        val readsBefore =
            fixture.input.readAttempts

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        assertEquals(
            readsBefore,
            fixture.input.readAttempts
        )

        assertEquals(1, output.writeAttempts)

        fixture.assertCalls(1, 1, 1, 1)
    }

    // Stream ownership

    @Test
    fun `should not close streams after successful calculation`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        fixture.assertStreamsOpen()
    }

    @Test
    fun `should not close streams after invalid request`() {

        val fixture = Fixture(request = "")

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute()
        )

        fixture.assertStreamsOpen()
    }

    @Test
    fun `should not close streams after calculation failure`() {

        val model = TestModelFixture(
            calculate = {
                CalculationResult.Failure(
                    emptyList()
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.CALCULATION_FAILED,
            fixture.execute()
        )

        fixture.assertStreamsOpen()
    }

    // Argument contract

    @Test
    fun `should reject incompatible command arguments`() {

        val fixture = Fixture()

        assertFailsWith<IllegalStateException> {

            fixture.handler.execute(
                CommandArguments.Validate
            )
        }

        assertEquals(
            0,
            fixture.input.readAttempts
        )

        fixture.assertCalls(0, 0, 0, 0)
        fixture.assertNoOutput()
    }

    // Unexpected exceptions

    @Test
    fun `should propagate unexpected input codec exception`() {

        val exception =
            IllegalStateException(SECRET)

        val model = TestModelFixture(
            decodeInput = {
                throw exception
            }
        )

        val fixture = Fixture(model = model)

        val thrown =
            assertFailsWith<IllegalStateException> {
                fixture.execute()
            }

        assertSame(exception, thrown)

        fixture.assertCalls(1, 0, 0, 0)
        fixture.assertNoOutput()
        fixture.assertStreamsOpen()
    }

    @Test
    fun `should propagate unexpected output codec exception`() {

        val exception =
            IllegalStateException(SECRET)

        val model = TestModelFixture(
            encodeOutput = {
                throw exception
            }
        )

        val fixture = Fixture(model = model)

        val thrown =
            assertFailsWith<IllegalStateException> {
                fixture.execute()
            }

        assertSame(exception, thrown)

        fixture.assertCalls(1, 1, 1, 1)
        fixture.assertNoOutput()
        fixture.assertStreamsOpen()
    }

    @Test
    fun `should propagate model cancellation`() {

        val exception =
            CancellationException("Cancelled")

        val model = TestModelFixture(
            calculate = {
                throw exception
            }
        )

        val fixture = Fixture(model = model)

        val thrown =
            assertFailsWith<CancellationException> {
                fixture.execute()
            }

        assertSame(exception, thrown)

        fixture.assertCalls(1, 1, 1, 0)
        fixture.assertNoOutput()
    }

    @Test
    fun `should propagate output codec cancellation`() {

        val exception =
            CancellationException("Cancelled")

        val model = TestModelFixture(
            encodeOutput = {
                throw exception
            }
        )

        val fixture = Fixture(model = model)

        val thrown =
            assertFailsWith<CancellationException> {
                fixture.execute()
            }

        assertSame(exception, thrown)

        fixture.assertCalls(1, 1, 1, 1)
        fixture.assertNoOutput()
    }

    @Test
    fun `should propagate JVM error from calculation`() {

        val error =
            AssertionError("Unexpected JVM error")

        val model = TestModelFixture(
            calculate = {
                throw error
            }
        )

        val fixture = Fixture(model = model)

        val thrown =
            assertFailsWith<AssertionError> {
                fixture.execute()
            }

        assertSame(error, thrown)

        fixture.assertCalls(1, 1, 1, 0)
        fixture.assertNoOutput()
    }

    // Interruption semantics

    @Test
    fun `should stop before reading interrupted request`() {

        val fixture = Fixture()

        try {

            Thread.currentThread().interrupt()

            assertFailsWith<InterruptedException> {

                fixture.execute()
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(
                0,
                fixture.input.readAttempts
            )

            fixture.assertCalls(0, 0, 0, 0)
            fixture.assertNoOutput()

        } finally {

            Thread.interrupted()
        }
    }

    @Test
    fun `should stop when input codec interrupts execution`() {

        val model = TestModelFixture(
            decodeInput = {

                Thread.currentThread().interrupt()

                SnapshotCodecResult.Success(
                    com.thermora.cli.testing.TestInput()
                )
            }
        )

        val fixture = Fixture(model = model)

        assertInterrupted(fixture)

        fixture.assertCalls(1, 0, 0, 0)
    }

    @Test
    fun `should propagate interruption thrown by model`() {

        val model = TestModelFixture(
            calculate = {
                throw InterruptedException(
                    "Calculation interrupted"
                )
            }
        )

        val fixture = Fixture(model = model)

        assertInterrupted(fixture)

        fixture.assertCalls(1, 1, 1, 0)
    }

    @Test
    fun `should stop when calculation sets interrupt flag`() {

        val model = TestModelFixture(
            calculate = {

                Thread.currentThread().interrupt()

                CalculationResult.Success(
                    TestOutput()
                )
            }
        )

        val fixture = Fixture(model = model)

        assertInterrupted(fixture)

        fixture.assertCalls(1, 1, 1, 0)
    }

    @Test
    fun `should propagate interruption thrown by output codec`() {

        val model = TestModelFixture(
            encodeOutput = {
                throw InterruptedException(
                    "Encoding interrupted"
                )
            }
        )

        val fixture = Fixture(model = model)

        assertInterrupted(fixture)

        fixture.assertCalls(1, 1, 1, 1)
    }

    @Test
    fun `should stop when output codec sets interrupt flag`() {

        val model = TestModelFixture(
            encodeOutput = {

                Thread.currentThread().interrupt()

                SnapshotCodecResult.Success(
                    outputPayload("{}")
                )
            }
        )

        val fixture = Fixture(model = model)

        assertInterrupted(fixture)

        fixture.assertCalls(1, 1, 1, 1)
    }

    // Test infrastructure

    private class Fixture(
        val model: TestModelFixture =
            TestModelFixture(),
        request: String = requestJson(),
        destination: OutputStream? = null,
        outputEncoder: CalculationOutputEncoder =
            CalculationOutputEncoder(),
        responseMapper: CalculationResponseMapper =
            CalculationResponseMapper()
    ) {

        val input = TrackingInputStream(
            request.toByteArray(Charsets.UTF_8)
        )

        val output = TrackingOutputStream()

        val stderr = TrackingOutputStream()

        private val errorOutput = PrintStream(
            stderr,
            true,
            Charsets.UTF_8
        )

        val writer = MachineResponseWriter(
            output = destination ?: output,
            errorReporter = SafeErrorReporter(errorOutput)
        )

        private val core = ThermoraCoreFactory.create(
            listOf(model.model)
        )

        val handler = CalculateCommandHandler(
            input = input,
            requestPreparer = RequestPreparer(
                bindings = model.registry
            ),
            calculationExecutor = CalculationExecutor(
                core = core
            ),
            responseWriter = writer,
            outputEncoder = outputEncoder,
            responseMapper = responseMapper
        )

        fun execute(): CliExitCode =

            handler.execute(
                CommandArguments.Calculate
            )

        fun response(): Map<String, String?> {

            val bytes = output.toByteArray()

            assertTrue(
                bytes.isNotEmpty(),
                "Expected machine response"
            )

            assertEquals(
                '\n'.code.toByte(),
                bytes.last()
            )

            assertEquals(
                1,
                bytes.count {
                    it == '\n'.code.toByte()
                }
            )

            val json = String(
                bytes,
                Charsets.UTF_8
            )

            return parseResponse(json)
        }

        fun assertSuccess() {

            val response = response()

            assertEquals(
                "1",
                response["protocolVersion"]
            )

            assertEquals(
                REQUEST_ID,
                response["requestId"]
            )

            assertEquals(
                "success",
                response["status"]
            )

            assertEquals(
                "object",
                response["data"]
            )

            assertEquals(
                "object",
                response["data.output.payload"]
            )

            assertEquals(
                "array",
                response["diagnostics"]
            )

            assertFalse(
                response.containsKey("error")
            )

            assertEquals(0, stderr.size())
        }

        fun assertFailure(
            stage: String,
            code: String,
            requestId: String? = REQUEST_ID
        ) {

            val response = response()

            assertEquals(
                "1",
                response["protocolVersion"]
            )

            assertTrue(
                response.containsKey("requestId")
            )

            assertEquals(
                requestId,
                response["requestId"]
            )

            assertEquals(
                stage,
                response["error.stage"]
            )

            assertEquals(
                code,
                response["error.code"]
            )

            assertNotNull(
                response["error.message"]
            )

            assertFalse(
                response.containsKey("data")
            )

            assertEquals(
                "array",
                response["diagnostics"]
            )

            assertEquals(0, stderr.size())
        }

        fun assertCalls(
            decode: Int,
            validate: Int,
            calculate: Int,
            encode: Int
        ) {

            assertEquals(
                decode,
                model.inputCodec.decodeCalls,
                "Input codec decode calls"
            )

            assertEquals(
                validate,
                model.model.validateCalls,
                "Model validation calls"
            )

            assertEquals(
                calculate,
                model.model.calculateCalls,
                "Model calculation calls"
            )

            assertEquals(
                encode,
                model.outputCodec.encodeCalls,
                "Output codec encode calls"
            )

            assertEquals(
                0,
                model.inputCodec.encodeCalls
            )

            assertEquals(
                0,
                model.outputCodec.decodeCalls
            )
        }

        fun assertUnclassifiedDiagnostic(
            index: Int,
            severity: String
        ) {

            val response = response()

            val prefix = "diagnostics.$index"

            assertEquals(
                "UNCLASSIFIED_DIAGNOSTIC",
                response["$prefix.code"]
            )

            assertEquals(
                "An unclassified diagnostic was reported.",
                response["$prefix.message"]
            )

            assertEquals(
                severity,
                response["$prefix.severity"]
            )

            assertNull(
                response["$prefix.source"]
            )

            assertFalse(
                response.keys.any {
                    it.startsWith("$prefix.details.")
                }
            )
        }

        fun assertNoSecret() {

            assertFalse(
                output.toString(Charsets.UTF_8)
                    .contains(SECRET)
            )

            assertFalse(
                stderr.toString(Charsets.UTF_8)
                    .contains(SECRET)
            )
        }

        fun assertNoOutput() {

            assertEquals(0, output.size())
            assertEquals(0, stderr.size())
        }

        fun assertStreamsOpen() {

            assertFalse(input.closed)
            assertFalse(output.closed)
            assertFalse(stderr.closed)
        }
    }

    private class TrackingInputStream(
        bytes: ByteArray
    ) : ByteArrayInputStream(bytes) {

        var readAttempts = 0
            private set

        var closed = false
            private set

        override fun read(): Int {

            readAttempts++

            return super.read()
        }

        override fun read(
            bytes: ByteArray,
            offset: Int,
            length: Int
        ): Int {

            readAttempts++

            return super.read(
                bytes,
                offset,
                length
            )
        }

        override fun close() {

            closed = true

            super.close()
        }
    }

    private class TrackingOutputStream :
        ByteArrayOutputStream() {

        var closed = false
            private set

        override fun close() {

            closed = true

            super.close()
        }
    }

    private class FailingOutputStream :
        OutputStream() {

        var writeAttempts = 0
            private set

        var closed = false
            private set

        override fun write(value: Int) {

            writeAttempts++

            throw IOException("Write failed")
        }

        override fun write(
            bytes: ByteArray,
            offset: Int,
            length: Int
        ) {

            writeAttempts++

            throw IOException("Write failed")
        }

        override fun close() {

            closed = true
        }
    }

    private class FlushFailingOutputStream :
        ByteArrayOutputStream() {

        var flushAttempts = 0
            private set

        var closed = false
            private set

        override fun flush() {

            flushAttempts++

            throw IOException("Flush failed")
        }

        override fun close() {

            closed = true
        }
    }

    private class PartialFailingOutputStream :
        OutputStream() {

        val bytes = ByteArrayOutputStream()

        var writeAttempts = 0
            private set

        override fun write(value: Int) {

            writeAttempts++

            bytes.write(value)

            throw IOException(
                "Partial output failure"
            )
        }

        override fun write(
            bytes: ByteArray,
            offset: Int,
            length: Int
        ) {

            writeAttempts++

            if (length > 0) {

                this.bytes.write(
                    bytes,
                    offset,
                    minOf(length, 8)
                )
            }

            throw IOException(
                "Partial output failure"
            )
        }
    }

    private fun assertInvalidOutput(json: String) {

        val model = TestModelFixture(
            encodeOutput = {
                SnapshotCodecResult.Success(
                    outputPayload(json)
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        fixture.assertFailure(
            stage = "output",
            code = "OUTPUT_ENCODING_FAILED"
        )

        fixture.assertCalls(1, 1, 1, 1)
    }

    private fun assertInterrupted(
        fixture: Fixture
    ) {

        try {

            assertFailsWith<InterruptedException> {

                fixture.execute()
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            fixture.assertNoOutput()
            fixture.assertStreamsOpen()

        } finally {

            Thread.interrupted()
        }
    }

    private companion object {

        const val REQUEST_ID =
            "calculation-request-001"

        const val SECRET =
            "/private/thermora/internal/secret.json"

        fun requestJson(
            requestId: String = REQUEST_ID,
            modelId: String =
                TestModelFixture.MODEL_ID,
            modelVersion: String =
                TestModelFixture.MODEL_VERSION,
            schemaId: String =
                TestModelFixture.INPUT_SCHEMA_ID,
            schemaVersion: Int =
                TestModelFixture.SCHEMA_VERSION,
            payload: String =
                """{"value":42.0}"""
        ): String =

            """
            {
                "protocolVersion": 1,
                "requestId": "$requestId",
                "modelId": "$modelId",
                "modelVersion": "$modelVersion",
                "input": {
                    "schemaId": "$schemaId",
                    "schemaVersion": $schemaVersion,
                    "payload": $payload
                }
            }
            """.trimIndent()

        fun outputPayload(
            json: String
        ): SnapshotPayload =

            SnapshotPayload(
                schema =
                    com.thermora.application.ports.snapshot
                        .SnapshotSchema(
                            TestModelFixture.OUTPUT_SCHEMA_ID,
                            TestModelFixture.SCHEMA_VERSION
                        ),
                content = json
            )

        fun diagnostic(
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

        /**
         * Parses the complete response independently of
         * the handler and response mapping implementation.
         *
         * Stores JSON paths and scalar values for
         * concise protocol assertions.
         */
        fun parseResponse(
            json: String
        ): Map<String, String?> {

            val values =
                linkedMapOf<String, String?>()

            ProtocolJsonFactory
                .createResponseDataParser(json)
                .use { parser ->

                    fun readValue(path: String) {

                        when (parser.currentToken()) {

                            JsonToken.START_OBJECT -> {

                                values[path] = "object"

                                while (
                                    parser.nextToken() !=
                                    JsonToken.END_OBJECT
                                ) {

                                    assertEquals(
                                        JsonToken.FIELD_NAME,
                                        parser.currentToken()
                                    )

                                    val name = assertNotNull(
                                        parser.currentName()
                                    )

                                    val childPath =
                                        if (path.isEmpty()) {
                                            name
                                        } else {
                                            "$path.$name"
                                        }

                                    assertNotNull(
                                        parser.nextToken()
                                    )

                                    readValue(childPath)
                                }
                            }

                            JsonToken.START_ARRAY -> {

                                values[path] = "array"

                                var index = 0

                                while (
                                    parser.nextToken() !=
                                    JsonToken.END_ARRAY
                                ) {

                                    assertNotNull(
                                        parser.currentToken()
                                    )

                                    readValue(
                                        "$path.$index"
                                    )

                                    index++
                                }
                            }

                            JsonToken.VALUE_NULL -> {

                                values[path] = null
                            }

                            JsonToken.VALUE_STRING,
                            JsonToken.VALUE_NUMBER_INT,
                            JsonToken.VALUE_NUMBER_FLOAT,
                            JsonToken.VALUE_TRUE,
                            JsonToken.VALUE_FALSE -> {

                                values[path] = parser.text
                            }

                            else -> error(
                                "Unexpected JSON token"
                            )
                        }
                    }

                    assertEquals(
                        JsonToken.START_OBJECT,
                        parser.nextToken()
                    )

                    readValue("")

                    assertNull(
                        parser.nextToken(),
                        "Unexpected trailing response content"
                    )
                }

            return values
        }
    }
}
