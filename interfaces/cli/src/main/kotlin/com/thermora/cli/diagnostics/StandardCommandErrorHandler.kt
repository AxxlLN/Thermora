package com.thermora.cli.diagnostics

import com.thermora.cli.command.CliCommand
import com.thermora.cli.command.CommandErrorHandler
import com.thermora.cli.command.CommandParseError
import com.thermora.cli.command.CommandParseResult

/**
 * Reports public command errors through the diagnostic stream.
 *
 * Only approved public messages are exposed.
 *
 * Ordinary diagnostic delivery failures do not replace
 * the original command exit code.
 *
 * Interruption, cancellation and fatal failures are
 * propagated to the process exception boundary.
 *
 * This component does not own the supplied stream.
 */
internal class StandardCommandErrorHandler(
    private val reporter: SafeErrorReporter
) : CommandErrorHandler {

    override fun onParseFailure(
        failure: CommandParseResult.Failure
    ) {

        val message = publicMessage(failure)

        reporter.report(
            "${failure.error.name}: $message"
        )
    }

    override fun onMissingHandler(
        command: CliCommand
    ) {

        reporter.report(
            "INVALID_CONFIGURATION: " +
                    "No handler registered for '${command.commandName}'"
        )
    }

    private fun publicMessage(
        failure: CommandParseResult.Failure
    ): String {

        return when (failure.error) {

            CommandParseError.UNKNOWN_COMMAND ->
                "Unknown command"

            CommandParseError.INVALID_MODEL_ID ->
                "Invalid model identifier"

            CommandParseError.INVALID_ARGUMENTS ->
                if (failure.message in PUBLIC_ARGUMENT_MESSAGES) {
                    failure.message
                } else {
                    "Invalid command arguments"
                }
        }
    }

    private companion object {

        val PUBLIC_ARGUMENT_MESSAGES: Set<String> =
            buildSet {

                for (command in CliCommand.entries) {

                    if (command != CliCommand.DESCRIBE_MODEL) {

                        add(
                            "Command '${command.commandName}' " +
                                    "does not accept additional arguments"
                        )
                    }
                }

                add(
                    "Schema direction must be 'input' or 'output'"
                )

                add(
                    "Usage: thermora describe-model <model-id> " +
                            "[--schema input|output]"
                )
            }
    }
}
