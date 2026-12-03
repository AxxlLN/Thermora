package com.thermora.cli.process

import com.thermora.cli.execution.ProcessExecutionPhase
import com.thermora.cli.diagnostics.SafeErrorReporter
import com.thermora.cli.bootstrap.CliBootstrap
import com.thermora.cli.bootstrap.CliRuntime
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
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.encoding.CalculationOutputEncoder
import com.thermora.cli.execution.ensureExecutionNotInterrupted
import com.thermora.cli.execution.failure.FailureScope
import com.thermora.cli.execution.request.RequestPreparer
import com.thermora.cli.execution.response.CalculationResponseMapper
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.protocol.json.JsonDataBuilder
import com.thermora.cli.protocol.request.StrictJsonRequestDecoder
import com.thermora.cli.protocol.response.StrictJsonResponseEncoder
import com.thermora.cli.schema.SchemaResourceLoader
import com.thermora.cli.transport.BoundedInputReader
import com.thermora.cli.transport.BoundedOutputWriter
import java.io.InputStream
import java.io.OutputStream

/**
 * Owns the execution lifecycle of a CLI operation.
 *
 * Creates an isolated execution context, response writer
 * and exception boundary for every invocation.
 *
 * Runtime initialization is deferred until a command
 * requires access to registered calculation models.
 *
 * Does not close supplied streams or terminate the JVM.
 *
 * Default output streams preserve in-process System stream capture.
 * The standalone entry point supplies exception-preserving streams.
 *
 * Concurrent invocations using the same streams
 * are not supported.
 */
internal class CliProcess(
    private val input: InputStream = System.`in`,
    private val output: OutputStream = System.out,
    private val errorOutput: OutputStream = System.err,
    private val runtimeFactory: () -> CliRuntime = {
        CliBootstrap.createDefault()
    }
) {

    /**
     * Executes one CLI invocation and returns its exit code.
     */
    fun execute(
        args: Array<String>
    ): CliExitCode {

        val context = ProcessExecutionContext()
        val failures = FailureScope()

        val safeErrorReporter = SafeErrorReporter(
            errorOutput,
            failures
        )

        val responseWriter = MachineResponseWriter(
            output = output,
            errorReporter = safeErrorReporter,
            encoder = StrictJsonResponseEncoder(failures),
            writer = BoundedOutputWriter(failures = failures)
        )

        val processErrorReporter = ProcessErrorReporter(
            responseWriter = responseWriter,
            errorReporter = safeErrorReporter
        )

        val helpHandler = HelpCommandHandler(output, failures)
        val boundary = ProcessExceptionBoundary(
            errorReporter = processErrorReporter,
            failures = failures,
            completedDelivery = {
                responseWriter.completedExitCode ?: helpHandler.completedExitCode
            }
        )

        val exitCode = boundary.execute(context) {

            executeCommand(
                args = args,
                context = context,
                responseWriter = responseWriter,
                helpHandler = helpHandler,
                errorReporter = safeErrorReporter,
                failures = failures
            )
        }

        context.enterPhase(
            ProcessExecutionPhase.COMPLETED
        )

        return exitCode
    }

    private fun executeCommand(
        args: Array<String>,
        context: ProcessExecutionContext,
        responseWriter: MachineResponseWriter,
        helpHandler: HelpCommandHandler,
        errorReporter: SafeErrorReporter,
        failures: FailureScope
    ): CliExitCode {

        val runtime by lazy {

            ensureExecutionNotInterrupted()
            context.enterPhase(
                ProcessExecutionPhase.BOOTSTRAP
            )

            val initialized = runtimeFactory()
            ensureExecutionNotInterrupted()
            initialized
        }

        val dispatcher = CommandDispatcher(

            parser = CommandParser(),

            handlers = mapOf(

                CliCommand.HELP to trackedHandler(
                    command = CliCommand.HELP,
                    context = context
                ) { arguments ->

                    context.enterPhase(
                        ProcessExecutionPhase.COMMAND_EXECUTION
                    )

                    helpHandler.execute(arguments)
                },

                CliCommand.VERSION to trackedHandler(
                    command = CliCommand.VERSION,
                    context = context
                ) { arguments ->

                    context.enterPhase(
                        ProcessExecutionPhase.COMMAND_EXECUTION
                    )

                    VersionCommandHandler(
                        responseWriter = responseWriter,
                        dataBuilder = JsonDataBuilder(failures = failures)
                    ).execute(arguments)
                },

                CliCommand.LIST_MODELS to trackedHandler(
                    command = CliCommand.LIST_MODELS,
                    context = context
                ) { arguments ->

                    val bindings = runtime.bindings

                    context.enterPhase(
                        ProcessExecutionPhase.COMMAND_EXECUTION
                    )

                    ListModelsCommandHandler(
                        bindings = bindings,
                        responseWriter = responseWriter,
                        dataBuilder = JsonDataBuilder(failures = failures)
                    ).execute(arguments)
                },

                CliCommand.DESCRIBE_MODEL to trackedHandler(
                    command = CliCommand.DESCRIBE_MODEL,
                    context = context
                ) { arguments ->

                    val bindings = runtime.bindings

                    context.enterPhase(
                        ProcessExecutionPhase.COMMAND_EXECUTION
                    )

                    DescribeModelCommandHandler(
                        bindings = bindings,
                        responseWriter = responseWriter,
                        dataBuilder = JsonDataBuilder(failures = failures),
                        schemaLoader = SchemaResourceLoader(failures = failures)
                    ).execute(arguments)
                },

                CliCommand.VALIDATE to trackedHandler(
                    command = CliCommand.VALIDATE,
                    context = context
                ) { arguments ->

                    val bindings = runtime.bindings

                    context.enterPhase(
                        ProcessExecutionPhase.REQUEST_PREPARATION
                    )

                    ValidateCommandHandler(
                        input = input,
                        requestPreparer = RequestPreparer(
                            bindings = bindings,
                            inputReader = BoundedInputReader(failures = failures),
                            requestDecoder = StrictJsonRequestDecoder(failures),
                            onTrustedRequestId =
                                context::acceptTrustedRequestId
                        ),
                        responseWriter = responseWriter,
                        dataBuilder = JsonDataBuilder(failures = failures),
                        onPhaseChanged = context::enterPhase
                    ).execute(arguments)
                },

                CliCommand.CALCULATE to trackedHandler(
                    command = CliCommand.CALCULATE,
                    context = context
                ) { arguments ->

                    val currentRuntime = runtime

                    context.enterPhase(
                        ProcessExecutionPhase.REQUEST_PREPARATION
                    )

                    CalculateCommandHandler(
                        input = input,
                        requestPreparer = RequestPreparer(
                            bindings = currentRuntime.bindings,
                            inputReader = BoundedInputReader(failures = failures),
                            requestDecoder = StrictJsonRequestDecoder(failures),
                            onTrustedRequestId =
                                context::acceptTrustedRequestId
                        ),
                        calculationExecutor = currentRuntime.calculations,
                        failures = failures,
                        responseWriter = responseWriter,
                        outputEncoder = CalculationOutputEncoder(failures = failures),
                        responseMapper = CalculationResponseMapper(
                            dataBuilder = JsonDataBuilder(failures = failures),
                            failures = failures
                        ),
                        onPhaseChanged = context::enterPhase
                    ).execute(arguments)
                }
            ),

            errorHandler = StandardCommandErrorHandler(
                errorReporter
            )
        )

        context.enterPhase(
            ProcessExecutionPhase.COMMAND_PARSING
        )

        return dispatcher.dispatch(args)
    }

    /**
     * Establishes the output mode after successful
     * command parsing and before handler execution.
     */
    private fun trackedHandler(
        command: CliCommand,
        context: ProcessExecutionContext,
        handler: CommandHandler
    ): CommandHandler {

        return CommandHandler { arguments ->

            ensureExecutionNotInterrupted()
            val mode = when (command) {

                CliCommand.HELP ->
                    ProcessOutputMode.HUMAN

                else ->
                    ProcessOutputMode.MACHINE
            }

            context.selectOutputMode(mode)

            handler.execute(arguments)
        }
    }
}
