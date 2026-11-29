package com.thermora.cli.command.handler

import com.thermora.cli.command.CommandArguments
import com.thermora.cli.command.CommandHandler
import com.thermora.cli.execution.CliExitCode
import java.io.PrintStream

/**
 * Prints human-readable CLI usage information.
 *
 * Describes supported commands, command arguments,
 * invocation examples, exit codes and JSON transport.
 */
internal class HelpCommandHandler(
    private val output: PrintStream
) : CommandHandler {

    override fun execute(
        arguments: CommandArguments
    ): CliExitCode {

        check(arguments == CommandArguments.Help) {
            "Unexpected arguments for help command"
        }

        output.println(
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
            """.trimIndent()
        )

        return if (output.checkError()) {
            CliExitCode.INTERNAL_ERROR
        } else {
            CliExitCode.SUCCESS
        }
    }
}
