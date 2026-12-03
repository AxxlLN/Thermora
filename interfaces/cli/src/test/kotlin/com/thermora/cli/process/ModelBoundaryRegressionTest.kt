package com.thermora.cli.process

import com.thermora.calculation.api.validation.ValidationReport
import com.thermora.cli.bootstrap.CliBootstrap
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.request.RequestPreparationResult
import com.thermora.cli.execution.request.RequestPreparer
import com.thermora.cli.testing.TestModelFixture
import com.thermora.cli.testing.TestOutput
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import com.thermora.foundation.common.result.CalculationResult
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.UncheckedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ModelBoundaryRegressionTest {
    enum class Fault(val create: () -> Throwable) {
        IO_INTERRUPT({ InterruptedIOException(SECRET) }),
        WRAPPED_IO_INTERRUPT({ UncheckedIOException(InterruptedIOException(SECRET)) }),
        TIMEOUT({ SocketTimeoutException(SECRET) }),
        WRAPPED_TIMEOUT({ UncheckedIOException(SocketTimeoutException(SECRET)) }),
        DIRECT_INTERRUPT({ InterruptedException(SECRET) }),
        CANCELLATION({ CancellationException(SECRET) }),
        ERROR({ LinkageError(SECRET) }),
        FATAL_CAUSE({ IllegalArgumentException(SECRET, LinkageError()) }),
        FATAL_SUPPRESSED({ IllegalArgumentException(SECRET).apply { addSuppressed(LinkageError()) } }),
        CHANGING_FATAL_CAUSE({ ChangingFatalCause() }),
        ORDINARY({ IllegalArgumentException(SECRET) })
    }

    @Test
    fun `preserves the model outcome on both Core execution paths`() {
        Fault.entries.forEach(::assertModelFault)
    }

    private fun assertModelFault(fault: Fault) {
        for (inValidation in listOf(false, true)) {
            for (flagged in listOf(false, true)) {
                val original = fault.create()
                val fail: () -> Nothing = {
                    if (flagged) Thread.currentThread().interrupt()
                    throw original
                }
                val model = TestModelFixture(
                    validate = { if (inValidation) fail() else ValidationReport.of(warning) },
                    calculate = { fail() }
                )
                val fixture = Invocation(model)
                val label = "$fault, validation=$inValidation, flag=$flagged"
                try {
                    val fatal = fault in listOf(Fault.ERROR, Fault.FATAL_CAUSE, Fault.FATAL_SUPPRESSED, Fault.CHANGING_FATAL_CAUSE)
                    if (fatal) {
                        assertSame(original, assertFails { fixture.execute() }, label)
                        fixture.assertDelivery(0, 0, "")
                    } else {
                        assertEquals(CliExitCode.INTERNAL_ERROR, fixture.execute(), label)
                        when {
                            flagged || fault in listOf(Fault.IO_INTERRUPT, Fault.WRAPPED_IO_INTERRUPT, Fault.DIRECT_INTERRUPT) ->
                                fixture.assertDelivery(0, 1, "CLI execution was interrupted\n")
                            fault == Fault.CANCELLATION ->
                                fixture.assertDelivery(0, 1, "CLI execution was cancelled\n")
                            else -> {
                                fixture.assertDelivery(1, 0, "")
                                assertTrue(fixture.out.utf8.contains("\"requestId\":\"trusted-model-case\""), label)
                                assertTrue(fixture.out.utf8.contains("\"code\":\"INTERNAL_ERROR\""), label)
                                assertTrue(fixture.out.utf8.contains("\"code\":\"CALCULATION_EXECUTION_FAILED\""), label)
                                assertEquals(!inValidation, fixture.out.utf8.contains("\"severity\":\"warning\""), label)
                            }
                        }
                    }
                    assertEquals(flagged || fault == Fault.DIRECT_INTERRUPT, Thread.currentThread().isInterrupted, label)
                    assertEquals(1, model.model.validateCalls, label)
                    assertEquals(if (inValidation) 0 else 1, model.model.calculateCalls, label)
                    assertEquals(0, model.outputCodec.encodeCalls, label)
                    if (original is ChangingFatalCause) assertEquals(1, original.reads, label)
                } finally {
                    Thread.interrupted()
                }
            }
        }
    }

    @Test
    fun `executor unwraps Core abort to the original interrupt or cancellation`() {
        val failures = listOf(
            InterruptedException(SECRET),
            InterruptedIOException(SECRET),
            UncheckedIOException(InterruptedIOException(SECRET)),
            CancellationException(SECRET)
        )
        for (original in failures) {
            for (inValidation in listOf(false, true)) {
                val model = TestModelFixture(
                    validate = { if (inValidation) throw original else ValidationReport.valid() },
                    calculate = { throw original }
                )
                val runtime = CliBootstrap.create(listOf(model.binding))
                val prepared = assertIs<RequestPreparationResult.Success>(
                    RequestPreparer(runtime.bindings).prepare(request.byteInputStream())
                )
                try {
                    assertSame(original, assertFails { runtime.calculations.execute(prepared.request) })
                    assertEquals(original is InterruptedException, Thread.currentThread().isInterrupted)
                    assertEquals(1, model.model.validateCalls)
                    assertEquals(if (inValidation) 0 else 1, model.model.calculateCalls)
                } finally {
                    Thread.interrupted()
                }
            }
        }
    }

    @Test
    fun `interrupt after either kind of validation report stops calculation`() {
        listOf(true, false).forEach(::assertInterruptedValidation)
    }

    private fun assertInterruptedValidation(valid: Boolean) {
        val model = TestModelFixture(
            validate = {
                Thread.currentThread().interrupt()
                if (valid) ValidationReport.valid() else ValidationReport.of(error)
            },
            calculate = {
                Thread.interrupted()
                CalculationResult.Success(TestOutput())
            }
        )
        val fixture = Invocation(model)
        try {
            assertEquals(CliExitCode.INTERNAL_ERROR, fixture.execute())
            assertTrue(Thread.currentThread().isInterrupted)
            fixture.assertDelivery(0, 1, "CLI execution was interrupted\n")
            assertEquals(1, model.model.validateCalls)
            assertEquals(0, model.model.calculateCalls)
            assertEquals(0, model.outputCodec.encodeCalls)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `preserves normal execution and physical validation results`() {
        listOf(true, false).forEach(::assertNormalExecution)
    }

    private fun assertNormalExecution(valid: Boolean) {
        val model = TestModelFixture(validate = {
            if (valid) ValidationReport.valid() else ValidationReport.of(error)
        })
        val fixture = Invocation(model)
        assertEquals(if (valid) CliExitCode.SUCCESS else CliExitCode.CALCULATION_FAILED, fixture.execute())
        fixture.assertDelivery(1, 0, "")
        assertTrue(fixture.out.utf8.contains(if (valid) "\"status\":\"success\"" else "\"status\":\"failure\""))
        assertEquals(1, model.model.validateCalls)
        assertEquals(if (valid) 1 else 0, model.model.calculateCalls)
        assertEquals(if (valid) 1 else 0, model.outputCodec.encodeCalls)
    }

    @Test
    fun `reuses the same process and runtime after a rejected model failure`() {
        val fatal = ChangingFatalCause()
        var attempts = 0
        val model = TestModelFixture(calculate = {
            if (++attempts == 1) throw fatal
            CalculationResult.Success(TestOutput())
        })
        val fixture = Invocation(model, listOf(request, request))
        assertSame(fatal, assertFails { fixture.execute() })
        fixture.assertDelivery(0, 0, "")
        assertEquals(CliExitCode.SUCCESS, fixture.execute())
        fixture.assertDelivery(1, 0, "")
        assertEquals(1, fatal.reads)
        assertEquals(2, model.model.validateCalls)
        assertEquals(2, model.model.calculateCalls)
        assertEquals(1, model.outputCodec.encodeCalls)
    }

    @Test
    fun `retries runtime construction after an ordinary factory failure`() = withCleanInterruptFlag {
        val invocation = ReuseInvocation(TestModelFixture()) { call ->
            if (call == 1) throw IllegalStateException(SECRET)
        }
        val failure = """{"protocolVersion":1,"requestId":null,"status":"failure","error":{"stage":"internal","code":"INTERNAL_ERROR","message":"An internal error occurred"},"diagnostics":[]}"""

        assertEquals(CliExitCode.INTERNAL_ERROR, invocation.execute("factory-first"))
        invocation.assertDelivery(stdout = failure + "\n", stdoutWrites = 1, stdoutFlushes = 1)
        invocation.assertCalls(factory = 1, decoded = 0, validated = 0, calculated = 0, encoded = 0)
        assertFalse(Thread.currentThread().isInterrupted)

        invocation.assertNextSuccess("factory-second")
        invocation.assertCalls(factory = 2, decoded = 1, validated = 1, calculated = 1, encoded = 1)
    }

    @Test
    fun `reuses the process after the caller clears a model interrupt`() = withCleanInterruptFlag {
        var validations = 0
        val model = TestModelFixture(validate = {
            if (++validations == 1) throw InterruptedException(SECRET)
            ValidationReport.valid()
        })
        val invocation = ReuseInvocation(model)

        assertEquals(CliExitCode.INTERNAL_ERROR, invocation.execute("interrupt-first"))
        invocation.assertDelivery(stderr = "CLI execution was interrupted\n", stderrWrites = 1, stderrFlushes = 1)
        invocation.assertCalls(factory = 1, decoded = 1, validated = 1, calculated = 0, encoded = 0)
        assertTrue(Thread.currentThread().isInterrupted)

        Thread.interrupted()
        invocation.assertNextSuccess("interrupt-second")
        invocation.assertCalls(factory = 2, decoded = 2, validated = 2, calculated = 1, encoded = 1)
    }

    @Test
    fun `reuses the process after model cancellation`() = withCleanInterruptFlag {
        var calculations = 0
        val model = TestModelFixture(calculate = {
            if (++calculations == 1) throw CancellationException(SECRET)
            CalculationResult.Success(TestOutput())
        })
        val invocation = ReuseInvocation(model)

        assertEquals(CliExitCode.INTERNAL_ERROR, invocation.execute("cancel-first"))
        invocation.assertDelivery(stderr = "CLI execution was cancelled\n", stderrWrites = 1, stderrFlushes = 1)
        invocation.assertCalls(factory = 1, decoded = 1, validated = 1, calculated = 1, encoded = 0)
        assertFalse(Thread.currentThread().isInterrupted)

        invocation.assertNextSuccess("cancel-second")
        invocation.assertCalls(factory = 2, decoded = 2, validated = 2, calculated = 2, encoded = 1)
    }

    @Test
    fun `reuses the process and stdout after partial delivery fails`() = withCleanInterruptFlag {
        val invocation = ReuseInvocation(TestModelFixture())
        val prefix = """{"protocolVersion":1,"requestId":"partial-first""""
        invocation.stdout.failAfterBytes = prefix.length

        assertEquals(CliExitCode.INTERNAL_ERROR, invocation.execute("partial-first"))
        invocation.assertDelivery(
            stdout = prefix, stdoutWrites = 1,
            stderr = "Failed to write response to output stream\n", stderrWrites = 1, stderrFlushes = 1
        )
        invocation.assertCalls(factory = 1, decoded = 1, validated = 1, calculated = 1, encoded = 1)
        assertFalse(Thread.currentThread().isInterrupted)

        invocation.stdout.failAfterBytes = null
        invocation.assertNextSuccess("partial-second")
        invocation.assertCalls(factory = 2, decoded = 2, validated = 2, calculated = 2, encoded = 2)
    }

    private inline fun withCleanInterruptFlag(test: () -> Unit) {
        val previouslyInterrupted = Thread.interrupted()
        try {
            test()
        } finally {
            Thread.interrupted()
            if (previouslyInterrupted) Thread.currentThread().interrupt()
        }
    }

    private class ReuseInvocation(
        private val model: TestModelFixture,
        private val beforeBootstrap: (Int) -> Unit = {}
    ) {
        val stdout = RecordingOutput()
        private val stderr = RecordingOutput()
        private val runtime by lazy { CliBootstrap.create(listOf(model.binding)) }
        private var factoryCalls = 0
        private var inputCloses = 0
        private var requestInput = ByteArray(0).inputStream()
        private val process = CliProcess(
            object : InputStream() {
                override fun read(): Int = requestInput.read()
                override fun read(bytes: ByteArray, offset: Int, length: Int): Int =
                    requestInput.read(bytes, offset, length)
                override fun close() { inputCloses++ }
            },
            stdout,
            stderr
        ) {
            beforeBootstrap(++factoryCalls)
            runtime
        }

        fun execute(id: String): CliExitCode {
            requestInput = request.replace("trusted-model-case", id).byteInputStream()
            // Observe separate invocation bytes while keeping the process and both sinks alive.
            stdout.beginInvocation()
            stderr.beginInvocation()
            return process.execute(arrayOf("calculate"))
        }

        fun assertDelivery(
            stdout: String = "",
            stdoutWrites: Int = 0,
            stdoutFlushes: Int = 0,
            stderr: String = "",
            stderrWrites: Int = 0,
            stderrFlushes: Int = 0
        ) {
            assertContentEquals(stdout.encodeToByteArray(), this.stdout.toByteArray(), "stdout")
            assertContentEquals(stderr.encodeToByteArray(), this.stderr.toByteArray(), "stderr")
            assertEquals(stdoutWrites, this.stdout.writes, "stdout writes")
            assertEquals(stdoutFlushes, this.stdout.flushes, "stdout flushes")
            assertEquals(stderrWrites, this.stderr.writes, "stderr writes")
            assertEquals(stderrFlushes, this.stderr.flushes, "stderr flushes")
            assertEquals(0, inputCloses, "stdin closes")
            assertEquals(0, this.stdout.closes, "stdout closes")
            assertEquals(0, this.stderr.closes, "stderr closes")
        }

        fun assertCalls(factory: Int, decoded: Int, validated: Int, calculated: Int, encoded: Int) {
            assertEquals(factory, factoryCalls, "runtime factory calls")
            assertEquals(decoded, model.inputCodec.decodeCalls, "input decodes")
            assertEquals(validated, model.model.validateCalls, "model validations")
            assertEquals(calculated, model.model.calculateCalls, "model calculations")
            assertEquals(encoded, model.outputCodec.encodeCalls, "output encodes")
        }

        fun assertNextSuccess(id: String) {
            assertEquals(CliExitCode.SUCCESS, execute(id))
            val response = """{"protocolVersion":1,"requestId":"$id","status":"success","data":{"modelId":"test-model","modelVersion":"1.0.0","output":{"schemaId":"thermora.test.output","schemaVersion":1,"payload":{"value":84.0}}},"diagnostics":[]}"""
            assertDelivery(stdout = response + "\n", stdoutWrites = 1, stdoutFlushes = 1)
            assertFalse(Thread.currentThread().isInterrupted)
        }
    }

    private class ChangingFatalCause : IllegalArgumentException(SECRET) {
        var reads = 0
        override val cause: Throwable?
            get() = if (++reads == 1) LinkageError() else null
    }

    private class Invocation(model: TestModelFixture, requests: List<String> = listOf(request)) {
        val out = RecordingOutput()
        private val err = RecordingOutput()
        private val runtime = CliBootstrap.create(listOf(model.binding))
        private val pending = ArrayDeque(requests.map { it.byteInputStream() })
        private var current = pending.removeFirst()
        private val input = object : java.io.InputStream() {
            override fun read(): Int = current.read()
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int =
                current.read(bytes, offset, length)
        }
        private val process = CliProcess(input, out, err) { runtime }
        private var executions = 0

        fun execute(): CliExitCode {
            if (executions++ > 0) current = pending.removeFirst()
            return process.execute(arrayOf("calculate"))
        }

        fun assertDelivery(stdoutWrites: Int, stderrWrites: Int, stderr: String) {
            assertEquals(stdoutWrites, out.writes)
            assertEquals(stderrWrites, err.writes)
            assertEquals(stdoutWrites, out.flushes)
            assertEquals(stderrWrites, err.flushes)
            assertEquals(stderr, err.utf8)
            if (stdoutWrites == 0) assertEquals("", out.utf8)
            assertFalse((out.utf8 + err.utf8).contains(SECRET))
            assertFalse((out.utf8 + err.utf8).contains("CoreModelAbort"))
        }
    }

    private class RecordingOutput : ByteArrayOutputStream() {
        var writes = 0
        var flushes = 0
        var closes = 0
            private set
        var failAfterBytes: Int? = null
        val utf8: String get() = toString(Charsets.UTF_8)
        override fun write(value: Int) {
            writes++
            super.write(value)
        }
        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            writes++
            failAfterBytes?.let { prefixLength ->
                check(prefixLength in 1 until length)
                super.write(bytes, offset, prefixLength)
                throw IOException(SECRET)
            }
            super.write(bytes, offset, length)
        }
        override fun flush() { flushes++ }
        override fun close(): Nothing {
            closes++
            error("CLI must preserve stream ownership")
        }

        fun beginInvocation() {
            reset()
            writes = 0
            flushes = 0
        }
    }

    companion object {
        private const val SECRET = "private model exception"
        private val warning = Diagnostic("TEST_WARNING", SECRET, DiagnosticSeverity.WARNING)
        private val error = Diagnostic("TEST_ERROR", SECRET, DiagnosticSeverity.ERROR)
        private val request = """{"protocolVersion":1,"requestId":"trusted-model-case","modelId":"test-model","modelVersion":"1.0.0","input":{"schemaId":"thermora.test.input","schemaVersion":1,"payload":{}}}"""
    }
}
