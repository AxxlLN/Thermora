package com.thermora.cli.execution.error

import com.thermora.application.ports.codec.SnapshotCodecError
import com.thermora.cli.command.CommandParseError
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.protocol.error.ProtocolError
import com.thermora.cli.protocol.error.ProtocolErrorCode
import com.thermora.cli.protocol.error.ProtocolErrorStage
import com.thermora.cli.protocol.request.RequestDecodeResult
import com.thermora.cli.protocol.response.ResponseEncodeError
import com.thermora.cli.transport.InputReadError
import com.thermora.cli.transport.OutputWriteError
import com.thermora.cli.transport.OutputWriteResult
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import com.thermora.foundation.common.result.CalculationResult
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ErrorMapperTest {

    private val reservedCodes = listOf(
        "CALCULATION_MODEL_NOT_FOUND",
        "CALCULATION_INPUT_TYPE_MISMATCH",
        "CALCULATION_OUTPUT_TYPE_MISMATCH",
        "CALCULATION_EXECUTION_FAILED",
        "CALCULATION_INVALID_OUTPUT",
        "CALCULATION_MODEL_ALREADY_REGISTERED"
    )

    // Command parsing

    @Test
    fun `should map all command parsing errors`() {
        val expected = mapOf(
            CommandParseError.UNKNOWN_COMMAND to expected(
                ProtocolErrorStage.COMMAND,
                ProtocolErrorCode.UNKNOWN_COMMAND,
                "Unknown command",
                CliExitCode.INVALID_REQUEST
            ),
            CommandParseError.INVALID_ARGUMENTS to expected(
                ProtocolErrorStage.COMMAND,
                ProtocolErrorCode.INVALID_ARGUMENTS,
                "Invalid command arguments",
                CliExitCode.INVALID_REQUEST
            ),
            CommandParseError.INVALID_MODEL_ID to expected(
                ProtocolErrorStage.COMMAND,
                ProtocolErrorCode.INVALID_MODEL_ID,
                "Invalid model identifier",
                CliExitCode.INVALID_REQUEST
            )
        )

        assertEquals(
            CommandParseError.entries.toSet(),
            expected.keys
        )

        expected.forEach { (error, result) ->
            assertEquals(
                result,
                ErrorMapper.fromCommandParse(error)
            )
        }
    }

    // Input transport

    @Test
    fun `should map all input read errors`() {
        val expected = mapOf(
            InputReadError.EMPTY_REQUEST to expected(
                ProtocolErrorStage.TRANSPORT,
                ProtocolErrorCode.EMPTY_REQUEST,
                "Request is empty",
                CliExitCode.INVALID_REQUEST
            ),
            InputReadError.INVALID_UTF8 to expected(
                ProtocolErrorStage.TRANSPORT,
                ProtocolErrorCode.INVALID_UTF8,
                "Request contains invalid UTF-8",
                CliExitCode.INVALID_REQUEST
            ),
            InputReadError.UNEXPECTED_BOM to expected(
                ProtocolErrorStage.TRANSPORT,
                ProtocolErrorCode.UNEXPECTED_BOM,
                "UTF-8 BOM is not allowed",
                CliExitCode.INVALID_REQUEST
            ),
            InputReadError.REQUEST_TOO_LARGE to expected(
                ProtocolErrorStage.TRANSPORT,
                ProtocolErrorCode.REQUEST_TOO_LARGE,
                "Request exceeds 2097152 bytes",
                CliExitCode.INVALID_REQUEST
            ),
            InputReadError.INPUT_READ_FAILED to expected(
                ProtocolErrorStage.TRANSPORT,
                ProtocolErrorCode.INPUT_READ_FAILED,
                "Failed to read request from input stream",
                CliExitCode.INTERNAL_ERROR
            )
        )

        assertEquals(
            InputReadError.entries.toSet(),
            expected.keys
        )

        expected.forEach { (error, result) ->
            assertEquals(
                result,
                ErrorMapper.fromInputRead(error)
            )
        }
    }

    // Request decoding

    @Test
    fun `should preserve request decoder protocol errors`() {
        val errors = listOf(
            ProtocolError(
                ProtocolErrorStage.PROTOCOL,
                ProtocolErrorCode.INVALID_JSON,
                "Invalid request JSON"
            ),
            ProtocolError(
                ProtocolErrorStage.PROTOCOL,
                ProtocolErrorCode.INVALID_REQUEST,
                "Invalid request envelope"
            ),
            ProtocolError(
                ProtocolErrorStage.PROTOCOL,
                ProtocolErrorCode.INVALID_REQUEST_ID,
                "Invalid request ID"
            ),
            ProtocolError(
                ProtocolErrorStage.PROTOCOL,
                ProtocolErrorCode.UNSUPPORTED_PROTOCOL_VERSION,
                "Unsupported protocol version"
            ),
            ProtocolError(
                ProtocolErrorStage.PROTOCOL,
                ProtocolErrorCode.INVALID_MODEL_ID,
                "Invalid model ID"
            ),
            ProtocolError(
                ProtocolErrorStage.INPUT,
                ProtocolErrorCode.INVALID_INPUT_PAYLOAD,
                "Input payload exceeds protocol limits"
            )
        )

        errors.forEach { error ->
            val failure = RequestDecodeResult.Failure(
                requestId = null,
                error = error
            )

            val result = ErrorMapper.fromRequestDecode(failure)

            assertSame(error, result.error)
            assertEquals(
                CliExitCode.INVALID_REQUEST,
                result.exitCode
            )
        }
    }

    @Test
    fun `request identifier should not affect error mapping`() {
        val error = ProtocolError(
            ProtocolErrorStage.PROTOCOL,
            ProtocolErrorCode.INVALID_MODEL_ID,
            "Invalid model ID"
        )

        val first = ErrorMapper.fromRequestDecode(
            RequestDecodeResult.Failure(null, error)
        )

        val second = ErrorMapper.fromRequestDecode(
            RequestDecodeResult.Failure("request-123", error)
        )

        assertEquals(first, second)
    }

    // Model dispatch

    @Test
    fun `should map all dispatch failures`() {
        val expected = mapOf(
            DispatchFailure.MODEL_NOT_FOUND to expected(
                ProtocolErrorStage.DISPATCH,
                ProtocolErrorCode.MODEL_NOT_FOUND,
                "Requested model is not registered",
                CliExitCode.INVALID_REQUEST
            ),
            DispatchFailure.MODEL_VERSION_MISMATCH to expected(
                ProtocolErrorStage.DISPATCH,
                ProtocolErrorCode.MODEL_VERSION_MISMATCH,
                "Requested model version does not match",
                CliExitCode.INVALID_REQUEST
            ),
            DispatchFailure.INPUT_SCHEMA_MISMATCH to expected(
                ProtocolErrorStage.DISPATCH,
                ProtocolErrorCode.INPUT_SCHEMA_MISMATCH,
                "Input schema ID does not match",
                CliExitCode.INVALID_REQUEST
            ),
            DispatchFailure.UNSUPPORTED_INPUT_SCHEMA to expected(
                ProtocolErrorStage.DISPATCH,
                ProtocolErrorCode.UNSUPPORTED_INPUT_SCHEMA,
                "Input schema version is not supported",
                CliExitCode.INVALID_REQUEST
            ),
            DispatchFailure.SCHEMA_RESOURCE_UNAVAILABLE to expected(
                ProtocolErrorStage.DISPATCH,
                ProtocolErrorCode.SCHEMA_RESOURCE_UNAVAILABLE,
                "Requested model schema is unavailable",
                CliExitCode.INTERNAL_ERROR
            )
        )

        assertEquals(
            DispatchFailure.entries.toSet(),
            expected.keys
        )

        expected.forEach { (error, result) ->
            assertEquals(
                result,
                ErrorMapper.fromDispatch(error)
            )
        }
    }

    // Snapshot codecs

    @Test
    fun `should map all input codec errors`() {
        val expected = mapOf(
            SnapshotCodecError.SCHEMA_MISMATCH to expected(
                ProtocolErrorStage.INPUT,
                ProtocolErrorCode.INPUT_SCHEMA_MISMATCH,
                "Input schema ID does not match",
                CliExitCode.INVALID_REQUEST
            ),
            SnapshotCodecError.UNSUPPORTED_SCHEMA to expected(
                ProtocolErrorStage.INPUT,
                ProtocolErrorCode.UNSUPPORTED_INPUT_SCHEMA,
                "Input schema version is not supported",
                CliExitCode.INVALID_REQUEST
            ),
            SnapshotCodecError.INVALID_PAYLOAD to expected(
                ProtocolErrorStage.INPUT,
                ProtocolErrorCode.INVALID_INPUT_PAYLOAD,
                "Invalid model input payload",
                CliExitCode.INVALID_REQUEST
            ),
            SnapshotCodecError.INVALID_VALUE to expected(
                ProtocolErrorStage.INPUT,
                ProtocolErrorCode.INVALID_INPUT_VALUE,
                "Model input contains an invalid value",
                CliExitCode.INVALID_REQUEST
            ),
            SnapshotCodecError.INTERNAL_ERROR to expected(
                ProtocolErrorStage.INPUT,
                ProtocolErrorCode.INPUT_DECODING_FAILED,
                "Model input could not be decoded",
                CliExitCode.INTERNAL_ERROR
            )
        )

        assertEquals(
            SnapshotCodecError.entries.toSet(),
            expected.keys
        )

        expected.forEach { (error, result) ->
            assertEquals(
                result,
                ErrorMapper.fromInputCodec(error)
            )
        }
    }

    @Test
    fun `should map all output codec errors to encoding failure`() {
        SnapshotCodecError.entries.forEach { error ->
            assertEquals(
                expectedOutputEncodingFailure(),
                ErrorMapper.fromOutputCodec(error)
            )
        }
    }

    @Test
    fun `codec mapping should depend on operation direction`() {
        val input = ErrorMapper.fromInputCodec(
            SnapshotCodecError.INVALID_VALUE
        )

        val output = ErrorMapper.fromOutputCodec(
            SnapshotCodecError.INVALID_VALUE
        )

        assertEquals(
            ProtocolErrorStage.INPUT,
            input.error.stage
        )
        assertEquals(
            CliExitCode.INVALID_REQUEST,
            input.exitCode
        )

        assertEquals(
            ProtocolErrorStage.OUTPUT,
            output.error.stage
        )
        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            output.exitCode
        )
    }

    // Calculation failure classification

    @Test
    fun `should classify every reserved error as internal failure`() {
        reservedCodes.forEach { code ->
            val failure = failureOf(
                diagnostic(code, DiagnosticSeverity.ERROR)
            )

            assertEquals(
                expectedInternalError(),
                ErrorMapper.fromCalculationFailure(failure),
                code
            )
        }
    }

    @Test
    fun `reserved warning codes should not produce internal failure`() {
        reservedCodes.forEach { code ->
            val failure = failureOf(
                diagnostic(code, DiagnosticSeverity.WARNING)
            )

            assertEquals(
                expectedCalculationFailure(),
                ErrorMapper.fromCalculationFailure(failure),
                code
            )
        }
    }

    @Test
    fun `reserved info codes should not produce internal failure`() {
        reservedCodes.forEach { code ->
            val failure = failureOf(
                diagnostic(code, DiagnosticSeverity.INFO)
            )

            assertEquals(
                expectedCalculationFailure(),
                ErrorMapper.fromCalculationFailure(failure),
                code
            )
        }
    }

    @Test
    fun `should classify empty failure as calculation failure`() {
        assertEquals(
            expectedCalculationFailure(),
            ErrorMapper.fromCalculationFailure(
                CalculationResult.Failure(emptyList())
            )
        )
    }

    @Test
    fun `should classify physical model errors as calculation failure`() {
        val failure = failureOf(
            diagnostic("PHYSICAL_MODEL_FAILURE")
        )

        assertEquals(
            expectedCalculationFailure(),
            ErrorMapper.fromCalculationFailure(failure)
        )
    }

    @Test
    fun `should classify unknown diagnostic codes as calculation failure`() {
        val failure = failureOf(
            diagnostic("UNKNOWN_DIAGNOSTIC")
        )

        assertEquals(
            expectedCalculationFailure(),
            ErrorMapper.fromCalculationFailure(failure)
        )
    }

    @Test
    fun `should classify mixed failures as internal when reserved error exists`() {
        val failure = failureOf(
            diagnostic("PHYSICAL_MODEL_FAILURE"),
            diagnostic(
                "CALCULATION_EXECUTION_FAILED",
                DiagnosticSeverity.ERROR
            ),
            diagnostic(
                "MODEL_WARNING",
                DiagnosticSeverity.WARNING
            )
        )

        assertEquals(
            expectedInternalError(),
            ErrorMapper.fromCalculationFailure(failure)
        )
    }

    @Test
    fun `internal error position should not affect classification`() {
        val internal = diagnostic(
            "CALCULATION_EXECUTION_FAILED"
        )

        val first = diagnostic("MODEL_FAILURE_A")
        val second = diagnostic("MODEL_FAILURE_B")

        val permutations = listOf(
            listOf(internal, first, second),
            listOf(internal, second, first),
            listOf(first, internal, second),
            listOf(second, internal, first),
            listOf(first, second, internal),
            listOf(second, first, internal)
        )

        permutations.forEach { diagnostics ->
            assertEquals(
                expectedInternalError(),
                ErrorMapper.fromCalculationFailure(
                    CalculationResult.Failure(diagnostics)
                )
            )
        }
    }

    @Test
    fun `duplicate diagnostics should not affect classification`() {
        val internal = diagnostic(
            "CALCULATION_INVALID_OUTPUT"
        )

        val physical = diagnostic("MODEL_FAILURE")

        assertEquals(
            expectedInternalError(),
            ErrorMapper.fromCalculationFailure(
                failureOf(internal, internal, physical)
            )
        )

        assertEquals(
            expectedCalculationFailure(),
            ErrorMapper.fromCalculationFailure(
                failureOf(physical, physical)
            )
        )
    }

    @Test
    fun `reserved codes should require exact case sensitive matching`() {
        reservedCodes.forEach { code ->
            val variants = listOf(
                "${code}_EXTRA",
                "PREFIX_$code",
                code.lowercase(),
                " $code",
                "$code ",
                "$code\n"
            )

            variants.forEach { variant ->
                assertEquals(
                    expectedCalculationFailure(),
                    ErrorMapper.fromCalculationFailure(
                        failureOf(diagnostic(variant))
                    ),
                    variant
                )
            }
        }
    }

    @Test
    fun `reserved code in other diagnostic fields should not affect classification`() {
        reservedCodes.forEach { code ->
            val failure = failureOf(
                Diagnostic(
                    code = "MODEL_FAILURE",
                    message = code,
                    severity = DiagnosticSeverity.ERROR,
                    source = code,
                    details = mapOf(code to code)
                )
            )

            assertEquals(
                expectedCalculationFailure(),
                ErrorMapper.fromCalculationFailure(failure)
            )
        }
    }

    @Test
    fun `classification should not modify original diagnostics`() {
        val details = linkedMapOf(
            "temperature" to "350.0",
            "power" to "25.0"
        )

        val original = Diagnostic(
            code = "CALCULATION_EXECUTION_FAILED",
            message = "Original message",
            severity = DiagnosticSeverity.ERROR,
            source = "Original source",
            details = details
        )

        val diagnostics = mutableListOf(original)
        val failure = CalculationResult.Failure(diagnostics)

        val before = failure.diagnostics.toList()
        val detailsBefore = details.toMap()

        ErrorMapper.fromCalculationFailure(failure)

        assertEquals(before, failure.diagnostics)
        assertEquals(detailsBefore, original.details)
        assertEquals("Original message", original.message)
        assertEquals("Original source", original.source)
        assertSame(original, failure.diagnostics.single())
    }

    // Public error message safety

    @Test
    fun `calculation error messages should not expose diagnostic content`() {
        val hostileValues = listOf(
            "/Users/example/private/config.json",
            "com.thermora.internal.SecretClass",
            "java.lang.IllegalStateException: secret",
            "\u001B[31mSECRET\u001B[0m",
            "secret\r\ninjected line",
            "\u0000\u0001\u0002",
            """{"secret":"private-data"}""",
            "SECRET".repeat(10_000)
        )

        hostileValues.forEach { value ->
            val internal = Diagnostic(
                code = "CALCULATION_EXECUTION_FAILED",
                message = value,
                severity = DiagnosticSeverity.ERROR,
                source = value,
                details = mapOf("secret" to value)
            )

            val physical = internal.copy(
                code = "MODEL_FAILURE"
            )

            assertEquals(
                expectedInternalError(),
                ErrorMapper.fromCalculationFailure(
                    failureOf(internal)
                )
            )

            assertEquals(
                expectedCalculationFailure(),
                ErrorMapper.fromCalculationFailure(
                    failureOf(physical)
                )
            )
        }
    }

    // Response encoding

    @Test
    fun `should map all response encoding errors`() {
        val expected = mapOf(
            ResponseEncodeError.INVALID_RESPONSE to
                    expectedOutputEncodingFailure(),

            ResponseEncodeError.RESPONSE_LIMIT_EXCEEDED to
                    expectedOutputEncodingFailure(),

            ResponseEncodeError.RESPONSE_TOO_LARGE to
                    expectedResponseTooLarge()
        )

        assertEquals(
            ResponseEncodeError.entries.toSet(),
            expected.keys
        )

        expected.forEach { (error, result) ->
            assertEquals(
                result,
                ErrorMapper.fromResponseEncode(error)
            )
        }
    }

    // Output preparation

    @Test
    fun `should map all output preparation errors`() {
        val expected = mapOf(
            OutputWriteError.INVALID_UTF8 to
                    expectedOutputEncodingFailure(),

            OutputWriteError.UNEXPECTED_BOM to
                    expectedOutputEncodingFailure(),

            OutputWriteError.EMPTY_RESPONSE to
                    expectedOutputEncodingFailure(),

            OutputWriteError.RESPONSE_TOO_LARGE to
                    expectedResponseTooLarge()
        )

        assertEquals(
            OutputWriteError.entries.toSet(),
            expected.keys + OutputWriteError.OUTPUT_WRITE_FAILED
        )

        expected.forEach { (error, result) ->
            val failure = OutputWriteResult.Failure(
                error = error,
                message = "Untrusted internal message",
                outputMayBePartial = false
            )

            assertEquals(
                result,
                ErrorMapper.fromOutputPreparation(failure)
            )
        }
    }

    @Test
    fun `should reject output write failure regardless of partial flag`() {
        listOf(false, true).forEach { partial ->
            val failure = OutputWriteResult.Failure(
                error = OutputWriteError.OUTPUT_WRITE_FAILED,
                message = "Write failed",
                outputMayBePartial = partial
            )

            assertFailsWith<IllegalArgumentException> {
                ErrorMapper.fromOutputPreparation(failure)
            }
        }
    }

    @Test
    fun `should reject every output failure marked as potentially partial`() {
        OutputWriteError.entries.forEach { error ->
            val failure = OutputWriteResult.Failure(
                error = error,
                message = "Potentially partial response",
                outputMayBePartial = true
            )

            assertFailsWith<IllegalArgumentException> {
                ErrorMapper.fromOutputPreparation(failure)
            }
        }
    }

    @Test
    fun `output preparation mapping should ignore original message`() {
        val messages = listOf(
            "/private/config.json",
            "java.io.IOException: private information",
            "\u001B[31mSECRET",
            "injected\r\nmessage",
            "SECRET".repeat(10_000)
        )

        messages.forEach { message ->
            val failure = OutputWriteResult.Failure(
                error = OutputWriteError.INVALID_UTF8,
                message = message
            )

            assertEquals(
                expectedOutputEncodingFailure(),
                ErrorMapper.fromOutputPreparation(failure)
            )
        }
    }

    // Configuration and internal failures

    @Test
    fun `should map invalid configuration`() {
        assertEquals(
            expected(
                ProtocolErrorStage.INTERNAL,
                ProtocolErrorCode.INVALID_CONFIGURATION,
                "CLI configuration is invalid",
                CliExitCode.INTERNAL_ERROR
            ),
            ErrorMapper.invalidConfiguration()
        )
    }

    @Test
    fun `should map technical validation failure`() {
        assertEquals(
            expected(
                ProtocolErrorStage.VALIDATION,
                ProtocolErrorCode.VALIDATION_FAILED,
                "Validation could not be performed",
                CliExitCode.INTERNAL_ERROR
            ),
            ErrorMapper.validationFailed()
        )
    }

    @Test
    fun `should map internal error`() {
        assertEquals(
            expectedInternalError(),
            ErrorMapper.internalError()
        )
    }

    // Determinism and concurrency

    @Test
    fun `mapping should remain deterministic across repeated calls`() {
        repeat(256) {
            assertEquals(
                expectedInternalError(),
                ErrorMapper.internalError()
            )

            assertEquals(
                expectedCalculationFailure(),
                ErrorMapper.fromCalculationFailure(
                    failureOf(diagnostic("MODEL_FAILURE"))
                )
            )

            assertEquals(
                expectedResponseTooLarge(),
                ErrorMapper.fromResponseEncode(
                    ResponseEncodeError.RESPONSE_TOO_LARGE
                )
            )

            assertEquals(
                expectedOutputEncodingFailure(),
                ErrorMapper.fromOutputCodec(
                    SnapshotCodecError.INVALID_VALUE
                )
            )
        }
    }

    @Test
    fun `should support concurrent mapping operations`() {
        val executor = Executors.newFixedThreadPool(4)

        try {
            val tasks = (0 until 512).map { index ->
                Callable {
                    when (index % 4) {
                        0 -> assertEquals(
                            expectedInternalError(),
                            ErrorMapper.fromCalculationFailure(
                                failureOf(
                                    diagnostic(
                                        "CALCULATION_EXECUTION_FAILED"
                                    )
                                )
                            )
                        )

                        1 -> assertEquals(
                            expectedCalculationFailure(),
                            ErrorMapper.fromCalculationFailure(
                                failureOf(
                                    diagnostic("MODEL_FAILURE")
                                )
                            )
                        )

                        2 -> assertEquals(
                            expectedResponseTooLarge(),
                            ErrorMapper.fromResponseEncode(
                                ResponseEncodeError.RESPONSE_TOO_LARGE
                            )
                        )

                        else -> assertEquals(
                            expectedOutputEncodingFailure(),
                            ErrorMapper.fromOutputCodec(
                                SnapshotCodecError.INTERNAL_ERROR
                            )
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
                assertTrue(
                    !future.isCancelled,
                    "Mapping task timed out"
                )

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

    private fun diagnostic(
        code: String,
        severity: DiagnosticSeverity = DiagnosticSeverity.ERROR
    ): Diagnostic = Diagnostic(
        code = code,
        message = "Test diagnostic",
        severity = severity
    )

    private fun failureOf(
        vararg diagnostics: Diagnostic
    ): CalculationResult.Failure =
        CalculationResult.Failure(diagnostics.toList())

    private fun expected(
        stage: ProtocolErrorStage,
        code: ProtocolErrorCode,
        message: String,
        exitCode: CliExitCode
    ): MappedError = MappedError(
        error = ProtocolError(
            stage = stage,
            code = code,
            message = message
        ),
        exitCode = exitCode
    )

    private fun expectedInternalError(): MappedError =
        expected(
            ProtocolErrorStage.INTERNAL,
            ProtocolErrorCode.INTERNAL_ERROR,
            "An internal error occurred",
            CliExitCode.INTERNAL_ERROR
        )

    private fun expectedCalculationFailure(): MappedError =
        expected(
            ProtocolErrorStage.CALCULATION,
            ProtocolErrorCode.CALCULATION_FAILED,
            "Calculation could not be completed",
            CliExitCode.CALCULATION_FAILED
        )

    private fun expectedOutputEncodingFailure(): MappedError =
        expected(
            ProtocolErrorStage.OUTPUT,
            ProtocolErrorCode.OUTPUT_ENCODING_FAILED,
            "Response could not be encoded",
            CliExitCode.INTERNAL_ERROR
        )

    private fun expectedResponseTooLarge(): MappedError =
        expected(
            ProtocolErrorStage.OUTPUT,
            ProtocolErrorCode.RESPONSE_TOO_LARGE,
            "Response exceeds the UTF-8 byte limit",
            CliExitCode.INTERNAL_ERROR
        )
}
