package com.thermora.cli.diagnostics

import com.thermora.cli.command.CliCommand
import com.thermora.cli.command.CommandParseError
import com.thermora.cli.command.CommandParseResult
import com.thermora.cli.command.CommandParser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.PrintStream
import java.io.UncheckedIOException
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StandardCommandErrorHandlerTest {

    @Test
    fun `reports command parsing failure`() {

        val buffer = ByteArrayOutputStream()

        val handler = StandardCommandErrorHandler(
            SafeErrorReporter(PrintStream(buffer, true, Charsets.UTF_8))
        )

        handler.onParseFailure(
            CommandParseResult.Failure(
                error = CommandParseError.UNKNOWN_COMMAND,
                message = "Unknown command"
            )
        )

        assertEquals(
            "UNKNOWN_COMMAND: Unknown command\n",
            buffer.toString(Charsets.UTF_8)
        )
    }

    @Test
    fun `reports missing command handler`() {

        val buffer = ByteArrayOutputStream()

        val handler = StandardCommandErrorHandler(
            SafeErrorReporter(PrintStream(buffer, true, Charsets.UTF_8))
        )

        handler.onMissingHandler(CliCommand.CALCULATE)

        assertEquals(
            "INVALID_CONFIGURATION: " +
                    "No handler registered for 'calculate'\n",
            buffer.toString(Charsets.UTF_8)
        )
    }

    @Test
    fun `should sanitize arbitrary unknown command message`() {

        assertPublicMessage(
            error = CommandParseError.UNKNOWN_COMMAND,
            message = SECRET,
            expected = "UNKNOWN_COMMAND: Unknown command\n"
        )
    }

    @Test
    fun `should sanitize arbitrary invalid model message`() {

        assertPublicMessage(
            error = CommandParseError.INVALID_MODEL_ID,
            message = SECRET,
            expected = "INVALID_MODEL_ID: Invalid model identifier\n"
        )
    }

    @Test
    fun `should sanitize arbitrary invalid arguments message`() {

        assertPublicMessage(
            error = CommandParseError.INVALID_ARGUMENTS,
            message = SECRET,
            expected = "INVALID_ARGUMENTS: Invalid command arguments\n"
        )
    }

    @Test
    fun `should not expose control characters`() {

        for (error in CommandParseError.entries) {

            val buffer = ByteArrayOutputStream()

            val handler = StandardCommandErrorHandler(SafeErrorReporter(buffer))

            handler.onParseFailure(
                CommandParseResult.Failure(
                    error = error,
                    message = "$SECRET\r\n\t\u0000\u001B[31m"
                )
            )

            val text = buffer.toString(Charsets.UTF_8)

            assertFalse(text.contains(SECRET))
            assertFalse(text.contains('\r'))
            assertFalse(text.contains('\t'))
            assertFalse(text.contains('\u0000'))
            assertFalse(text.contains('\u001B'))

            assertEquals(
                1,
                text.count { it == '\n' }
            )
        }
    }

    @Test
    fun `should not expose oversized error message`() {

        assertPublicMessage(
            error = CommandParseError.INVALID_ARGUMENTS,
            message = "a".repeat(16_384),
            expected = "INVALID_ARGUMENTS: Invalid command arguments\n"
        )
    }

    @Test
    fun `should preserve approved command arguments messages`() {

        for (command in CliCommand.entries) {

            if (command == CliCommand.DESCRIBE_MODEL) {
                continue
            }

            val message =
                "Command '${command.commandName}' " +
                        "does not accept additional arguments"

            assertPublicMessage(
                error = CommandParseError.INVALID_ARGUMENTS,
                message = message,
                expected = "INVALID_ARGUMENTS: $message\n"
            )
        }
    }

    @Test
    fun `should preserve approved schema direction message`() {

        val message =
            "Schema direction must be 'input' or 'output'"

        assertPublicMessage(
            error = CommandParseError.INVALID_ARGUMENTS,
            message = message,
            expected = "INVALID_ARGUMENTS: $message\n"
        )
    }

    @Test
    fun `should preserve approved usage message`() {

        val message =
            "Usage: thermora describe-model <model-id> " +
                    "[--schema input|output]"

        assertPublicMessage(
            error = CommandParseError.INVALID_ARGUMENTS,
            message = message,
            expected = "INVALID_ARGUMENTS: $message\n"
        )
    }

    @Test
    fun `should reject modified approved message`() {

        assertPublicMessage(
            error = CommandParseError.INVALID_ARGUMENTS,
            message =
                "Schema direction must be 'input' or 'output'\n$SECRET",
            expected =
                "INVALID_ARGUMENTS: Invalid command arguments\n"
        )
    }

    @Test
    fun `should preserve parser public messages`() {

        val parser = CommandParser()

        val arguments = listOf(
            arrayOf("unknown"),
            arrayOf("help", SECRET),
            arrayOf("version", SECRET),
            arrayOf("list-models", SECRET),
            arrayOf("validate", SECRET),
            arrayOf("calculate", SECRET),
            arrayOf("describe-model"),
            arrayOf("describe-model", "INVALID"),
            arrayOf(
                "describe-model",
                "sealed-housing-legacy",
                "--schema",
                SECRET
            )
        )

        for (args in arguments) {

            val failure =
                assertIs<CommandParseResult.Failure>(
                    parser.parse(args)
                )

            assertPublicMessage(
                error = failure.error,
                message = failure.message,
                expected =
                    "${failure.error.name}: ${failure.message}\n"
            )
        }
    }

    @Test
    fun `should tolerate ordinary diagnostic IOException`() {

        val output = FailingOutputStream(
            IOException(SECRET)
        )

        val handler = StandardCommandErrorHandler(SafeErrorReporter(output))

        handler.onParseFailure(unknownCommandFailure())

        assertEquals(1, output.writeCalls)
    }

    @Test
    fun `should tolerate unchecked diagnostic IOException`() {

        val output = FailingOutputStream(
            UncheckedIOException(
                IOException(SECRET)
            )
        )

        val handler = StandardCommandErrorHandler(SafeErrorReporter(output))

        handler.onParseFailure(unknownCommandFailure())

        assertEquals(1, output.writeCalls)
    }

    @Test
    fun `should tolerate ordinary diagnostic runtime exception`() {

        val output = FailingOutputStream(
            IllegalStateException(SECRET)
        )

        val handler = StandardCommandErrorHandler(SafeErrorReporter(output))

        handler.onParseFailure(unknownCommandFailure())

        assertEquals(1, output.writeCalls)
    }

    @Test
    fun `should tolerate diagnostic PrintStream failure`() {

        val output = FailingOutputStream(
            IOException(SECRET)
        )

        val stream = PrintStream(
            output,
            false,
            Charsets.UTF_8
        )

        val handler = StandardCommandErrorHandler(SafeErrorReporter(stream))

        handler.onParseFailure(unknownCommandFailure())

        assertTrue(stream.checkError())
        assertEquals(1, output.writeCalls)
    }

    @Test
    fun `should tolerate missing handler diagnostic failure`() {

        val output = FailingOutputStream(
            IOException(SECRET)
        )

        val handler = StandardCommandErrorHandler(SafeErrorReporter(output))

        handler.onMissingHandler(CliCommand.CALCULATE)

        assertEquals(1, output.writeCalls)
    }

    @Test
    fun `should propagate diagnostic cancellation`() {

        val original = CancellationException(SECRET)

        val output = FailingOutputStream(original)

        val handler = StandardCommandErrorHandler(SafeErrorReporter(output))

        val thrown = assertFailsWith<CancellationException> {

            handler.onParseFailure(unknownCommandFailure())
        }

        assertSame(original, thrown)
        assertEquals(1, output.writeCalls)
    }

    @Test
    fun `should propagate diagnostic interruption and restore flag`() {

        val previous = Thread.interrupted()

        try {

            val original = InterruptedException(SECRET)

            val output = FailingOutputStream(original)

            val handler = StandardCommandErrorHandler(SafeErrorReporter(output))

            val thrown = assertFailsWith<InterruptedException> {

                handler.onParseFailure(unknownCommandFailure())
            }

            assertSame(original, thrown)

            assertTrue(
                Thread.currentThread().isInterrupted
            )

            assertEquals(1, output.writeCalls)

        } finally {

            Thread.interrupted()

            if (previous) {
                Thread.currentThread().interrupt()
            }
        }
    }

    @Test
    fun `should propagate fatal diagnostic error`() {

        val original = LinkageError(SECRET)

        val output = FailingOutputStream(original)

        val handler = StandardCommandErrorHandler(SafeErrorReporter(output))

        val thrown = assertFailsWith<LinkageError> {

            handler.onParseFailure(unknownCommandFailure())
        }

        assertSame(original, thrown)
        assertEquals(1, output.writeCalls)
    }

    @Test
    fun `should propagate diagnostic exception containing fatal error`() {

        val original = IOException(SECRET)

        original.addSuppressed(
            LinkageError(SECRET)
        )

        val output = FailingOutputStream(original)

        val handler = StandardCommandErrorHandler(SafeErrorReporter(output))

        val thrown = assertFailsWith<IOException> {

            handler.onParseFailure(unknownCommandFailure())
        }

        assertSame(original, thrown)
        assertEquals(1, output.writeCalls)
    }

    @Test
    fun `should not close diagnostic stream`() {

        var closed = false

        val output = object : ByteArrayOutputStream() {

            override fun close() {
                closed = true
            }
        }

        val handler = StandardCommandErrorHandler(SafeErrorReporter(output))

        handler.onParseFailure(unknownCommandFailure())

        assertFalse(closed)
    }

    private fun assertPublicMessage(
        error: CommandParseError,
        message: String,
        expected: String
    ) {

        val buffer = ByteArrayOutputStream()

        val handler = StandardCommandErrorHandler(SafeErrorReporter(buffer))

        handler.onParseFailure(
            CommandParseResult.Failure(
                error = error,
                message = message
            )
        )

        assertEquals(
            expected,
            buffer.toString(Charsets.UTF_8)
        )
    }

    private fun unknownCommandFailure():
            CommandParseResult.Failure =

        CommandParseResult.Failure(
            error = CommandParseError.UNKNOWN_COMMAND,
            message = SECRET
        )

    private class FailingOutputStream(
        private val failure: Throwable
    ) : OutputStream() {

        var writeCalls = 0
            private set

        override fun write(value: Int) {

            writeCalls++

            throw failure
        }

        override fun write(
            buffer: ByteArray,
            offset: Int,
            length: Int
        ) {

            writeCalls++

            throw failure
        }
    }

    private companion object {

        const val SECRET =
            "PRIVATE_COMMAND_ERROR_001"
    }
}