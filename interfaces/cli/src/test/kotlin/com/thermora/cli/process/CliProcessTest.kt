package com.thermora.cli.process

import com.thermora.cli.bootstrap.CliBootstrap
import com.thermora.cli.bootstrap.CliRuntime
import com.thermora.cli.execution.CliExitCode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.PrintStream
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import com.thermora.cli.testing.TestModelFixture
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import com.thermora.calculation.api.validation.ValidationReport
import com.thermora.calculation.api.model.CalculationModel
import com.thermora.application.ports.codec.SnapshotCodec
import com.thermora.application.ports.codec.SnapshotCodecResult
import com.thermora.calculation.api.model.CalculationInput
import com.thermora.cli.binding.ModelBinding
import com.thermora.cli.execution.request.RequestPreparationResult
import com.thermora.cli.execution.request.RequestPreparer
import com.thermora.cli.protocol.error.ProtocolErrorCode
import com.thermora.cli.protocol.error.ProtocolErrorStage
import com.thermora.cli.testing.TestInput
import com.thermora.cli.testing.TestOutput
import kotlin.test.assertContentEquals
import kotlin.test.assertIs

class CliProcessTest {

    @Test
    fun `process should execute help command`() {

        val fixture = Fixture()

        val result = fixture.execute("help")

        assertEquals(CliExitCode.SUCCESS, result)

        assertTrue(
            fixture.stdoutText.contains("Thermora CLI")
        )

        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `process should execute default help command`() {

        val fixture = Fixture()

        val result = fixture.execute()

        assertEquals(CliExitCode.SUCCESS, result)

        assertTrue(
            fixture.stdoutText.contains("Usage:")
        )
    }

    @Test
    fun `process should execute version command`() {

        val fixture = Fixture()

        val result = fixture.execute("version")

        assertEquals(CliExitCode.SUCCESS, result)

        assertTrue(
            fixture.stdoutText.contains(
                "\"status\":\"success\""
            )
        )

        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `process should execute list models command`() {

        val fixture = Fixture()

        val result = fixture.execute("list-models")

        assertEquals(CliExitCode.SUCCESS, result)

        assertTrue(
            fixture.stdoutText.contains(
                "sealed-housing-legacy"
            )
        )

        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `process should execute describe model command`() {

        val fixture = Fixture()

        val result = fixture.execute(
            "describe-model",
            "sealed-housing-legacy"
        )

        assertEquals(CliExitCode.SUCCESS, result)

        assertTrue(
            fixture.stdoutText.contains(
                "sealed-housing-legacy"
            )
        )

        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `process should execute describe input schema command`() {

        val fixture = Fixture()

        val result = fixture.execute(
            "describe-model",
            "sealed-housing-legacy",
            "--schema",
            "input"
        )

        assertEquals(CliExitCode.SUCCESS, result)

        assertTrue(
            fixture.stdoutText.contains(
                "\"status\":\"success\""
            )
        )
    }

    @Test
    fun `process should reject empty validation request`() {

        val fixture = Fixture()

        val result = fixture.execute("validate")

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            result
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"code\":\"EMPTY_REQUEST\""
            )
        )

        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `process should reject empty calculation request`() {

        val fixture = Fixture()

        val result = fixture.execute("calculate")

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            result
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"code\":\"EMPTY_REQUEST\""
            )
        )

        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `process should reject unknown command`() {

        val fixture = Fixture()

        val result = fixture.execute(
            "unknown-command"
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            result
        )

        assertEquals("", fixture.stdoutText)

        assertTrue(
            fixture.stderrText.contains(
                "UNKNOWN_COMMAND"
            )
        )
    }

    @Test
    fun `process should reject invalid command arguments`() {

        val fixture = Fixture()

        val result = fixture.execute(
            "version",
            "unexpected"
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            result
        )

        assertEquals("", fixture.stdoutText)

        assertTrue(
            fixture.stderrText.contains(
                "INVALID_ARGUMENTS"
            )
        )
    }

    @Test
    fun `process should not initialize runtime for help`() {

        var calls = 0

        val fixture = Fixture(
            runtimeFactory = {

                calls++

                error("Unexpected runtime initialization")
            }
        )

        val result = fixture.execute("help")

        assertEquals(CliExitCode.SUCCESS, result)
        assertEquals(0, calls)
    }

    @Test
    fun `process should not initialize runtime for version`() {

        var calls = 0

        val fixture = Fixture(
            runtimeFactory = {

                calls++

                error("Unexpected runtime initialization")
            }
        )

        val result = fixture.execute("version")

        assertEquals(CliExitCode.SUCCESS, result)
        assertEquals(0, calls)
    }

    @Test
    fun `process should not initialize runtime for invalid command`() {

        var calls = 0

        val fixture = Fixture(
            runtimeFactory = {

                calls++

                error("Unexpected runtime initialization")
            }
        )

        val result = fixture.execute(
            "unknown-command"
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            result
        )

        assertEquals(0, calls)
    }

    @Test
    fun `process should initialize runtime exactly once`() {

        var calls = 0

        val fixture = Fixture(
            runtimeFactory = {

                calls++

                CliBootstrap.createDefault()
            }
        )

        val result = fixture.execute("list-models")

        assertEquals(CliExitCode.SUCCESS, result)
        assertEquals(1, calls)
    }

    @Test
    fun `process should report unexpected bootstrap failure as JSON`() {

        val fixture = Fixture(
            runtimeFactory = {
                throw IllegalStateException(SECRET)
            }
        )

        val result = fixture.execute("list-models")

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            result
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"code\":\"INTERNAL_ERROR\""
            )
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"requestId\":null"
            )
        )

        assertFalse(
            fixture.stdoutText.contains(SECRET)
        )

        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `process should handle bootstrap cancellation`() {

        val fixture = Fixture(
            runtimeFactory = {
                throw CancellationException(SECRET)
            }
        )

        val result = fixture.execute("calculate")

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            result
        )

        assertEquals("", fixture.stdoutText)

        assertEquals(
            "CLI execution was cancelled\n",
            fixture.stderrText
        )
    }

    @Test
    fun `process should propagate fatal bootstrap error`() {

        val original = LinkageError(SECRET)

        val fixture = Fixture(
            runtimeFactory = {
                throw original
            }
        )

        val thrown = assertFailsWith<LinkageError> {

            fixture.execute("list-models")
        }

        assertSame(original, thrown)

        assertEquals("", fixture.stdoutText)
        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `process should handle unexpected input exception`() {

        val input = object : InputStream() {

            override fun read(): Int {
                throw IllegalStateException(SECRET)
            }
        }

        val fixture = Fixture(
            input = input
        )

        val result = fixture.execute("calculate")

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            result
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"code\":\"INTERNAL_ERROR\""
            )
        )

        assertFalse(
            fixture.stdoutText.contains(SECRET)
        )
    }

    @Test
    fun `process should create isolated response writer for every invocation`() {

        val fixture = Fixture()

        repeat(2) {

            val result = fixture.execute("version")

            assertEquals(
                CliExitCode.SUCCESS,
                result
            )
        }

        val responses = fixture.stdoutText
            .lineSequence()
            .filter { it.isNotBlank() }
            .toList()

        assertEquals(2, responses.size)

        assertEquals(
            responses[0],
            responses[1]
        )
    }

    @Test
    fun `process should initialize separate runtime for every invocation`() {

        var calls = 0

        val fixture = Fixture(
            runtimeFactory = {

                calls++

                CliBootstrap.createDefault()
            }
        )

        repeat(2) {

            assertEquals(
                CliExitCode.SUCCESS,
                fixture.execute("list-models")
            )
        }

        assertEquals(2, calls)
    }

    @Test
    fun `process should not close supplied streams`() {

        var inputClosed = false
        var outputClosed = false
        var errorClosed = false

        val input = object :
            ByteArrayInputStream(byteArrayOf()) {

            override fun close() {
                inputClosed = true
            }
        }

        val output = object :
            ByteArrayOutputStream() {

            override fun close() {
                outputClosed = true
            }
        }

        val error = object :
            ByteArrayOutputStream() {

            override fun close() {
                errorClosed = true
            }
        }

        val process = CliProcess(
            input = input,
            output = PrintStream(output),
            errorOutput = PrintStream(error)
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            process.execute(arrayOf("calculate"))
        )

        assertFalse(inputClosed)
        assertFalse(outputClosed)
        assertFalse(errorClosed)
    }

    @Test
    fun `process should stop before metadata access after interrupted factory returns`() {
        val previous = Thread.interrupted()
        try {
            val model = TestModelFixture()
            var descriptorReads = 0
            var schemaReads = 0
            val binding = ModelBinding(
                model = object : CalculationModel<TestInput, TestOutput> by model.model {
                    override val descriptor
                        get() = model.descriptor.also { descriptorReads++ }
                },
                inputCodec = object : SnapshotCodec<TestInput> by model.inputCodec {
                    override val schema
                        get() = model.inputSchema.also { schemaReads++ }
                },
                outputCodec = object : SnapshotCodec<TestOutput> by model.outputCodec {
                    override val schema
                        get() = model.outputSchema.also { schemaReads++ }
                }
            )
            val runtime = CliBootstrap.create(listOf(binding))
            val modelId = model.descriptor.id.value
            val cases = listOf(
                arrayOf("list-models"),
                arrayOf("describe-model", modelId),
                arrayOf("describe-model", modelId, "--schema", "input"),
                arrayOf("describe-model", modelId, "--schema", "output")
            )
            for (args in cases) {
                descriptorReads = 0
                schemaReads = 0
                val fixture = Fixture(runtimeFactory = {
                    Thread.currentThread().interrupt()
                    runtime
                })
                assertEquals(CliExitCode.INTERNAL_ERROR, fixture.execute(*args))
                assertEquals(0, descriptorReads)
                assertEquals(0, schemaReads)
                assertEquals("", fixture.stdoutText)
                assertEquals("CLI execution was interrupted\n", fixture.stderrText)
                assertTrue(Thread.currentThread().isInterrupted)
                Thread.interrupted()
            }
        } finally {
            Thread.interrupted()
            if (previous) Thread.currentThread().interrupt()
        }
    }

    @Test
    fun `process should not execute command when thread is interrupted`() {

        val previous = Thread.interrupted()

        try {

            Thread.currentThread().interrupt()

            var calls = 0

            val fixture = Fixture(
                runtimeFactory = {

                    calls++

                    CliBootstrap.createDefault()
                }
            )

            val result = fixture.execute(
                "list-models"
            )

            assertEquals(
                CliExitCode.INTERNAL_ERROR,
                result
            )

            assertEquals(0, calls)
            assertEquals("", fixture.stdoutText)

            assertTrue(
                Thread.currentThread().isInterrupted
            )

        } finally {

            Thread.interrupted()

            if (previous) {
                Thread.currentThread().interrupt()
            }
        }
    }

    @Test
    fun `process should preserve trusted identifier after calculate codec exception`() {

        assertTrustedIdentifierAfterCodecFailure(
            command = "calculate"
        )
    }

    @Test
    fun `process should preserve trusted identifier after validate codec exception`() {

        assertTrustedIdentifierAfterCodecFailure(
            command = "validate"
        )
    }

    @Test
    fun `calculate should reject an incompatible value returned by a registered input codec`() {
        val wrongInput = object : CalculationInput {}
        val model = TestModelFixture(decodeInput = {
            @Suppress("UNCHECKED_CAST")
            val result = SnapshotCodecResult.Success(wrongInput) as SnapshotCodecResult<TestInput>
            result
        })
        val request = modelRequest().encodeToByteArray()
        val preparation = assertIs<RequestPreparationResult.Failure>(
            RequestPreparer(model.registry).prepare(request.inputStream())
        )
        assertEquals(TRUSTED_REQUEST_ID, preparation.requestId)
        assertEquals(CliExitCode.INTERNAL_ERROR, preparation.error.exitCode)
        assertEquals(ProtocolErrorStage.INTERNAL, preparation.error.error.stage)
        assertEquals(ProtocolErrorCode.INTERNAL_ERROR, preparation.error.error.code)
        assertEquals("An internal error occurred", preparation.error.error.message)
        assertEquals(1, model.inputCodec.decodeCalls)

        val input = object : ByteArrayInputStream(request) {
            var closes = 0

            override fun close() {
                closes++
            }
        }
        class Sink : OutputStream() {
            val bytes = ByteArrayOutputStream()
            var writes = 0
            var flushes = 0
            var closes = 0

            override fun write(value: Int) = error("expected bulk write")
            override fun write(buffer: ByteArray) {
                writes++
                bytes.write(buffer)
            }
            override fun flush() {
                flushes++
            }
            override fun close() {
                closes++
            }
        }

        val stdout = Sink()
        val stderr = Sink()
        val process = CliProcess(input, stdout, stderr) { CliBootstrap.create(listOf(model.binding)) }

        assertEquals(CliExitCode.INTERNAL_ERROR, process.execute(arrayOf("calculate")))
        val expected = """{"protocolVersion":1,"requestId":"$TRUSTED_REQUEST_ID","status":"failure","error":{"stage":"internal","code":"INTERNAL_ERROR","message":"An internal error occurred"},"diagnostics":[]}"""
        assertContentEquals((expected + "\n").encodeToByteArray(), stdout.bytes.toByteArray())
        assertEquals(1, stdout.writes)
        assertEquals(1, stdout.flushes)
        assertContentEquals(byteArrayOf(), stderr.bytes.toByteArray())
        assertEquals(0, stderr.writes)
        assertEquals(0, stderr.flushes)
        assertEquals(0, input.closes)
        assertEquals(0, stdout.closes)
        assertEquals(0, stderr.closes)
        assertEquals(2, model.inputCodec.decodeCalls)
        assertEquals(0, model.model.validateCalls)
        assertEquals(0, model.model.calculateCalls)
        assertEquals(0, model.outputCodec.encodeCalls)
    }

    @Test
    fun `process should preserve trusted identifier for unknown model`() {

        val model = TestModelFixture()

        val fixture = Fixture(
            input = modelRequest(
                modelId = "unknown-model"
            ).byteInputStream(Charsets.UTF_8),
            runtimeFactory = {
                CliBootstrap.create(listOf(model.binding))
            }
        )

        val result = fixture.execute("calculate")

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            result
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"requestId\":\"$TRUSTED_REQUEST_ID\""
            )
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"code\":\"MODEL_NOT_FOUND\""
            )
        )

        assertEquals("", fixture.stderrText)
        assertEquals(0, model.inputCodec.decodeCalls)
    }

    @Test
    fun `process should preserve trusted identifier for protocol failure`() {

        val model = TestModelFixture()

        val fixture = Fixture(
            input = modelRequest(
                protocolVersion = 2
            ).byteInputStream(Charsets.UTF_8),
            runtimeFactory = {
                CliBootstrap.create(listOf(model.binding))
            }
        )

        val result = fixture.execute("validate")

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            result
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"requestId\":\"$TRUSTED_REQUEST_ID\""
            )
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"code\":\"UNSUPPORTED_PROTOCOL_VERSION\""
            )
        )

        assertEquals("", fixture.stderrText)
        assertEquals(0, model.inputCodec.decodeCalls)
    }

    @Test
    fun `process should not trust identifier before request decoding`() {

        val fixture = Fixture(
            input = modelRequest()
                .byteInputStream(Charsets.UTF_8),
            runtimeFactory = {
                throw IllegalStateException(SECRET)
            }
        )

        val result = fixture.execute("calculate")

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            result
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"requestId\":null"
            )
        )

        assertFalse(
            fixture.stdoutText.contains(TRUSTED_REQUEST_ID)
        )

        assertFalse(
            fixture.stdoutText.contains(SECRET)
        )

        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `process should not retain trusted identifier between invocations`() {

        val model = TestModelFixture(
            decodeInput = {
                throw IllegalStateException(SECRET)
            }
        )

        val fixture = Fixture(
            input = modelRequest()
                .byteInputStream(Charsets.UTF_8),
            runtimeFactory = {
                CliBootstrap.create(listOf(model.binding))
            }
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute("calculate")
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute("calculate")
        )

        val responses = fixture.stdoutText
            .lineSequence()
            .filter { it.isNotBlank() }
            .toList()

        assertEquals(2, responses.size)

        assertTrue(
            responses[0].contains(
                "\"requestId\":\"$TRUSTED_REQUEST_ID\""
            )
        )

        assertTrue(
            responses[1].contains(
                "\"requestId\":null"
            )
        )

        assertTrue(
            responses[1].contains(
                "\"code\":\"EMPTY_REQUEST\""
            )
        )

        assertEquals("", fixture.stderrText)
    }

    @Test
    fun `process should not emit JSON after cancellation with trusted identifier`() {

        val model = TestModelFixture(
            decodeInput = {
                throw CancellationException(SECRET)
            }
        )

        val fixture = Fixture(
            input = modelRequest()
                .byteInputStream(Charsets.UTF_8),
            runtimeFactory = {
                CliBootstrap.create(listOf(model.binding))
            }
        )

        val result = fixture.execute("calculate")

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            result
        )

        assertEquals("", fixture.stdoutText)

        assertEquals(
            "CLI execution was cancelled\n",
            fixture.stderrText
        )

        assertEquals(1, model.inputCodec.decodeCalls)
    }

    @Test
    fun `process should handle help output IOException`() {

        val result = executeHelpWithFailure(
            IOException(SECRET)
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            result.exitCode
        )

        assertEquals(1, result.writeCalls)
        assertEquals("", result.stderr)
    }

    @Test
    fun `process should sanitize unexpected help output failure`() {

        val result = executeHelpWithFailure(
            IllegalStateException(SECRET)
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            result.exitCode
        )

        assertEquals(1, result.writeCalls)

        assertEquals(
            "An internal error occurred\n",
            result.stderr
        )

        assertFalse(result.stderr.contains(SECRET))
    }

    @Test
    fun `process should handle help cancellation without JSON`() {

        val result = executeHelpWithFailure(
            CancellationException(SECRET)
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            result.exitCode
        )

        assertEquals(1, result.writeCalls)

        assertEquals(
            "CLI execution was cancelled\n",
            result.stderr
        )
    }

    @Test
    fun `process should not report success after swallowed help interruption`() {

        val previous = Thread.interrupted()

        try {

            val result = executeHelpWithFailure(
                InterruptedIOException(SECRET)
            )

            assertEquals(
                CliExitCode.INTERNAL_ERROR,
                result.exitCode
            )

            assertEquals(1, result.writeCalls)

            assertEquals(
                "CLI execution was interrupted\n",
                result.stderr
            )

            assertTrue(
                Thread.currentThread().isInterrupted
            )

        } finally {

            Thread.interrupted()

            if (previous) {
                Thread.currentThread().interrupt()
            }
        }
    }

    @Test
    fun `process should propagate fatal help output failure`() {

        val original = LinkageError(SECRET)

        val actual = assertFailsWith<LinkageError> {

            executeHelpWithFailure(original)
        }

        assertSame(original, actual)
    }

    @Test
    fun `process should execute successful physical validation`() {

        val model = TestModelFixture()

        val fixture = Fixture(
            input = modelRequest()
                .byteInputStream(Charsets.UTF_8),
            runtimeFactory = {
                CliBootstrap.create(listOf(model.binding))
            }
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute("validate")
        )

        assertEquals(
            """{"protocolVersion":1,"requestId":"$TRUSTED_REQUEST_ID","status":"success","data":{"modelId":"${TestModelFixture.MODEL_ID}","modelVersion":"${TestModelFixture.MODEL_VERSION}","isValid":true,"hasWarnings":false},"diagnostics":[]}""" +
                    "\n",
            fixture.stdoutText
        )

        assertEquals("", fixture.stderrText)

        assertValidationExecutedOnce(model)
    }

    @Test
    fun `process should preserve trusted identifier after validation exception`() {

        val model = TestModelFixture(
            validate = {
                throw IllegalStateException(SECRET)
            }
        )

        val fixture = Fixture(
            input = modelRequest()
                .byteInputStream(Charsets.UTF_8),
            runtimeFactory = {
                CliBootstrap.create(listOf(model.binding))
            }
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute("validate")
        )

        assertEquals(
            """{"protocolVersion":1,"requestId":"$TRUSTED_REQUEST_ID","status":"failure","error":{"stage":"internal","code":"INTERNAL_ERROR","message":"An internal error occurred"},"diagnostics":[]}""" +
                    "\n",
            fixture.stdoutText
        )

        assertEquals("", fixture.stderrText)

        assertFalse(
            fixture.stdoutText.contains(SECRET)
        )

        assertValidationExecutedOnce(model)
    }

    @Test
    fun `process should handle validation cancellation without JSON`() {

        val model = TestModelFixture(
            validate = {
                throw CancellationException(SECRET)
            }
        )

        val fixture = Fixture(
            input = modelRequest()
                .byteInputStream(Charsets.UTF_8),
            runtimeFactory = {
                CliBootstrap.create(listOf(model.binding))
            }
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute("validate")
        )

        assertEquals("", fixture.stdoutText)

        assertEquals(
            "CLI execution was cancelled\n",
            fixture.stderrText
        )

        assertValidationExecutedOnce(model)
    }

    @Test
    fun `process should handle validation InterruptedException without JSON`() {

        assertInterruptedValidation {

            throw InterruptedException(SECRET)
        }
    }

    @Test
    fun `process should handle validation interrupt flag without JSON`() {

        assertInterruptedValidation {

            Thread.currentThread().interrupt()

            ValidationReport.valid()
        }
    }

    @Test
    fun `process should propagate fatal validation error unchanged`() {

        val original = LinkageError(SECRET)

        val model = TestModelFixture(
            validate = {
                throw original
            }
        )

        val fixture = Fixture(
            input = modelRequest()
                .byteInputStream(Charsets.UTF_8),
            runtimeFactory = {
                CliBootstrap.create(listOf(model.binding))
            }
        )

        val actual = assertFailsWith<LinkageError> {

            fixture.execute("validate")
        }

        assertSame(original, actual)

        assertEquals("", fixture.stdoutText)
        assertEquals("", fixture.stderrText)

        assertValidationExecutedOnce(model)
    }

    @Test
    fun `process should execute successful calculation`() {

        val model = TestModelFixture()

        val fixture = Fixture(
            input = modelRequest()
                .byteInputStream(Charsets.UTF_8),
            runtimeFactory = {
                CliBootstrap.create(listOf(model.binding))
            }
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute("calculate")
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"requestId\":\"$TRUSTED_REQUEST_ID\""
            )
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"status\":\"success\""
            )
        )

        assertEquals(
            1,
            fixture.stdoutText.count { it == '\n' }
        )

        assertTrue(fixture.stdoutText.endsWith("\n"))
        assertEquals("", fixture.stderrText)

        assertEquals(1, model.inputCodec.decodeCalls)
        assertEquals(1, model.model.calculateCalls)
        assertEquals(1, model.outputCodec.encodeCalls)

        assertEquals(0, model.inputCodec.encodeCalls)
        assertEquals(0, model.outputCodec.decodeCalls)
    }

    @Test
    fun `process should not read input for informational commands`() {

        val commands = listOf(
            arrayOf("help"),
            arrayOf("version"),
            arrayOf("list-models"),
            arrayOf(
                "describe-model",
                "sealed-housing-legacy"
            ),
            arrayOf(
                "describe-model",
                "sealed-housing-legacy",
                "--schema",
                "input"
            ),
            arrayOf(
                "describe-model",
                "sealed-housing-legacy",
                "--schema",
                "output"
            )
        )

        for (command in commands) {

            var readCalls = 0

            val input = object : InputStream() {

                override fun read(): Int {

                    readCalls++

                    error("Unexpected input read")
                }
            }

            val fixture = Fixture(input = input)

            assertEquals(
                CliExitCode.SUCCESS,
                fixture.execute(*command),
                command.joinToString(" ")
            )

            assertEquals(0, readCalls)
            assertEquals("", fixture.stderrText)
        }
    }

    @Test
    fun `process should support direct output streams`() {

        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()

        val process = CliProcess(
            input = ByteArrayInputStream(byteArrayOf()),
            output = stdout,
            errorOutput = stderr
        )

        assertEquals(
            CliExitCode.SUCCESS,
            process.execute(arrayOf("version"))
        )

        val response = stdout.toString(Charsets.UTF_8)

        assertTrue(
            response.contains("\"status\":\"success\"")
        )

        assertEquals(
            1,
            response.count { it == '\n' }
        )

        assertTrue(response.endsWith("\n"))

        assertEquals(0, stderr.size())
    }

    @Test
    fun `process should handle direct machine output IOException`() {

        val result = executeVersionWithFailure(
            IOException(SECRET)
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            result.exitCode
        )

        assertEquals(1, result.writeCalls)
        assertEquals(0, result.flushCalls)

        assertEquals(
            "Failed to write response to output stream\n",
            result.stderr
        )

        assertFalse(result.stderr.contains(SECRET))
    }

    @Test
    fun `process should not retry unexpected machine output failure`() {

        val result = executeVersionWithFailure(
            IllegalStateException(SECRET)
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            result.exitCode
        )

        assertEquals(1, result.writeCalls)
        assertEquals(0, result.flushCalls)

        assertEquals(
            "An internal error occurred\n",
            result.stderr
        )

        assertFalse(result.stderr.contains(SECRET))
    }

    @Test
    fun `process should not retry cancelled machine output`() {

        val result = executeVersionWithFailure(
            CancellationException(SECRET)
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            result.exitCode
        )

        assertEquals(1, result.writeCalls)
        assertEquals(0, result.flushCalls)

        assertEquals(
            "CLI execution was cancelled\n",
            result.stderr
        )
    }

    @Test
    fun `process should propagate fatal machine output failure`() {

        val original = LinkageError(SECRET)

        val actual = assertFailsWith<LinkageError> {

            executeVersionWithFailure(original)
        }

        assertSame(original, actual)
    }

    @Test
    fun `process should not append another response after partial output`() {

        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()

        var writeCalls = 0
        var flushCalls = 0

        val output = object : OutputStream() {

            override fun write(value: Int) {

                writeCalls++

                stdout.write(value)

                throw IOException(SECRET)
            }

            override fun write(
                bytes: ByteArray,
                offset: Int,
                length: Int
            ) {

                writeCalls++

                stdout.write(
                    bytes,
                    offset,
                    minOf(5, length)
                )

                throw IOException(SECRET)
            }

            override fun flush() {

                flushCalls++
            }
        }

        val process = CliProcess(
            output = output,
            errorOutput = stderr
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            process.execute(arrayOf("version"))
        )

        assertEquals(1, writeCalls)
        assertEquals(0, flushCalls)

        assertEquals(5, stdout.size())

        assertEquals(
            "{\"pro",
            stdout.toString(Charsets.UTF_8)
        )

        assertEquals(
            "Failed to write response to output stream\n",
            stderr.toString(Charsets.UTF_8)
        )
    }

    @Test
    fun `process should terminate when both output streams fail`() {

        var stdoutCalls = 0
        var stderrCalls = 0

        val output = object : OutputStream() {

            override fun write(value: Int) {

                stdoutCalls++

                throw IOException(SECRET)
            }

            override fun write(
                bytes: ByteArray,
                offset: Int,
                length: Int
            ) {

                stdoutCalls++

                throw IOException(SECRET)
            }
        }

        val errorOutput = object : OutputStream() {

            override fun write(value: Int) {

                stderrCalls++

                throw IOException(SECRET)
            }

            override fun write(
                bytes: ByteArray,
                offset: Int,
                length: Int
            ) {

                stderrCalls++

                throw IOException(SECRET)
            }
        }

        val process = CliProcess(
            output = output,
            errorOutput = errorOutput
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            process.execute(arrayOf("version"))
        )

        assertEquals(1, stdoutCalls)
        assertEquals(1, stderrCalls)
    }

    @Test
    fun `process should recover on next independent invocation`() {

        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()

        var writeCalls = 0

        val output = object : OutputStream() {

            override fun write(value: Int) {

                write(
                    byteArrayOf(value.toByte()),
                    0,
                    1
                )
            }

            override fun write(
                bytes: ByteArray,
                offset: Int,
                length: Int
            ) {

                writeCalls++

                if (writeCalls == 1) {

                    throw IOException(SECRET)
                }

                stdout.write(bytes, offset, length)
            }
        }

        val process = CliProcess(
            output = output,
            errorOutput = stderr
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            process.execute(arrayOf("version"))
        )

        assertEquals(0, stdout.size())

        assertEquals(
            CliExitCode.SUCCESS,
            process.execute(arrayOf("version"))
        )

        assertEquals(2, writeCalls)

        val response = stdout.toString(Charsets.UTF_8)

        assertTrue(
            response.contains("\"status\":\"success\"")
        )

        assertEquals(
            1,
            response.count { it == '\n' }
        )

        assertEquals(
            "Failed to write response to output stream\n",
            stderr.toString(Charsets.UTF_8)
        )
    }

    @Test
    fun `process should not retain output mode between invocations`() {

        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()

        val process = CliProcess(
            output = stdout,
            errorOutput = stderr,
            runtimeFactory = {
                throw IllegalStateException(SECRET)
            }
        )

        assertEquals(
            CliExitCode.SUCCESS,
            process.execute(arrayOf("help"))
        )

        assertTrue(
            stdout.toString(Charsets.UTF_8)
                .contains("Thermora CLI")
        )

        stdout.reset()

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            process.execute(arrayOf("list-models"))
        )

        val response = stdout.toString(Charsets.UTF_8)

        assertEquals(
            """{"protocolVersion":1,"requestId":null,"status":"failure","error":{"stage":"internal","code":"INTERNAL_ERROR","message":"An internal error occurred"},"diagnostics":[]}""" +
                    "\n",
            response
        )

        assertEquals(0, stderr.size())
    }

    @Test
    fun `process should not close direct output streams`() {

        var stdoutCloseCalls = 0
        var stderrCloseCalls = 0

        val stdout = object : ByteArrayOutputStream() {

            override fun close() {

                stdoutCloseCalls++
            }
        }

        val stderr = object : ByteArrayOutputStream() {

            override fun close() {

                stderrCloseCalls++
            }
        }

        val process = CliProcess(
            output = stdout,
            errorOutput = stderr
        )

        assertEquals(
            CliExitCode.SUCCESS,
            process.execute(arrayOf("version"))
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            process.execute(arrayOf("unknown-command"))
        )

        assertEquals(0, stdoutCloseCalls)
        assertEquals(0, stderrCloseCalls)
    }

    private fun assertValidationExecutedOnce(
        model: TestModelFixture
    ) {

        assertEquals(1, model.inputCodec.decodeCalls)
        assertEquals(1, model.model.validateCalls)
        assertEquals(0, model.model.calculateCalls)
        assertEquals(0, model.inputCodec.encodeCalls)
        assertEquals(0, model.outputCodec.decodeCalls)
        assertEquals(0, model.outputCodec.encodeCalls)
    }

    private fun assertInterruptedValidation(
        validation: () -> ValidationReport
    ) {

        val previous = Thread.interrupted()

        try {

            val model = TestModelFixture(
                validate = {
                    validation()
                }
            )

            val fixture = Fixture(
                input = modelRequest()
                    .byteInputStream(Charsets.UTF_8),
                runtimeFactory = {
                    CliBootstrap.create(listOf(model.binding))
                }
            )

            assertEquals(
                CliExitCode.INTERNAL_ERROR,
                fixture.execute("validate")
            )

            assertEquals("", fixture.stdoutText)

            assertEquals(
                "CLI execution was interrupted\n",
                fixture.stderrText
            )

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertValidationExecutedOnce(model)

        } finally {

            Thread.interrupted()

            if (previous) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private fun assertTrustedIdentifierAfterCodecFailure(
        command: String
    ) {

        val model = TestModelFixture(
            decodeInput = {
                throw IllegalStateException(SECRET)
            }
        )

        val fixture = Fixture(
            input = modelRequest()
                .byteInputStream(Charsets.UTF_8),
            runtimeFactory = {
                CliBootstrap.create(listOf(model.binding))
            }
        )

        val result = fixture.execute(command)

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            result
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"requestId\":\"$TRUSTED_REQUEST_ID\""
            )
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"status\":\"failure\""
            )
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"code\":\"INTERNAL_ERROR\""
            )
        )

        assertTrue(
            fixture.stdoutText.contains(
                "\"message\":\"An internal error occurred\""
            )
        )

        assertFalse(
            fixture.stdoutText.contains(SECRET)
        )

        assertEquals(
            1,
            fixture.stdoutText.count { it == '\n' }
        )

        assertTrue(
            fixture.stdoutText.endsWith("\n")
        )

        assertEquals("", fixture.stderrText)

        assertEquals(1, model.inputCodec.decodeCalls)

        assertEquals(0, model.model.validateCalls)

        assertEquals(0, model.model.calculateCalls)
    }

    private fun modelRequest(
        protocolVersion: Int = 1,
        requestId: String = TRUSTED_REQUEST_ID,
        modelId: String = TestModelFixture.MODEL_ID
    ): String =
        """
    {
        "protocolVersion":$protocolVersion,
        "requestId":"$requestId",
        "modelId":"$modelId",
        "modelVersion":"${TestModelFixture.MODEL_VERSION}",
        "input":{
            "schemaId":"${TestModelFixture.INPUT_SCHEMA_ID}",
            "schemaVersion":${TestModelFixture.SCHEMA_VERSION},
            "payload":{"value":42.0}
        }
    }
    """.trimIndent()

    private class Fixture(
        input: InputStream =
            ByteArrayInputStream(byteArrayOf()),

        runtimeFactory: () -> CliRuntime = {
            CliBootstrap.createDefault()
        }
    ) {

        private val stdout =
            ByteArrayOutputStream()

        private val stderr =
            ByteArrayOutputStream()

        private val process = CliProcess(
            input = input,
            output = PrintStream(
                stdout,
                false,
                Charsets.UTF_8
            ),
            errorOutput = PrintStream(
                stderr,
                false,
                Charsets.UTF_8
            ),
            runtimeFactory = runtimeFactory
        )

        fun execute(
            vararg args: String
        ): CliExitCode {

            return process.execute(
                arrayOf(*args)
            )
        }

        val stdoutText: String
            get() = stdout.toString(Charsets.UTF_8)

        val stderrText: String
            get() = stderr.toString(Charsets.UTF_8)
    }

    private companion object {

        const val SECRET =
            "PRIVATE_RUNTIME_FAILURE_001"

        const val TRUSTED_REQUEST_ID =
            "Project_42.calc-001"
    }

    private fun executeHelpWithFailure(
        failure: Throwable
    ): HelpFailureResult {

        var writeCalls = 0
        var runtimeCalls = 0

        val output = object : OutputStream() {

            override fun write(value: Int) {

                writeCalls++

                throw failure
            }

            override fun write(
                bytes: ByteArray,
                offset: Int,
                length: Int
            ) {

                writeCalls++

                throw failure
            }
        }

        val stderr = ByteArrayOutputStream()

        val process = CliProcess(
            input = ByteArrayInputStream(
                byteArrayOf()
            ),
            output = PrintStream(
                output,
                false,
                Charsets.UTF_8
            ),
            errorOutput = PrintStream(
                stderr,
                false,
                Charsets.UTF_8
            ),
            runtimeFactory = {

                runtimeCalls++

                error("Unexpected runtime initialization")
            }
        )

        val exitCode = process.execute(
            arrayOf("help")
        )

        assertEquals(0, runtimeCalls)

        return HelpFailureResult(
            exitCode = exitCode,
            writeCalls = writeCalls,
            stderr = stderr.toString(Charsets.UTF_8)
        )
    }

    private data class HelpFailureResult(
        val exitCode: CliExitCode,
        val writeCalls: Int,
        val stderr: String
    )

    private fun executeVersionWithFailure(
        failure: Throwable
    ): VersionFailureResult {

        var writeCalls = 0
        var flushCalls = 0
        var runtimeCalls = 0

        val output = object : OutputStream() {

            override fun write(value: Int) {

                writeCalls++

                throw failure
            }

            override fun write(
                bytes: ByteArray,
                offset: Int,
                length: Int
            ) {

                writeCalls++

                throw failure
            }

            override fun flush() {

                flushCalls++
            }
        }

        val stderr = ByteArrayOutputStream()

        val process = CliProcess(
            input = ByteArrayInputStream(byteArrayOf()),
            output = output,
            errorOutput = stderr,
            runtimeFactory = {

                runtimeCalls++

                error("Unexpected runtime initialization")
            }
        )

        val exitCode = process.execute(
            arrayOf("version")
        )

        assertEquals(0, runtimeCalls)

        return VersionFailureResult(
            exitCode = exitCode,
            writeCalls = writeCalls,
            flushCalls = flushCalls,
            stderr = stderr.toString(Charsets.UTF_8)
        )
    }

    private data class VersionFailureResult(
        val exitCode: CliExitCode,
        val writeCalls: Int,
        val flushCalls: Int,
        val stderr: String
    )
}
