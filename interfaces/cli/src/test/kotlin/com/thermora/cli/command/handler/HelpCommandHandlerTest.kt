package com.thermora.cli.command.handler

import com.thermora.cli.command.CommandArguments
import com.thermora.cli.command.CommandParseResult
import com.thermora.cli.command.CommandParser
import com.thermora.cli.command.SchemaDirection
import com.thermora.cli.execution.CliExitCode
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import java.io.InterruptedIOException
import java.io.UncheckedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import kotlin.test.assertSame

class HelpCommandHandlerTest {

    @Test
    fun `returns success exit code`() {

        val result = executeHelp()

        assertEquals(
            CliExitCode.SUCCESS,
            result.exitCode
        )
    }

    @Test
    fun `prints application identity`() {

        val output = executeHelp().output

        assertTrue(
            output.startsWith(
                "Thermora CLI${System.lineSeparator()}"
            )
        )

        assertTrue(
            output.contains("Thermal Analysis Engine")
        )
    }

    @Test
    fun `prints usage information`() {

        val output = executeHelp().output

        assertTrue(output.contains("Usage:"))

        assertTrue(
            output.contains(
                "thermora <command> [arguments]"
            )
        )
    }

    @Test
    fun `lists all supported commands exactly once`() {

        val output = executeHelp().output

        val commands = output
            .substringAfter("Commands:")
            .substringBefore("Options:")
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { it.substringBefore(' ') }
            .toList()

        assertEquals(
            listOf(
                "help",
                "version",
                "list-models",
                "describe-model",
                "validate",
                "calculate"
            ),
            commands
        )
    }

    @Test
    fun `prints help and version aliases`() {

        val output = executeHelp().output

        assertTrue(output.contains("Options:"))
        assertTrue(output.contains("-h, --help"))
        assertTrue(output.contains("-v, --version"))
    }

    @Test
    fun `prints model description syntax`() {

        val output = executeHelp().output

        assertTrue(
            output.contains("Model description:")
        )

        assertTrue(
            output.lineSequence().any {
                it.trim() ==
                        "thermora describe-model <model-id>"
            }
        )
    }

    @Test
    fun `prints input schema discovery syntax`() {

        val output = executeHelp().output

        assertTrue(
            output.lineSequence().any {
                it.trim() ==
                        "thermora describe-model <model-id> --schema input"
            }
        )
    }

    @Test
    fun `prints output schema discovery syntax`() {

        val output = executeHelp().output

        assertTrue(
            output.lineSequence().any {
                it.trim() ==
                        "thermora describe-model <model-id> --schema output"
            }
        )
    }

    @Test
    fun `prints command invocation examples`() {

        val output = executeHelp().output

        assertTrue(output.contains("Examples:"))

        val examples = output
            .substringAfter("Examples:")
            .substringBefore("Exit codes:")
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()

        assertEquals(
            listOf(
                "thermora list-models",
                "thermora describe-model sealed-housing-legacy",
                "thermora validate < request.json",
                "thermora calculate < request.json"
            ),
            examples
        )
    }

    @Test
    fun `published command examples match parser operations with LF and CRLF`() {
        val modelId = "sealed-housing-legacy"
        val expected = listOf(
            CommandArguments.DescribeModel(modelId),
            CommandArguments.DescribeModel(modelId, SchemaDirection.INPUT),
            CommandArguments.DescribeModel(modelId, SchemaDirection.OUTPUT),
            CommandArguments.ListModels,
            CommandArguments.DescribeModel(modelId),
            CommandArguments.Validate,
            CommandArguments.Calculate
        )
        val parser = CommandParser()
        val output = executeHelp().output

        for (lineEnding in listOf("\n", "\r\n")) {
            val examples = output.lineSequence().joinToString(lineEnding)
                .substringAfter("Model description:")
                .substringBefore("Exit codes:")
                .lineSequence()
                .map(String::trim)
                .filter { it.startsWith("thermora ") }
                .toList()

            assertEquals(expected.size, examples.size)
            for ((example, operation) in examples.zip(expected)) {
                val argv = example.removePrefix("thermora ")
                    .substringBefore(" < request.json")
                    .replace("<model-id>", modelId)
                    .split(' ')
                    .toTypedArray()
                val parsed = assertIs<CommandParseResult.Success>(
                    parser.parse(argv), example
                )
                assertEquals(operation, parsed.arguments, example)
            }
        }
    }

    @Test
    fun `documents supported exit codes`() {

        val output = executeHelp().output

        val exitCodes = output
            .substringAfter("Exit codes:")
            .substringBefore("Protocol:")
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .associate { line ->

                val code = line
                    .substringBefore(' ')
                    .toInt()

                val description = line
                    .substringAfter(' ')
                    .trim()

                code to description
            }

        assertEquals(
            mapOf(
                0 to "Success",
                2 to "Invalid request",
                3 to "Calculation failed",
                4 to "Internal error"
            ),
            exitCodes
        )
    }

    @Test
    fun `documents JSON transport contract`() {

        val output = executeHelp().output

        assertTrue(output.contains("Protocol:"))

        assertTrue(
            output.contains(
                "JSON requests are read from stdin."
            )
        )

        assertTrue(
            output.contains(
                "Machine-readable responses are written to stdout."
            )
        )

        assertTrue(
            output.contains(
                "Process-level error messages may be written to stderr."
            )
        )

        assertTrue(
            output.contains(
                "The help command produces human-readable text."
            )
        )
    }

    @Test
    fun `produces plain text without ANSI escape sequences`() {

        val output = executeHelp().output

        assertFalse(output.contains('\u001B'))
        assertFalse(output.contains('\u0000'))
        assertFalse(output.startsWith('\uFEFF'))

        assertTrue(
            output.endsWith(System.lineSeparator())
        )

        assertFalse(
            output.endsWith(
                System.lineSeparator().repeat(2)
            )
        )
    }

    @Test
    fun `produces deterministic output`() {

        val expected = executeHelp()

        repeat(5) {

            val actual = executeHelp()

            assertEquals(
                expected.exitCode,
                actual.exitCode
            )

            assertEquals(
                expected.output,
                actual.output
            )
        }
    }

    @Test
    fun `rejects incompatible command arguments without writing output`() {

        val buffer = ByteArrayOutputStream()

        val handler = HelpCommandHandler(
            PrintStream(buffer, true, Charsets.UTF_8)
        )

        val exception =
            assertFailsWith<IllegalStateException> {

                handler.execute(
                    CommandArguments.Version
                )
            }

        assertEquals(
            "Unexpected arguments for help command",
            exception.message
        )

        assertEquals(0, buffer.size())
    }

    @Test
    fun `returns internal error when output stream fails`() {

        val failingOutput = object : OutputStream() {

            override fun write(value: Int) {
                throw IOException(
                    "Simulated output failure"
                )
            }
        }

        val output = PrintStream(
            failingOutput,
            true,
            Charsets.UTF_8
        )

        val handler = HelpCommandHandler(output)

        val result = handler.execute(
            CommandArguments.Help
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            result
        )

        assertTrue(output.checkError())
    }

    @Test
    fun `writes help directly to output stream`() {

        val output = RecordingOutputStream()

        val result = HelpCommandHandler(output)
            .execute(CommandArguments.Help)

        assertEquals(CliExitCode.SUCCESS, result)
        assertEquals(executeHelp().output, output.text())
        assertEquals(1, output.writeCalls)
        assertEquals(1, output.flushCalls)
        assertEquals(0, output.closeCalls)
    }

    @Test
    fun `returns internal error on direct IOException`() {

        val output = RecordingOutputStream(
            onWrite = {
                throw IOException("PRIVATE_WRITE_FAILURE")
            }
        )

        val result = HelpCommandHandler(output)
            .execute(CommandArguments.Help)

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(1, output.writeCalls)
        assertEquals(0, output.flushCalls)
        assertEquals(0, output.closeCalls)
        assertEquals("", output.text())
    }

    @Test
    fun `returns internal error on flush IOException`() {

        val output = RecordingOutputStream(
            onFlush = {
                throw IOException("PRIVATE_FLUSH_FAILURE")
            }
        )

        val result = HelpCommandHandler(output)
            .execute(CommandArguments.Help)

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(1, output.writeCalls)
        assertEquals(1, output.flushCalls)
        assertEquals(0, output.closeCalls)
        assertEquals(executeHelp().output, output.text())
    }

    @Test
    fun `does not retry partially written help`() {

        val output = RecordingOutputStream(
            onWrite = { bytes ->

                buffer.write(
                    bytes,
                    0,
                    minOf(5, bytes.size)
                )

                throw IOException("PRIVATE_PARTIAL_WRITE")
            }
        )

        val result = HelpCommandHandler(output)
            .execute(CommandArguments.Help)

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(1, output.writeCalls)
        assertEquals(0, output.flushCalls)
        assertEquals(0, output.closeCalls)
        assertEquals(5, output.buffer.size())
    }

    @Test
    fun `returns internal error on socket timeout`() {

        val output = RecordingOutputStream(
            onWrite = {
                throw SocketTimeoutException("PRIVATE_TIMEOUT")
            }
        )

        val result = HelpCommandHandler(output)
            .execute(CommandArguments.Help)

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(1, output.writeCalls)
        assertEquals(0, output.flushCalls)
        assertEquals(0, output.closeCalls)
    }

    @Test
    fun `detects swallowed PrintStream flush failure`() {

        val underlying = RecordingOutputStream(
            onFlush = {
                throw IOException("PRIVATE_FLUSH_FAILURE")
            }
        )

        val output = PrintStream(
            underlying,
            false,
            Charsets.UTF_8
        )

        val result = HelpCommandHandler(output)
            .execute(CommandArguments.Help)

        assertEquals(CliExitCode.INTERNAL_ERROR, result)
        assertEquals(1, underlying.writeCalls)
        assertTrue(output.checkError())
        assertEquals(0, underlying.closeCalls)
    }

    @Test
    fun `does not close supplied PrintStream`() {

        val underlying = RecordingOutputStream()

        val output = PrintStream(
            underlying,
            false,
            Charsets.UTF_8
        )

        val result = HelpCommandHandler(output)
            .execute(CommandArguments.Help)

        assertEquals(CliExitCode.SUCCESS, result)
        assertEquals(0, underlying.closeCalls)
    }

    @Test
    fun `rejects execution when thread is already interrupted`() {

        withInterruptState {

            Thread.currentThread().interrupt()

            val output = RecordingOutputStream()

            assertFailsWith<InterruptedException> {

                HelpCommandHandler(output)
                    .execute(CommandArguments.Help)
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(0, output.writeCalls)
            assertEquals(0, output.flushCalls)
            assertEquals(0, output.closeCalls)
        }
    }

    @Test
    fun `detects interruption after writing help`() {

        withInterruptState {

            val output = RecordingOutputStream(
                onWrite = { bytes ->

                    buffer.write(bytes)

                    Thread.currentThread().interrupt()
                }
            )

            assertFailsWith<InterruptedException> {

                HelpCommandHandler(output)
                    .execute(CommandArguments.Help)
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, output.writeCalls)
            assertEquals(0, output.flushCalls)
            assertEquals(0, output.closeCalls)
        }
    }

    @Test
    fun `detects interruption after flushing help`() {

        withInterruptState {

            val output = RecordingOutputStream(
                onFlush = {
                    Thread.currentThread().interrupt()
                }
            )

            assertFailsWith<InterruptedException> {

                HelpCommandHandler(output)
                    .execute(CommandArguments.Help)
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, output.writeCalls)
            assertEquals(1, output.flushCalls)
            assertEquals(0, output.closeCalls)
        }
    }

    @Test
    fun `detects interruption during PrintStream checkError`() {

        withInterruptState {

            val underlying = RecordingOutputStream()

            val output = object : PrintStream(
                underlying,
                false,
                Charsets.UTF_8
            ) {

                override fun checkError(): Boolean {

                    Thread.currentThread().interrupt()

                    return false
                }
            }

            assertFailsWith<InterruptedException> {

                HelpCommandHandler(output)
                    .execute(CommandArguments.Help)
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, underlying.writeCalls)
            assertEquals(0, underlying.closeCalls)
        }
    }

    @Test
    fun `detects InterruptedIOException swallowed by PrintStream`() {

        withInterruptState {

            val underlying = RecordingOutputStream(
                onWrite = {
                    throw InterruptedIOException(
                        "PRIVATE_INTERRUPTION"
                    )
                }
            )

            val output = PrintStream(
                underlying,
                false,
                Charsets.UTF_8
            )

            assertFailsWith<InterruptedException> {

                HelpCommandHandler(output)
                    .execute(CommandArguments.Help)
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, underlying.writeCalls)
            assertEquals(0, underlying.closeCalls)
        }
    }

    @Test
    fun `propagates direct InterruptedIOException unchanged`() {

        withInterruptState {

            val original = InterruptedIOException(
                "PRIVATE_INTERRUPTION"
            )

            val output = RecordingOutputStream(
                onWrite = {
                    throw original
                }
            )

            val actual =
                assertFailsWith<InterruptedIOException> {

                    HelpCommandHandler(output)
                        .execute(CommandArguments.Help)
                }

            assertSame(original, actual)

            assertFalse(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, output.writeCalls)
            assertEquals(0, output.flushCalls)
        }
    }

    @Test
    fun `propagates InterruptedIOException from flush unchanged`() {

        withInterruptState {

            val original = InterruptedIOException(
                "PRIVATE_FLUSH_INTERRUPTION"
            )

            val output = RecordingOutputStream(
                onFlush = {
                    throw original
                }
            )

            val actual =
                assertFailsWith<InterruptedIOException> {

                    HelpCommandHandler(output)
                        .execute(CommandArguments.Help)
                }

            assertSame(original, actual)

            assertFalse(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, output.writeCalls)
            assertEquals(1, output.flushCalls)
        }
    }

    @Test
    fun `restores interrupt flag for InterruptedException`() {

        withInterruptState {

            val original = InterruptedException(
                "PRIVATE_INTERRUPTION"
            )

            val output = RecordingOutputStream(
                onWrite = {
                    throw original
                }
            )

            val actual =
                assertFailsWith<InterruptedException> {

                    HelpCommandHandler(output)
                        .execute(CommandArguments.Help)
                }

            assertSame(original, actual)

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, output.writeCalls)
            assertEquals(0, output.flushCalls)
        }
    }

    @Test
    fun `prioritizes interruption over ordinary IOException`() {

        withInterruptState {

            val output = RecordingOutputStream(
                onWrite = {

                    Thread.currentThread().interrupt()

                    throw IOException(
                        "PRIVATE_WRITE_FAILURE"
                    )
                }
            )

            assertFailsWith<InterruptedException> {

                HelpCommandHandler(output)
                    .execute(CommandArguments.Help)
            }

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, output.writeCalls)
            assertEquals(0, output.flushCalls)
        }
    }

    @Test
    fun `propagates cancellation unchanged`() {

        assertFailurePropagated(
            CancellationException(
                "PRIVATE_CANCELLATION"
            )
        )
    }

    @Test
    fun `propagates unchecked IOException unchanged`() {

        assertFailurePropagated(
            UncheckedIOException(
                IOException("PRIVATE_IO_FAILURE")
            )
        )
    }

    @Test
    fun `propagates unexpected runtime exception unchanged`() {

        assertFailurePropagated(
            IllegalStateException(
                "PRIVATE_RUNTIME_FAILURE"
            )
        )
    }

    @Test
    fun `propagates fatal error unchanged`() {

        assertFailurePropagated(
            LinkageError(
                "PRIVATE_FATAL_FAILURE"
            )
        )
    }

    private fun executeHelp(): HelpExecutionResult {

        val buffer = ByteArrayOutputStream()

        val output = PrintStream(
            buffer,
            true,
            Charsets.UTF_8
        )

        val handler = HelpCommandHandler(output)

        val exitCode = handler.execute(
            CommandArguments.Help
        )

        return HelpExecutionResult(
            exitCode = exitCode,
            output = buffer.toString(Charsets.UTF_8)
        )
    }

    private data class HelpExecutionResult(
        val exitCode: CliExitCode,
        val output: String
    )

    private inline fun <reified T : Throwable>
            assertFailurePropagated(
        original: T
    ) {

        val output = RecordingOutputStream(
            onWrite = {
                throw original
            }
        )

        val actual = assertFailsWith<T> {

            HelpCommandHandler(output)
                .execute(CommandArguments.Help)
        }

        assertSame(original, actual)
        assertEquals(1, output.writeCalls)
        assertEquals(0, output.flushCalls)
        assertEquals(0, output.closeCalls)
        assertEquals("", output.text())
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

    private class RecordingOutputStream(
        private val onWrite:
        RecordingOutputStream.(ByteArray) -> Unit = {
            buffer.write(it)
        },
        private val onFlush:
        RecordingOutputStream.() -> Unit = {}
    ) : OutputStream() {

        val buffer = ByteArrayOutputStream()

        var writeCalls = 0
            private set

        var flushCalls = 0
            private set

        var closeCalls = 0
            private set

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

            onWrite(
                bytes.copyOfRange(
                    offset,
                    offset + length
                )
            )
        }

        override fun flush() {

            flushCalls++

            onFlush()
        }

        override fun close() {

            closeCalls++
        }

        fun text(): String =
            buffer.toString(Charsets.UTF_8)
    }
}
