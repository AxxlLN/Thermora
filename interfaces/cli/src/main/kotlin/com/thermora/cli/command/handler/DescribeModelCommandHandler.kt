package com.thermora.cli.command.handler

import com.thermora.calculation.api.metadata.CalculationModelId
import com.thermora.cli.binding.ModelBindingRegistry
import com.thermora.cli.command.CommandArguments
import com.thermora.cli.command.CommandHandler
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.error.DispatchFailure
import com.thermora.cli.execution.error.ErrorMapper
import com.thermora.cli.execution.error.MappedError
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.protocol.json.JsonDataBuilder
import com.thermora.cli.protocol.json.JsonDataBuildResult
import com.thermora.cli.protocol.json.ModelMetadataJson
import com.thermora.cli.protocol.response.ResponseEnvelope

/**
 * Returns public metadata for a registered calculation model.
 *
 * Does not read stdin, validate inputs or execute calculations.
 */
internal class DescribeModelCommandHandler(
    private val bindings: ModelBindingRegistry,
    private val responseWriter: MachineResponseWriter,
    private val dataBuilder: JsonDataBuilder =
        JsonDataBuilder()
) : CommandHandler {

    override fun execute(
        arguments: CommandArguments
    ): CliExitCode {

        check(arguments is CommandArguments.DescribeModel) {
            "Unexpected arguments for describe-model command"
        }

        val modelId = CalculationModelId(
            arguments.modelId
        )

        val binding = bindings.find(modelId)
            ?: return writeFailure(
                ErrorMapper.fromDispatch(
                    DispatchFailure.MODEL_NOT_FOUND
                )
            )

        // Runtime schema resources will be connected
        // during the next implementation stage.
        if (arguments.schemaDirection != null) {

            return writeFailure(
                ErrorMapper.fromDispatch(
                    DispatchFailure.SCHEMA_RESOURCE_UNAVAILABLE
                )
            )
        }

        val result = dataBuilder.build {

            writeObjectFieldStart("model")

            ModelMetadataJson.writeDescriptorFields(
                generator = this,
                descriptor = binding.descriptor
            )

            writeEndObject()

            ModelMetadataJson.writeSchemaField(
                generator = this,
                fieldName = "inputSchema",
                schema = binding.inputSchema
            )

            ModelMetadataJson.writeSchemaField(
                generator = this,
                fieldName = "outputSchema",
                schema = binding.outputSchema
            )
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

                writeFailure(
                    ErrorMapper.fromResponseEncode(
                        result.error
                    )
                )
            }
        }
    }

    private fun writeFailure(
        failure: MappedError
    ): CliExitCode {

        return responseWriter.write(
            response = ResponseEnvelope.Failure(
                requestId = null,
                error = failure.error
            ),
            intendedExit = failure.exitCode
        )
    }
}