package com.thermora.cli

import com.thermora.cli.binding.DefaultModelBindings
import com.thermora.cli.binding.ModelBindingRegistry
import com.thermora.cli.command.CliCommand
import com.thermora.cli.command.CommandDispatcher
import com.thermora.cli.command.CommandHandler
import com.thermora.cli.command.CommandParser
import com.thermora.cli.command.handler.DescribeModelCommandHandler
import com.thermora.cli.command.handler.HelpCommandHandler
import com.thermora.cli.command.handler.ListModelsCommandHandler
import com.thermora.cli.command.handler.ValidateCommandHandler
import com.thermora.cli.command.handler.VersionCommandHandler
import com.thermora.cli.diagnostics.StandardCommandErrorHandler
import com.thermora.cli.execution.request.RequestPreparer
import com.thermora.cli.execution.response.MachineResponseWriter
import kotlin.system.exitProcess

fun main(args: Array<String>) {

    val responseWriter = MachineResponseWriter(
        output = System.out,
        errorOutput = System.err
    )

    val bindings by lazy {

        ModelBindingRegistry(
            DefaultModelBindings.create()
        )
    }

    val dispatcher = CommandDispatcher(

        parser = CommandParser(),

        handlers = mapOf(

            CliCommand.HELP to HelpCommandHandler(
                System.out
            ),

            CliCommand.VERSION to VersionCommandHandler(
                responseWriter = responseWriter
            ),

            CliCommand.LIST_MODELS to CommandHandler { arguments ->

                ListModelsCommandHandler(
                    bindings = bindings,
                    responseWriter = responseWriter
                ).execute(arguments)
            },

            CliCommand.DESCRIBE_MODEL to CommandHandler { arguments ->

                DescribeModelCommandHandler(
                    bindings = bindings,
                    responseWriter = responseWriter
                ).execute(arguments)
            },

            CliCommand.VALIDATE to CommandHandler { arguments ->

                ValidateCommandHandler(
                    input = System.`in`,
                    requestPreparer = RequestPreparer(
                        bindings = bindings
                    ),
                    responseWriter = responseWriter
                ).execute(arguments)
            }
        ),

        errorHandler = StandardCommandErrorHandler(
            System.err
        )
    )

    val exitCode = dispatcher.dispatch(args)

    exitProcess(exitCode.code)
}
