package com.thermora.cli.command.handler

import com.thermora.cli.binding.ModelBindingRegistry
import com.thermora.cli.command.CommandArguments
import com.thermora.cli.command.CommandHandler
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.error.ErrorMapper
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.execution.ensureExecutionNotInterrupted
import com.thermora.cli.protocol.json.JsonDataBuilder
import com.thermora.cli.protocol.json.JsonDataBuildResult
import com.thermora.cli.protocol.json.ModelMetadataJson
import com.thermora.cli.protocol.response.ResponseEnvelope

/**
 * Returns metadata for all registered calculation models.
 *
 * Models are returned in deterministic identifier order.
 * Does not read stdin, validate inputs or execute calculations.
 */
internal class ListModelsCommandHandler(
    private val bindings: ModelBindingRegistry,
    private val responseWriter: MachineResponseWriter,
    private val dataBuilder: JsonDataBuilder =
        JsonDataBuilder()
) : CommandHandler {

    override fun execute(
        arguments: CommandArguments
    ): CliExitCode {

        check(arguments == CommandArguments.ListModels) {
            "Unexpected arguments for list-models command"
        }

        val result = dataBuilder.build {

            writeArrayFieldStart("models")

            for (binding in bindings.all()) {

                ensureExecutionNotInterrupted()
                writeStartObject()

                ModelMetadataJson.writeDescriptorFields(
                    generator = this,
                    descriptor = binding.descriptor
                )

                writeEndObject()
            }

            writeEndArray()
        }

        return when (result) {

            is JsonDataBuildResult.Success -> {

                responseWriter.write(
                    response = ResponseEnvelope.Success(
                        requestId = null,
                        data = result.json
                    ),
                    intendedExit = CliExitCode.SUCCESS
                )
            }

            is JsonDataBuildResult.Failure -> {

                val failure = ErrorMapper.fromResponseEncode(
                    result.error
                )

                responseWriter.write(
                    response = ResponseEnvelope.Failure(
                        requestId = null,
                        error = failure.error
                    ),
                    intendedExit = failure.exitCode
                )
            }
        }
    }
}
