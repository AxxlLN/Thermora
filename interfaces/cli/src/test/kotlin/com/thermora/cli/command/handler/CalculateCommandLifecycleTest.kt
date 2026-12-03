package com.thermora.cli.command.handler

import com.thermora.cli.diagnostics.SafeErrorReporter
import com.thermora.application.core.ThermoraCoreFactory
import com.thermora.application.ports.codec.SnapshotCodecError
import com.thermora.application.ports.codec.SnapshotCodecResult
import com.thermora.cli.command.CommandArguments
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.calculation.CalculationExecutor
import com.thermora.cli.execution.request.RequestPreparer
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.process.ProcessExecutionContext
import com.thermora.cli.execution.ProcessExecutionPhase
import com.thermora.cli.process.ProcessOutputMode
import com.thermora.cli.testing.TestModelFixture
import com.thermora.calculation.api.validation.ValidationReport
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import java.io.ByteArrayOutputStream
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CalculateCommandLifecycleTest {

    @Test
    fun `reports successful calculation phases in order`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            SUCCESS_PHASES,
            fixture.phases
        )

        fixture.assertCalls(1, 1, 1, 1)

        assertFalse(
            fixture.writer.canWriteResponse
        )
    }

    @Test
    fun `skips execution phase for empty request`() {

        val fixture = Fixture(json = "")

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute()
        )

        assertEquals(
            FAILURE_PHASES,
            fixture.phases
        )

        fixture.assertCalls(0, 0, 0, 0)
    }

    @Test
    fun `skips execution phase for unknown model`() {

        val fixture = Fixture(
            json = requestJson(
                modelId = "unknown-model"
            )
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute()
        )

        assertEquals(
            FAILURE_PHASES,
            fixture.phases
        )

        fixture.assertCalls(0, 0, 0, 0)
    }

    @Test
    fun `reports normal phases for physical validation failure`() {

        val model = TestModelFixture(
            validate = {
                ValidationReport.of(
                    Diagnostic(
                        code = "INVALID_PHYSICAL_INPUT",
                        message = SECRET,
                        severity = DiagnosticSeverity.ERROR
                    )
                )
            }
        )

        val fixture = Fixture(model = model)

        assertEquals(
            CliExitCode.CALCULATION_FAILED,
            fixture.execute()
        )

        assertEquals(
            SUCCESS_PHASES,
            fixture.phases
        )

        fixture.assertCalls(1, 1, 0, 0)
    }

    @Test
    fun `reports normal phases for output codec failure`() {

        val model = TestModelFixture(
            encodeOutput = {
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

        assertEquals(
            SUCCESS_PHASES,
            fixture.phases
        )

        fixture.assertCalls(1, 1, 1, 1)

        assertTrue(
            fixture.stdout().contains(
                "\"requestId\":\"$REQUEST_ID\""
            )
        )

        assertFalse(
            fixture.stdout().contains(SECRET)
        )
    }

    @Test
    fun `preserves trusted identifier throughout calculation lifecycle`() {

        val context = ProcessExecutionContext().apply {

            selectOutputMode(
                ProcessOutputMode.MACHINE
            )

            enterPhase(
                ProcessExecutionPhase.REQUEST_PREPARATION
            )
        }

        val fixture = Fixture(
            onTrustedRequestId =
                context::acceptTrustedRequestId,
            onPhaseChanged = { phase ->

                assertEquals(
                    REQUEST_ID,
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
            ProcessExecutionPhase.RESPONSE_DELIVERY,
            context.phase
        )

        assertEquals(
            REQUEST_ID,
            context.trustedRequestId
        )

        fixture.assertCalls(1, 1, 1, 1)
    }

    @Test
    fun `does not calculate after execution phase interruption`() {

        assertInterruptedAtPhase(
            phase = ProcessExecutionPhase.COMMAND_EXECUTION,
            expectedCalls = listOf(1, 0, 0, 0)
        )
    }

    @Test
    fun `does not encode after response preparation interruption`() {

        assertInterruptedAtPhase(
            phase = ProcessExecutionPhase.RESPONSE_PREPARATION,
            expectedCalls = listOf(1, 1, 1, 0)
        )
    }

    @Test
    fun `does not deliver after response delivery interruption`() {

        assertInterruptedAtPhase(
            phase = ProcessExecutionPhase.RESPONSE_DELIVERY,
            expectedCalls = listOf(1, 1, 1, 1)
        )
    }

    @Test
    fun `propagates unexpected phase callback failure unchanged`() {

        assertCallbackFailure(
            IllegalStateException(SECRET)
        )
    }

    @Test
    fun `propagates phase callback cancellation unchanged`() {

        assertCallbackFailure(
            CancellationException(SECRET)
        )
    }

    @Test
    fun `propagates fatal phase callback error unchanged`() {

        assertCallbackFailure(
            LinkageError(SECRET)
        )
    }

    @Test
    fun `restores interrupt flag when phase callback throws`() {

        withInterruptState {

            val original =
                InterruptedException(SECRET)

            val fixture = Fixture(
                onPhaseChanged = {
                    throw original
                }
            )

            val actual =
                assertFailsWith<InterruptedException> {
                    fixture.execute()
                }

            assertSame(original, actual)

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            fixture.assertCalls(1, 0, 0, 0)

            fixture.assertNoDelivery()
        }
    }

    @Test
    fun `does not execute calculation again after completed delivery`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        val originalOutput = fixture.stdout()

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        assertEquals(
            originalOutput,
            fixture.stdout()
        )

        assertEquals(
            SUCCESS_PHASES,
            fixture.phases
        )

        fixture.assertCalls(1, 1, 1, 1)
    }

    private fun assertInterruptedAtPhase(
        phase: ProcessExecutionPhase,
        expectedCalls: List<Int>
    ) {

        withInterruptState {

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
                SUCCESS_PHASES.take(
                    SUCCESS_PHASES.indexOf(phase) + 1
                ),
                fixture.phases
            )

            fixture.assertCalls(
                expectedCalls[0],
                expectedCalls[1],
                expectedCalls[2],
                expectedCalls[3]
            )

            fixture.assertNoDelivery()
        }
    }

    private inline fun <reified T : Throwable>
            assertCallbackFailure(original: T) {

        val fixture = Fixture(
            onPhaseChanged = {
                throw original
            }
        )

        val actual = assertFailsWith<T> {
            fixture.execute()
        }

        assertSame(original, actual)

        assertEquals(
            listOf(
                ProcessExecutionPhase.COMMAND_EXECUTION
            ),
            fixture.phases
        )

        fixture.assertCalls(1, 0, 0, 0)

        fixture.assertNoDelivery()
    }

    private inline fun withInterruptState(
        block: () -> Unit
    ) {

        val previous = Thread.interrupted()

        try {

            block()

        } finally {

            Thread.interrupted()

            if (previous) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private class Fixture(
        val model: TestModelFixture =
            TestModelFixture(),
        json: String = requestJson(),
        onTrustedRequestId: (String) -> Unit = {},
        onPhaseChanged: (ProcessExecutionPhase) -> Unit = {}
    ) {

        private val output =
            ByteArrayOutputStream()

        private val errors =
            ByteArrayOutputStream()

        val phases =
            mutableListOf<ProcessExecutionPhase>()

        val writer = MachineResponseWriter(
            output = output,
            errorReporter = SafeErrorReporter(errors)
        )

        private val handler =
            CalculateCommandHandler(
                input = json.byteInputStream(
                    Charsets.UTF_8
                ),
                requestPreparer = RequestPreparer(
                    bindings = model.registry,
                    onTrustedRequestId =
                        onTrustedRequestId
                ),
                calculationExecutor =
                    CalculationExecutor(
                        core = ThermoraCoreFactory.create(
                            listOf(model.model)
                        )
                    ),
                responseWriter = writer,
                onPhaseChanged = { phase ->

                    phases.add(phase)

                    onPhaseChanged(phase)
                }
            )

        fun execute(): CliExitCode =
            handler.execute(
                CommandArguments.Calculate
            )

        fun stdout(): String =
            output.toString(Charsets.UTF_8)

        fun assertNoDelivery() {

            assertEquals("", stdout())

            assertEquals(0, errors.size())

            assertTrue(
                writer.canWriteResponse
            )
        }

        fun assertCalls(
            decode: Int,
            validate: Int,
            calculate: Int,
            encode: Int
        ) {

            assertEquals(
                decode,
                model.inputCodec.decodeCalls
            )

            assertEquals(
                validate,
                model.model.validateCalls
            )

            assertEquals(
                calculate,
                model.model.calculateCalls
            )

            assertEquals(
                encode,
                model.outputCodec.encodeCalls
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
    }

    private companion object {

        const val SECRET =
            "PRIVATE_CALCULATION_LIFECYCLE_FAILURE"

        const val REQUEST_ID =
            "calculation-lifecycle-001"

        val SUCCESS_PHASES = listOf(
            ProcessExecutionPhase.COMMAND_EXECUTION,
            ProcessExecutionPhase.RESPONSE_PREPARATION,
            ProcessExecutionPhase.RESPONSE_DELIVERY
        )

        val FAILURE_PHASES = listOf(
            ProcessExecutionPhase.RESPONSE_PREPARATION,
            ProcessExecutionPhase.RESPONSE_DELIVERY
        )

        fun requestJson(
            modelId: String =
                TestModelFixture.MODEL_ID
        ): String =
            """
            {
              "protocolVersion": 1,
              "requestId": "$REQUEST_ID",
              "modelId": "$modelId",
              "modelVersion": "${TestModelFixture.MODEL_VERSION}",
              "input": {
                "schemaId": "${TestModelFixture.INPUT_SCHEMA_ID}",
                "schemaVersion": ${TestModelFixture.SCHEMA_VERSION},
                "payload": {
                  "value": 42.0
                }
              }
            }
            """.trimIndent()
    }
}