package com.thermora.cli.command.handler

import com.thermora.cli.diagnostics.SafeErrorReporter
import com.thermora.application.ports.codec.SnapshotCodecError
import com.thermora.application.ports.codec.SnapshotCodecResult
import com.thermora.calculation.api.validation.ValidationReport
import com.thermora.cli.command.CommandArguments
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.request.RequestPreparer
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.protocol.json.JsonDataBuilder
import com.thermora.cli.testing.TestInput
import com.thermora.cli.testing.TestModelFixture
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PrintStream
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertSame
import kotlin.test.assertFailsWith
import com.thermora.cli.process.ProcessExecutionContext
import com.thermora.cli.execution.ProcessExecutionPhase
import com.thermora.cli.process.ProcessOutputMode

class ValidateCommandHandlerTest {

    // ---------------------------------------------------------
    // VH-01: Successful validation
    // ---------------------------------------------------------

    @Test
    fun `returns successful validation without diagnostics`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            """{"protocolVersion":1,"requestId":"test-request-001","status":"success","data":{"modelId":"test-model","modelVersion":"1.0.0","isValid":true,"hasWarnings":false},"diagnostics":[]}""" +
                    "\n",
            fixture.stdout()
        )

        assertEquals("", fixture.stderr())

        assertValidationOnly(fixture.modelFixture)

        assertFalse(
            fixture.responseWriter.canWriteResponse
        )
    }

    // ---------------------------------------------------------
    // VH-02: Validation report semantics
    // ---------------------------------------------------------

    @Test
    fun `validation flags reflect all severity combinations`() {

        val severities = DiagnosticSeverity.entries

        for (mask in 0 until (1 shl severities.size)) {

            val selected = severities.filterIndexed { index, _ ->
                mask and (1 shl index) != 0
            }

            val diagnostics = selected.map { severity ->
                Diagnostic(
                    code = "OUT_OF_RANGE",
                    message = "Private diagnostic",
                    severity = severity
                )
            }

            val modelFixture = TestModelFixture(
                validate = {
                    ValidationReport(diagnostics)
                }
            )

            val fixture = Fixture(
                modelFixture = modelFixture
            )

            assertEquals(
                CliExitCode.SUCCESS,
                fixture.execute()
            )

            val expectedValid =
                DiagnosticSeverity.ERROR !in selected

            val expectedWarnings =
                DiagnosticSeverity.WARNING in selected

            val expectedDiagnostics = selected.joinToString(",") {
                diagnosticJson(
                    code = "OUT_OF_RANGE",
                    message = "A value is outside the permitted range.",
                    severity = it
                )
            }

            assertEquals(
                successJson(
                    isValid = expectedValid,
                    hasWarnings = expectedWarnings,
                    diagnostics = expectedDiagnostics
                ),
                fixture.stdout()
            )

            assertEquals("", fixture.stderr())

            assertValidationOnly(modelFixture)
        }
    }

    // ---------------------------------------------------------
    // VH-03: Input identity
    // ---------------------------------------------------------

    @Test
    fun `passes decoded input instance to validation`() {

        val expectedInput = TestInput(125.0)

        val modelFixture = TestModelFixture(
            decodeInput = {
                SnapshotCodecResult.Success(expectedInput)
            }
        )

        val fixture = Fixture(
            modelFixture = modelFixture
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertSame(
            expectedInput,
            modelFixture.model.validateArguments.single()
        )

        assertValidationOnly(modelFixture)
    }

    // ---------------------------------------------------------
    // VH-04: Model metadata
    // ---------------------------------------------------------

    @Test
    fun `returns metadata of resolved model`() {

        val modelFixture = TestModelFixture(
            modelId = "custom-model",
            modelVersion = "2.3.4"
        )

        val fixture = Fixture(
            modelFixture = modelFixture,
            json = request(
                modelId = "custom-model",
                modelVersion = "2.3.4"
            )
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            successJson(
                modelId = "custom-model",
                modelVersion = "2.3.4"
            ),
            fixture.stdout()
        )

        assertValidationOnly(modelFixture)
    }

    // ---------------------------------------------------------
    // VH-05: Request correlation
    // ---------------------------------------------------------

    @Test
    fun `preserves trusted request identifier`() {

        val requestId = "Project_42.validate-001"

        val fixture = Fixture(
            json = request(requestId = requestId)
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            successJson(requestId = requestId),
            fixture.stdout()
        )
    }

    // ---------------------------------------------------------
    // VH-06: Approved diagnostics
    // ---------------------------------------------------------

    @Test
    fun `preserves approved diagnostic content`() {

        val diagnostic = Diagnostic(
            code = "INVALID_TOTAL_POWER",
            message = "Total dissipated power must be positive and finite",
            severity = DiagnosticSeverity.ERROR,
            source = "sealed-housing-legacy"
        )

        val fixture = Fixture(
            modelFixture = TestModelFixture(
                validate = {
                    ValidationReport.of(diagnostic)
                }
            )
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            successJson(
                isValid = false,
                diagnostics = diagnosticJson(
                    code = diagnostic.code,
                    message = diagnostic.message,
                    severity = diagnostic.severity,
                    source = diagnostic.source
                )
            ),
            fixture.stdout()
        )

        assertValidationOnly(fixture.modelFixture)
    }

    // ---------------------------------------------------------
    // VH-07: Known diagnostic sanitization
    // ---------------------------------------------------------

    @Test
    fun `sanitizes known diagnostic content`() {

        val diagnostic = Diagnostic(
            code = "NOT_POSITIVE_NUMBER",
            message = "PRIVATE_MESSAGE",
            severity = DiagnosticSeverity.ERROR,
            source = "PRIVATE_SOURCE",
            details = mapOf(
                "PRIVATE_KEY" to "PRIVATE_VALUE"
            )
        )

        val fixture = Fixture(
            modelFixture = TestModelFixture(
                validate = {
                    ValidationReport.of(diagnostic)
                }
            )
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            successJson(
                isValid = false,
                diagnostics = diagnosticJson(
                    code = "NOT_POSITIVE_NUMBER",
                    message = "A value must be finite and positive.",
                    severity = DiagnosticSeverity.ERROR
                )
            ),
            fixture.stdout()
        )

        assertFalse(
            fixture.stdout().contains("PRIVATE_")
        )

        assertEquals(
            "PRIVATE_MESSAGE",
            diagnostic.message
        )

        assertEquals(
            "PRIVATE_SOURCE",
            diagnostic.source
        )

        assertEquals(
            mapOf("PRIVATE_KEY" to "PRIVATE_VALUE"),
            diagnostic.details
        )
    }

    @Test
    fun `sanitizes unapproved content of known preserve rule`() {

        val fixture = Fixture(
            modelFixture = TestModelFixture(
                validate = {
                    ValidationReport.of(
                        Diagnostic(
                            code = "INVALID_TOTAL_POWER",
                            message = "PRIVATE_MESSAGE",
                            severity = DiagnosticSeverity.ERROR,
                            source = "PRIVATE_SOURCE",
                            details = mapOf(
                                "private" to "value"
                            )
                        )
                    )
                }
            )
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            successJson(
                isValid = false,
                diagnostics = diagnosticJson(
                    code = "INVALID_TOTAL_POWER",
                    message = "A model diagnostic was reported.",
                    severity = DiagnosticSeverity.ERROR
                )
            ),
            fixture.stdout()
        )
    }

    // ---------------------------------------------------------
    // VH-08: Unknown diagnostic sanitization
    // ---------------------------------------------------------

    @Test
    fun `replaces unknown diagnostic content`() {

        val fixture = Fixture(
            modelFixture = TestModelFixture(
                validate = {
                    ValidationReport.of(
                        Diagnostic(
                            code = "PRIVATE_UNKNOWN_CODE",
                            message = "PRIVATE_MESSAGE",
                            severity = DiagnosticSeverity.WARNING,
                            source = "PRIVATE_SOURCE",
                            details = mapOf(
                                "PRIVATE_KEY" to "PRIVATE_VALUE"
                            )
                        )
                    )
                }
            )
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            successJson(
                hasWarnings = true,
                diagnostics = diagnosticJson(
                    code = "UNCLASSIFIED_DIAGNOSTIC",
                    message = "An unclassified diagnostic was reported.",
                    severity = DiagnosticSeverity.WARNING
                )
            ),
            fixture.stdout()
        )

        assertFalse(
            fixture.stdout().contains("PRIVATE_")
        )
    }

    // ---------------------------------------------------------
    // VH-09: Diagnostic ordering and duplicates
    // ---------------------------------------------------------

    @Test
    fun `preserves diagnostic order severity and duplicates`() {

        val warning = Diagnostic(
            code = "OUT_OF_RANGE",
            message = "Warning",
            severity = DiagnosticSeverity.WARNING
        )

        val error = Diagnostic(
            code = "NOT_POSITIVE_NUMBER",
            message = "Error",
            severity = DiagnosticSeverity.ERROR
        )

        val info = Diagnostic(
            code = "NON_FINITE_NUMBER",
            message = "Info",
            severity = DiagnosticSeverity.INFO
        )

        val report = ValidationReport.of(
            warning,
            error,
            warning,
            info
        )

        val fixture = Fixture(
            modelFixture = TestModelFixture(
                validate = { report }
            )
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        val expectedWarning = diagnosticJson(
            code = "OUT_OF_RANGE",
            message = "A value is outside the permitted range.",
            severity = DiagnosticSeverity.WARNING
        )

        val expectedError = diagnosticJson(
            code = "NOT_POSITIVE_NUMBER",
            message = "A value must be finite and positive.",
            severity = DiagnosticSeverity.ERROR
        )

        val expectedInfo = diagnosticJson(
            code = "NON_FINITE_NUMBER",
            message = "A value must be finite.",
            severity = DiagnosticSeverity.INFO
        )

        assertEquals(
            successJson(
                isValid = false,
                hasWarnings = true,
                diagnostics = listOf(
                    expectedWarning,
                    expectedError,
                    expectedWarning,
                    expectedInfo
                ).joinToString(",")
            ),
            fixture.stdout()
        )

        assertEquals(
            listOf(warning, error, warning, info),
            report.diagnostics
        )
    }

    // ---------------------------------------------------------
    // VH-10: Request preparation failures
    // ---------------------------------------------------------

    @Test
    fun `returns failure for empty request`() {

        val fixture = Fixture(json = "")

        assertFailure(
            fixture = fixture,
            exitCode = CliExitCode.INVALID_REQUEST,
            code = "EMPTY_REQUEST",
            requestId = null
        )

        assertNoValidation(fixture.modelFixture)

        assertEquals(
            0,
            fixture.modelFixture.inputCodec.decodeCalls
        )
    }

    @Test
    fun `returns failure for malformed JSON`() {

        val fixture = Fixture(
            json = """{"requestId":"""
        )

        assertFailure(
            fixture = fixture,
            exitCode = CliExitCode.INVALID_REQUEST,
            code = "INVALID_JSON",
            requestId = null
        )

        assertNoValidation(fixture.modelFixture)
    }

    @Test
    fun `returns failure for unsupported protocol version`() {

        val fixture = Fixture(
            json = request(protocolVersion = 2)
        )

        assertFailure(
            fixture = fixture,
            exitCode = CliExitCode.INVALID_REQUEST,
            code = "UNSUPPORTED_PROTOCOL_VERSION"
        )

        assertNoValidation(fixture.modelFixture)
    }

    @Test
    fun `returns failure for unknown model`() {

        val fixture = Fixture(
            json = request(modelId = "unknown-model")
        )

        assertFailure(
            fixture = fixture,
            exitCode = CliExitCode.INVALID_REQUEST,
            code = "MODEL_NOT_FOUND"
        )

        assertNoValidation(fixture.modelFixture)
    }

    @Test
    fun `returns failure for incompatible model version`() {

        val fixture = Fixture(
            json = request(modelVersion = "9.0.0")
        )

        assertFailure(
            fixture = fixture,
            exitCode = CliExitCode.INVALID_REQUEST,
            code = "MODEL_VERSION_MISMATCH"
        )

        assertNoValidation(fixture.modelFixture)
    }

    @Test
    fun `returns failure for incompatible schema identifier`() {

        val fixture = Fixture(
            json = request(schemaId = "wrong.schema")
        )

        assertFailure(
            fixture = fixture,
            exitCode = CliExitCode.INVALID_REQUEST,
            code = "INPUT_SCHEMA_MISMATCH"
        )

        assertNoValidation(fixture.modelFixture)
    }

    @Test
    fun `returns failure for unsupported schema version`() {

        val fixture = Fixture(
            json = request(schemaVersion = 99)
        )

        assertFailure(
            fixture = fixture,
            exitCode = CliExitCode.INVALID_REQUEST,
            code = "UNSUPPORTED_INPUT_SCHEMA"
        )

        assertNoValidation(fixture.modelFixture)
    }

    @Test
    fun `returns failure for input stream IOException`() {

        val input = object : InputStream() {

            override fun read(): Int {
                throw IOException("PRIVATE_INPUT_FAILURE")
            }
        }

        val fixture = Fixture(input = input)

        assertFailure(
            fixture = fixture,
            exitCode = CliExitCode.INTERNAL_ERROR,
            code = "INPUT_READ_FAILED",
            requestId = null
        )

        assertFalse(
            fixture.stdout().contains("PRIVATE_INPUT_FAILURE")
        )

        assertNoValidation(fixture.modelFixture)
    }

    // ---------------------------------------------------------
    // VH-11: Codec failures
    // ---------------------------------------------------------

    @Test
    fun `delivers all classified input codec failures`() {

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

            val modelFixture = TestModelFixture(
                decodeInput = {
                    SnapshotCodecResult.Failure(
                        error = codecError,
                        message = "PRIVATE_CODEC_FAILURE"
                    )
                }
            )

            val fixture = Fixture(
                modelFixture = modelFixture
            )

            assertFailure(
                fixture = fixture,
                exitCode = exitCode,
                code = protocolCode
            )

            assertEquals(
                1,
                modelFixture.inputCodec.decodeCalls
            )

            assertNoValidation(modelFixture)

            assertFalse(
                fixture.stdout().contains(
                    "PRIVATE_CODEC_FAILURE"
                )
            )
        }
    }

    // ---------------------------------------------------------
    // VH-12: Response construction failure
    // ---------------------------------------------------------

    @Test
    fun `returns failure when validation data exceeds byte limit`() {

        val fixture = Fixture(
            dataBuilder = JsonDataBuilder(maxBytes = 1)
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        assertEquals(
            """{"protocolVersion":1,"requestId":"test-request-001","status":"failure","error":{"stage":"output","code":"RESPONSE_TOO_LARGE","message":"Response exceeds the UTF-8 byte limit"},"diagnostics":[]}""" +
                    "\n",
            fixture.stdout()
        )

        assertEquals("", fixture.stderr())

        assertValidationOnly(fixture.modelFixture)

        assertFalse(
            fixture.responseWriter.canWriteResponse
        )
    }

    // ---------------------------------------------------------
    // VH-13: Response delivery failure
    // ---------------------------------------------------------

    @Test
    fun `returns internal error when output delivery fails`() {

        var writeAttempts = 0

        val output = object : OutputStream() {

            override fun write(value: Int) {

                writeAttempts++

                throw IOException(
                    "PRIVATE_OUTPUT_FAILURE"
                )
            }
        }

        val fixture = Fixture(output = output)

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        assertEquals(1, writeAttempts)

        assertEquals(
            "Failed to write response to output stream" +
                    "\n",
            fixture.stderr()
        )

        assertFalse(
            fixture.stderr().contains(
                "PRIVATE_OUTPUT_FAILURE"
            )
        )

        assertValidationOnly(fixture.modelFixture)

        assertFalse(
            fixture.responseWriter.canWriteResponse
        )
    }

    @Test
    fun `returns actual delivery exit code for invalid request`() {

        var writeAttempts = 0

        val output = object : OutputStream() {

            override fun write(value: Int) {

                writeAttempts++

                throw IOException("Output failure")
            }
        }

        val fixture = Fixture(
            json = "",
            output = output
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        assertEquals(1, writeAttempts)

        assertNoValidation(fixture.modelFixture)
    }

    // ---------------------------------------------------------
    // VH-14: Operation lifecycle
    // ---------------------------------------------------------

    @Test
    fun `rejects second execution after successful response`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        val original = fixture.stdout()

        assertFailsWith<IllegalStateException> {
            fixture.execute()
        }

        assertEquals(original, fixture.stdout())
        assertEquals("", fixture.stderr())

        assertValidationOnly(fixture.modelFixture)
    }

    @Test
    fun `rejects second execution after failure response`() {

        val fixture = Fixture(
            json = request(modelId = "unknown-model")
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute()
        )

        val original = fixture.stdout()

        assertFailsWith<IllegalStateException> {
            fixture.execute()
        }

        assertEquals(original, fixture.stdout())
        assertEquals("", fixture.stderr())

        assertNoValidation(fixture.modelFixture)
    }

    @Test
    fun `rejects second execution after output delivery failure`() {

        var writeAttempts = 0

        val output = object : OutputStream() {

            override fun write(value: Int) {

                writeAttempts++

                throw IOException("Output failure")
            }
        }

        val fixture = Fixture(output = output)

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        assertFailsWith<IllegalStateException> {
            fixture.execute()
        }

        assertEquals(1, writeAttempts)

        assertValidationOnly(fixture.modelFixture)
    }

    // ---------------------------------------------------------
    // VH-15: Command argument contract
    // ---------------------------------------------------------

    @Test
    fun `rejects incompatible command arguments without consuming input`() {

        val fixture = Fixture()

        val incompatible = listOf(
            CommandArguments.Help,
            CommandArguments.Version,
            CommandArguments.ListModels,
            CommandArguments.DescribeModel("test-model"),
            CommandArguments.Calculate
        )

        for (arguments in incompatible) {

            assertFailsWith<IllegalStateException> {
                fixture.handler.execute(arguments)
            }

            assertEquals("", fixture.stdout())
            assertEquals("", fixture.stderr())

            assertTrue(
                fixture.responseWriter.canWriteResponse
            )

            assertEquals(
                0,
                fixture.modelFixture.inputCodec.decodeCalls
            )

            assertNoValidation(fixture.modelFixture)
        }

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertValidationOnly(fixture.modelFixture)
    }

    // ---------------------------------------------------------
    // VH-16: Exception propagation
    // ---------------------------------------------------------

    @Test
    fun `propagates unexpected model exception unchanged`() {

        assertPropagated(
            IllegalStateException("PRIVATE_MODEL_FAILURE")
        )
    }

    @Test
    fun `propagates model argument exception unchanged`() {

        assertPropagated(
            IllegalArgumentException("PRIVATE_MODEL_FAILURE")
        )
    }

    @Test
    fun `propagates unexpected runtime exception unchanged`() {

        assertPropagated(
            RuntimeException("PRIVATE_MODEL_FAILURE")
        )
    }

    @Test
    fun `propagates JVM error unchanged`() {

        assertPropagated(
            AssertionError("PRIVATE_JVM_FAILURE")
        )
    }

    // ---------------------------------------------------------
    // VH-17: Cancellation and interruption
    // ---------------------------------------------------------

    @Test
    fun `propagates cancellation without writing response`() {

        assertPropagated(
            CancellationException("Cancelled")
        )
    }

    @Test
    fun `propagates interruption and restores interrupt flag`() {

        withPreservedInterruptState {

            assertPropagated(
                InterruptedException("Interrupted")
            )

            assertTrue(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Test
    fun `does not write response when model interrupts thread`() {

        withPreservedInterruptState {

            val fixture = Fixture(
                modelFixture = TestModelFixture(
                    validate = {

                        Thread.currentThread().interrupt()

                        ValidationReport.valid()
                    }
                )
            )

            assertFailsWith<InterruptedException> {
                fixture.execute()
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals("", fixture.stdout())
            assertEquals("", fixture.stderr())

            assertTrue(
                fixture.responseWriter.canWriteResponse
            )

            assertValidationOnly(fixture.modelFixture)
        }
    }

    // ---------------------------------------------------------
    // VH-18: Stream ownership
    // ---------------------------------------------------------

    @Test
    fun `does not close caller owned input after success`() {

        val input = RecordingInputStream(request())

        val fixture = Fixture(input = input)

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(0, input.closeAttempts)
    }

    @Test
    fun `does not close caller owned input after request failure`() {

        val input = RecordingInputStream("")

        val fixture = Fixture(input = input)

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute()
        )

        assertEquals(0, input.closeAttempts)
    }

    @Test
    fun `does not close caller owned input after model exception`() {

        val input = RecordingInputStream(request())

        val fixture = Fixture(
            input = input,
            modelFixture = TestModelFixture(
                validate = {
                    throw IllegalStateException(
                        "Model failure"
                    )
                }
            )
        )

        assertFailsWith<IllegalStateException> {
            fixture.execute()
        }

        assertEquals(0, input.closeAttempts)
    }

    // ---------------------------------------------------------
// VH-19: Process lifecycle integration
// ---------------------------------------------------------

    @Test
    fun `reports successful validation phases in order`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            listOf(
                ProcessExecutionPhase.COMMAND_EXECUTION,
                ProcessExecutionPhase.RESPONSE_PREPARATION,
                ProcessExecutionPhase.RESPONSE_DELIVERY
            ),
            fixture.phases
        )

        assertValidationOnly(fixture.modelFixture)
    }

    @Test
    fun `reports normal phases for physically invalid input`() {

        val fixture = Fixture(
            modelFixture = TestModelFixture(
                validate = {
                    ValidationReport.of(
                        Diagnostic(
                            code = "OUT_OF_RANGE",
                            message = "Private diagnostic",
                            severity = DiagnosticSeverity.ERROR
                        )
                    )
                }
            )
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertTrue(
            fixture.stdout().contains("\"isValid\":false")
        )

        assertEquals(
            listOf(
                ProcessExecutionPhase.COMMAND_EXECUTION,
                ProcessExecutionPhase.RESPONSE_PREPARATION,
                ProcessExecutionPhase.RESPONSE_DELIVERY
            ),
            fixture.phases
        )

        assertValidationOnly(fixture.modelFixture)
    }

    @Test
    fun `skips command execution phase for empty request`() {

        val fixture = Fixture(json = "")

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute()
        )

        assertEquals(
            listOf(
                ProcessExecutionPhase.RESPONSE_PREPARATION,
                ProcessExecutionPhase.RESPONSE_DELIVERY
            ),
            fixture.phases
        )

        assertNoValidation(fixture.modelFixture)
    }

    @Test
    fun `skips command execution phase for unknown model`() {

        val fixture = Fixture(
            json = request(modelId = "unknown-model")
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute()
        )

        assertEquals(
            listOf(
                ProcessExecutionPhase.RESPONSE_PREPARATION,
                ProcessExecutionPhase.RESPONSE_DELIVERY
            ),
            fixture.phases
        )

        assertNoValidation(fixture.modelFixture)
    }

    @Test
    fun `reports response preparation only once after data failure`() {

        val fixture = Fixture(
            dataBuilder = JsonDataBuilder(maxBytes = 1)
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        assertEquals(
            listOf(
                ProcessExecutionPhase.COMMAND_EXECUTION,
                ProcessExecutionPhase.RESPONSE_PREPARATION,
                ProcessExecutionPhase.RESPONSE_DELIVERY
            ),
            fixture.phases
        )

        assertTrue(
            fixture.stdout().contains(
                "\"code\":\"RESPONSE_TOO_LARGE\""
            )
        )

        assertValidationOnly(fixture.modelFixture)
    }

    @Test
    fun `preserves trusted identifier across execution phases`() {

        val context = ProcessExecutionContext().apply {

            selectOutputMode(ProcessOutputMode.MACHINE)

            enterPhase(
                ProcessExecutionPhase.REQUEST_PREPARATION
            )
        }

        val fixture = Fixture(
            onTrustedRequestId =
                context::acceptTrustedRequestId,
            onPhaseChanged = { phase ->

                assertEquals(
                    TestModelFixture.REQUEST_ID,
                    context.trustedRequestId
                )

                context.enterPhase(phase)
            }
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            TestModelFixture.REQUEST_ID,
            context.trustedRequestId
        )

        assertEquals(
            ProcessExecutionPhase.RESPONSE_DELIVERY,
            context.phase
        )

        assertValidationOnly(fixture.modelFixture)
    }

    @Test
    fun `does not report phases after unexpected model exception`() {

        val original =
            IllegalStateException("PRIVATE_MODEL_FAILURE")

        val fixture = Fixture(
            modelFixture = TestModelFixture(
                validate = {
                    throw original
                }
            )
        )

        val actual = assertFailsWith<IllegalStateException> {
            fixture.execute()
        }

        assertSame(original, actual)

        assertEquals(
            listOf(ProcessExecutionPhase.COMMAND_EXECUTION),
            fixture.phases
        )

        assertEquals("", fixture.stdout())
        assertEquals("", fixture.stderr())

        assertTrue(
            fixture.responseWriter.canWriteResponse
        )

        assertValidationOnly(fixture.modelFixture)
    }

    @Test
    fun `does not report phases for incompatible arguments`() {

        val fixture = Fixture()

        assertFailsWith<IllegalStateException> {

            fixture.handler.execute(
                CommandArguments.Calculate
            )
        }

        assertTrue(fixture.phases.isEmpty())

        assertEquals(
            0,
            fixture.modelFixture.inputCodec.decodeCalls
        )

        assertNoValidation(fixture.modelFixture)
    }

// ---------------------------------------------------------
// VH-20: Lifecycle interruption
// ---------------------------------------------------------

    @Test
    fun `does not prepare request when thread is already interrupted`() {

        withPreservedInterruptState {

            val fixture = Fixture()

            Thread.currentThread().interrupt()

            assertFailsWith<InterruptedException> {
                fixture.execute()
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertTrue(fixture.phases.isEmpty())

            assertEquals(
                0,
                fixture.modelFixture.inputCodec.decodeCalls
            )

            assertNoValidation(fixture.modelFixture)

            assertEquals("", fixture.stdout())
            assertEquals("", fixture.stderr())

            assertTrue(
                fixture.responseWriter.canWriteResponse
            )
        }
    }

    @Test
    fun `does not validate after execution phase callback interrupts thread`() {

        assertInterruptedAtPhase(
            phase = ProcessExecutionPhase.COMMAND_EXECUTION,
            expectedValidationCalls = 0
        )
    }

    @Test
    fun `does not prepare response after preparation callback interrupts thread`() {

        assertInterruptedAtPhase(
            phase = ProcessExecutionPhase.RESPONSE_PREPARATION,
            expectedValidationCalls = 1
        )
    }

    @Test
    fun `does not deliver response after delivery callback interrupts thread`() {

        assertInterruptedAtPhase(
            phase = ProcessExecutionPhase.RESPONSE_DELIVERY,
            expectedValidationCalls = 1
        )
    }

    @Test
    fun `restores interrupt flag when phase callback throws InterruptedException`() {

        withPreservedInterruptState {

            val original =
                InterruptedException("PRIVATE_INTERRUPTION")

            val fixture = Fixture(
                onPhaseChanged = {
                    throw original
                }
            )

            val actual = assertFailsWith<InterruptedException> {
                fixture.execute()
            }

            assertSame(original, actual)

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals("", fixture.stdout())
            assertEquals("", fixture.stderr())

            assertNoValidation(fixture.modelFixture)

            assertTrue(
                fixture.responseWriter.canWriteResponse
            )
        }
    }

// ---------------------------------------------------------
// VH-21: Lifecycle callback exception propagation
// ---------------------------------------------------------

    @Test
    fun `propagates unexpected phase callback exception unchanged`() {

        val original =
            IllegalStateException("PRIVATE_PHASE_FAILURE")

        val fixture = Fixture(
            onPhaseChanged = { phase ->

                if (
                    phase ==
                    ProcessExecutionPhase.RESPONSE_PREPARATION
                ) {
                    throw original
                }
            }
        )

        val actual = assertFailsWith<IllegalStateException> {
            fixture.execute()
        }

        assertSame(original, actual)

        assertEquals(
            listOf(
                ProcessExecutionPhase.COMMAND_EXECUTION,
                ProcessExecutionPhase.RESPONSE_PREPARATION
            ),
            fixture.phases
        )

        assertEquals("", fixture.stdout())
        assertEquals("", fixture.stderr())

        assertTrue(
            fixture.responseWriter.canWriteResponse
        )

        assertValidationOnly(fixture.modelFixture)
    }

    @Test
    fun `propagates phase callback cancellation unchanged`() {

        val original =
            CancellationException("PRIVATE_CANCELLATION")

        val fixture = Fixture(
            onPhaseChanged = {
                throw original
            }
        )

        val actual = assertFailsWith<CancellationException> {
            fixture.execute()
        }

        assertSame(original, actual)

        assertEquals("", fixture.stdout())
        assertEquals("", fixture.stderr())

        assertNoValidation(fixture.modelFixture)

        assertTrue(
            fixture.responseWriter.canWriteResponse
        )
    }

    @Test
    fun `propagates fatal phase callback error unchanged`() {

        val original =
            LinkageError("PRIVATE_FATAL_FAILURE")

        val fixture = Fixture(
            onPhaseChanged = {
                throw original
            }
        )

        val actual = assertFailsWith<LinkageError> {
            fixture.execute()
        }

        assertSame(original, actual)

        assertEquals("", fixture.stdout())
        assertEquals("", fixture.stderr())

        assertNoValidation(fixture.modelFixture)

        assertTrue(
            fixture.responseWriter.canWriteResponse
        )
    }

    private fun assertInterruptedAtPhase(
        phase: ProcessExecutionPhase,
        expectedValidationCalls: Int
    ) {

        withPreservedInterruptState {

            val fixture = Fixture(
                onPhaseChanged = { current ->

                    if (current == phase) {
                        Thread.currentThread().interrupt()
                    }
                }
            )

            assertFailsWith<InterruptedException> {
                fixture.execute()
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(
                phase,
                fixture.phases.last()
            )

            assertEquals(
                1,
                fixture.modelFixture.inputCodec.decodeCalls
            )

            assertEquals(
                expectedValidationCalls,
                fixture.modelFixture.model.validateCalls
            )

            assertNoCalculationOrEncoding(
                fixture.modelFixture
            )

            assertEquals("", fixture.stdout())
            assertEquals("", fixture.stderr())

            assertTrue(
                fixture.responseWriter.canWriteResponse
            )
        }
    }

    // ---------------------------------------------------------
    // Assertion helpers
    // ---------------------------------------------------------

    private fun assertValidationOnly(
        fixture: TestModelFixture
    ) {

        assertEquals(1, fixture.inputCodec.decodeCalls)
        assertEquals(1, fixture.model.validateCalls)

        assertNoCalculationOrEncoding(fixture)
    }

    private fun assertNoValidation(
        fixture: TestModelFixture
    ) {

        assertEquals(0, fixture.model.validateCalls)

        assertNoCalculationOrEncoding(fixture)
    }

    private fun assertNoCalculationOrEncoding(
        fixture: TestModelFixture
    ) {

        assertEquals(0, fixture.model.calculateCalls)
        assertEquals(0, fixture.inputCodec.encodeCalls)
        assertEquals(0, fixture.outputCodec.decodeCalls)
        assertEquals(0, fixture.outputCodec.encodeCalls)
    }

    private fun assertFailure(
        fixture: Fixture,
        exitCode: CliExitCode,
        code: String,
        requestId: String? = TestModelFixture.REQUEST_ID
    ) {

        assertEquals(
            exitCode,
            fixture.execute()
        )

        val stdout = fixture.stdout()

        val expectedRequestId =
            if (requestId == null) {
                "null"
            } else {
                "\"$requestId\""
            }

        assertTrue(
            stdout.contains(
                "\"requestId\":$expectedRequestId"
            )
        )

        assertTrue(
            stdout.contains(
                "\"status\":\"failure\""
            )
        )

        assertTrue(
            stdout.contains(
                "\"code\":\"$code\""
            )
        )

        assertFalse(
            stdout.contains("\"data\":")
        )

        assertTrue(
            stdout.endsWith("\"diagnostics\":[]}\n")
        )

        assertEquals(
            1,
            stdout.count { it == '\n' }
        )

        assertEquals("", fixture.stderr())

        assertFalse(
            fixture.responseWriter.canWriteResponse
        )
    }

    private inline fun <reified T : Throwable> assertPropagated(
        exception: T
    ) {

        val fixture = Fixture(
            modelFixture = TestModelFixture(
                validate = {
                    throw exception
                }
            )
        )

        val actual = assertFailsWith<T> {
            fixture.execute()
        }

        assertSame(exception, actual)

        assertEquals("", fixture.stdout())
        assertEquals("", fixture.stderr())

        assertTrue(
            fixture.responseWriter.canWriteResponse
        )

        assertValidationOnly(fixture.modelFixture)
    }

    private inline fun withPreservedInterruptState(
        block: () -> Unit
    ) {

        val initiallyInterrupted =
            Thread.interrupted()

        try {

            block()

        } finally {

            Thread.interrupted()

            if (initiallyInterrupted) {
                Thread.currentThread().interrupt()
            }
        }
    }

    // ---------------------------------------------------------
    // Wire contract helpers
    // ---------------------------------------------------------

    private fun successJson(
        requestId: String = TestModelFixture.REQUEST_ID,
        modelId: String = TestModelFixture.MODEL_ID,
        modelVersion: String = TestModelFixture.MODEL_VERSION,
        isValid: Boolean = true,
        hasWarnings: Boolean = false,
        diagnostics: String = ""
    ): String =
        """{"protocolVersion":1,"requestId":"$requestId","status":"success","data":{"modelId":"$modelId","modelVersion":"$modelVersion","isValid":$isValid,"hasWarnings":$hasWarnings},"diagnostics":[$diagnostics]}""" +
                "\n"

    private fun diagnosticJson(
        code: String,
        message: String,
        severity: DiagnosticSeverity,
        source: String? = null
    ): String {

        val sourceJson =
            if (source == null) {
                "null"
            } else {
                "\"$source\""
            }

        val severityJson = when (severity) {
            DiagnosticSeverity.INFO -> "info"
            DiagnosticSeverity.WARNING -> "warning"
            DiagnosticSeverity.ERROR -> "error"
        }

        return """{"code":"$code","message":"$message","severity":"$severityJson","source":$sourceJson,"details":{}}"""
    }

    // ---------------------------------------------------------
    // Fixtures
    // ---------------------------------------------------------

    private class Fixture(
        val modelFixture: TestModelFixture =
            TestModelFixture(),
        json: String = request(),
        input: InputStream =
            json.byteInputStream(Charsets.UTF_8),
        private val output: OutputStream =
            ByteArrayOutputStream(),
        dataBuilder: JsonDataBuilder =
            JsonDataBuilder(),
        onPhaseChanged: (ProcessExecutionPhase) -> Unit = {},
        onTrustedRequestId: (String) -> Unit = {}
    ) {

        private val errors =
            ByteArrayOutputStream()

        val phases =
            mutableListOf<ProcessExecutionPhase>()

        val responseWriter = MachineResponseWriter(
            output = output,
            errorReporter = SafeErrorReporter(PrintStream(
                errors,
                true,
                Charsets.UTF_8
            ))
        )

        val handler = ValidateCommandHandler(
            input = input,
            requestPreparer = RequestPreparer(
                bindings = modelFixture.registry,
                onTrustedRequestId = onTrustedRequestId
            ),
            responseWriter = responseWriter,
            dataBuilder = dataBuilder,
            onPhaseChanged = { phase ->

                phases.add(phase)

                onPhaseChanged(phase)
            }
        )

        fun execute(): CliExitCode =
            handler.execute(
                CommandArguments.Validate
            )

        fun stdout(): String =
            (output as ByteArrayOutputStream)
                .toString(Charsets.UTF_8)

        fun stderr(): String =
            errors.toString(Charsets.UTF_8)
    }

    private class RecordingInputStream(
        content: String
    ) : ByteArrayInputStream(
        content.toByteArray(Charsets.UTF_8)
    ) {

        var closeAttempts = 0
            private set

        override fun close() {

            closeAttempts++

            super.close()
        }
    }

    companion object {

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
    }
}
