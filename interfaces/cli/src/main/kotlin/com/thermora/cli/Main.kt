
package com.thermora.cli

import com.thermora.cli.bootstrap.CliBootstrap
import com.thermora.cli.command.CliCommand
import com.thermora.cli.command.CommandDispatcher
import com.thermora.cli.command.CommandHandler
import com.thermora.cli.command.CommandParser
import com.thermora.cli.command.handler.CalculateCommandHandler
import com.thermora.cli.command.handler.DescribeModelCommandHandler
import com.thermora.cli.command.handler.HelpCommandHandler
import com.thermora.cli.command.handler.ListModelsCommandHandler
import com.thermora.cli.command.handler.ValidateCommandHandler
import com.thermora.cli.command.handler.VersionCommandHandler
import com.thermora.cli.diagnostics.StandardCommandErrorHandler
import com.thermora.cli.execution.calculation.CalculationExecutor
import com.thermora.cli.execution.request.RequestPreparer
import com.thermora.cli.execution.response.MachineResponseWriter
import kotlin.system.exitProcess

fun main(args: Array<String>) {

    val responseWriter = MachineResponseWriter(
        output = System.out,
        errorOutput = System.err
    )

    val runtime by lazy {

        CliBootstrap.createDefault()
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
                    bindings = runtime.bindings,
                    responseWriter = responseWriter
                ).execute(arguments)
            },

            CliCommand.DESCRIBE_MODEL to CommandHandler { arguments ->

                DescribeModelCommandHandler(
                    bindings = runtime.bindings,
                    responseWriter = responseWriter
                ).execute(arguments)
            },

            CliCommand.VALIDATE to CommandHandler { arguments ->

                ValidateCommandHandler(
                    input = System.`in`,
                    requestPreparer = RequestPreparer(
                        bindings = runtime.bindings
                    ),
                    responseWriter = responseWriter
                ).execute(arguments)
            },

            CliCommand.CALCULATE to CommandHandler { arguments ->

                CalculateCommandHandler(
                    input = System.`in`,
                    requestPreparer = RequestPreparer(
                        bindings = runtime.bindings
                    ),
                    calculationExecutor = CalculationExecutor(
                        core = runtime.core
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
