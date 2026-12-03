package com.thermora.cli.command.handler

import com.thermora.cli.command.CommandArguments
import com.thermora.cli.command.CommandHandler
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.failure.FailureScope
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import java.io.PrintStream
import java.net.SocketTimeoutException

/**
 * Prints human-readable CLI usage information.
 *
 * Writes the help text as UTF-8 without retrying
 * failed or partially completed output operations.
 *
 * Preserves interruption semantics and propagates
 * unexpected exceptions to the process boundary.
 *
 * The caller retains ownership of the output stream.
 */
internal class HelpCommandHandler(
    private val output: OutputStream,
    private val failures: FailureScope = FailureScope()
) : CommandHandler {

    var completedExitCode: CliExitCode? = null
        private set

    override fun execute(
        arguments: CommandArguments
    ): CliExitCode {

        check(arguments == CommandArguments.Help) {
            "Unexpected arguments for help command"
        }

        completedExitCode = null
        ensureNotInterrupted()

        val bytes = HELP_TEXT.toByteArray(
            Charsets.UTF_8
        )

        try {

            ensureNotInterrupted()

            output.write(bytes)

            ensureNotInterrupted()

            output.flush()

            ensureNotInterrupted()

            if (output is PrintStream) {

                val failed = output.checkError()

                ensureNotInterrupted()

                if (failed) {
                    return CliExitCode.INTERNAL_ERROR
                }
            }

            ensureNotInterrupted()

            completedExitCode = CliExitCode.SUCCESS
            return CliExitCode.SUCCESS

        } catch (exception: InterruptedException) {

            Thread.currentThread().interrupt()

            throw exception

        } catch (exception: SocketTimeoutException) {
            failures.requireRecoveryAllowed(exception)

            ensureNotInterrupted()

            return CliExitCode.INTERNAL_ERROR

        } catch (exception: InterruptedIOException) {

            throw exception

        } catch (exception: IOException) {
            failures.requireRecoveryAllowed(exception)

            ensureNotInterrupted()

            return CliExitCode.INTERNAL_ERROR
        }
    }

    private fun ensureNotInterrupted() {

        if (Thread.currentThread().isInterrupted) {

            throw InterruptedException(
                "CLI help output was interrupted"
            )
        }
    }

    private companion object {

        val HELP_TEXT =
            """
            Thermora CLI
            Thermal Analysis Engine

            Usage:
              thermora <command> [arguments]

            Commands:
              help                  Show help information
              version               Show CLI, Core and protocol versions
              list-models           List available calculation models
              describe-model        Show model metadata or JSON schema
              validate              Validate model input from stdin
              calculate             Execute thermal calculation from stdin

            Options:
              -h, --help            Show help information
              -v, --version         Show version information

            Model description:
              thermora describe-model <model-id>
              thermora describe-model <model-id> --schema input
              thermora describe-model <model-id> --schema output

            Examples:
              thermora list-models
              thermora describe-model sealed-housing-legacy
              thermora validate < request.json
              thermora calculate < request.json

            Exit codes:
              0                     Success
              2                     Invalid request
              3                     Calculation failed
              4                     Internal error

            Protocol:
              JSON requests are read from stdin.
              Machine-readable responses are written to stdout.
              Process-level error messages may be written to stderr.
              The help command produces human-readable text.
            """.trimIndent() + System.lineSeparator()
    }
}
