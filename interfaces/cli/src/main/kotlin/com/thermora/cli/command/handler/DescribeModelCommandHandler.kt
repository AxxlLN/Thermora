package com.thermora.cli.command.handler

import com.thermora.calculation.api.metadata.CalculationModelId
import com.thermora.cli.binding.ModelBinding
import com.thermora.cli.binding.ModelBindingRegistry
import com.thermora.cli.command.CommandArguments
import com.thermora.cli.command.CommandHandler
import com.thermora.cli.command.SchemaDirection
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.error.DispatchFailure
import com.thermora.cli.execution.error.ErrorMapper
import com.thermora.cli.execution.error.MappedError
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.execution.ensureExecutionNotInterrupted
import com.thermora.cli.protocol.json.JsonDataBuilder
import com.thermora.cli.protocol.json.JsonDataBuildResult
import com.thermora.cli.protocol.json.ModelMetadataJson
import com.thermora.cli.protocol.response.ResponseEnvelope
import com.thermora.cli.schema.SchemaLoadResult
import com.thermora.cli.schema.SchemaResourceLoader

/**
 * Describes registered calculation models and their
 * versioned serialization schemas.
 *
 * Does not read standard input or execute calculations.
 */
internal class DescribeModelCommandHandler(
    private val bindings: ModelBindingRegistry,
    private val responseWriter: MachineResponseWriter,
    private val dataBuilder: JsonDataBuilder =
        JsonDataBuilder(),
    private val schemaLoader: SchemaResourceLoader =
        SchemaResourceLoader()
) : CommandHandler {

    override fun execute(
        arguments: CommandArguments
    ): CliExitCode {

        check(arguments is CommandArguments.DescribeModel) {
            "Unexpected arguments for describe-model command"
        }

        ensureExecutionNotInterrupted()
        val modelId =
            CalculationModelId(arguments.modelId)

        val binding = bindings.find(modelId)
            ?: return writeFailure(
                ErrorMapper.fromDispatch(
                    DispatchFailure.MODEL_NOT_FOUND
                )
            )

        val direction = arguments.schemaDirection

        return if (direction == null) {

            describeMetadata(binding)

        } else {

            describeSchema(
                binding = binding,
                direction = direction
            )
        }
    }

    private fun describeMetadata(
        binding: ModelBinding<*, *>
    ): CliExitCode {

        val result = dataBuilder.build {

            writeObjectFieldStart("model")

            ModelMetadataJson.writeDescriptorFields(
                generator = this,
                descriptor = binding.descriptor
            )

            writeEndObject()

            ensureExecutionNotInterrupted()
            ModelMetadataJson.writeSchemaField(
                generator = this,
                fieldName = "inputSchema",
                schema = binding.inputSchema
            )

            ensureExecutionNotInterrupted()
            ModelMetadataJson.writeSchemaField(
                generator = this,
                fieldName = "outputSchema",
                schema = binding.outputSchema
            )
        }

        return writeData(result)
    }

    private fun describeSchema(
        binding: ModelBinding<*, *>,
        direction: SchemaDirection
    ): CliExitCode {

        val schema = when (direction) {

            SchemaDirection.INPUT ->
                binding.inputSchema

            SchemaDirection.OUTPUT ->
                binding.outputSchema
        }

        val loaded = schemaLoader.load(schema)

        return when (loaded) {

            is SchemaLoadResult.Success -> {

                val descriptor = binding.descriptor
                val result = dataBuilder.build {

                    writeStringField(
                        "modelId",
                        descriptor.id.value
                    )

                    writeStringField(
                        "modelVersion",
                        descriptor.version
                    )

                    writeStringField(
                        "direction",
                        direction.wireName
                    )

                    writeStringField(
                        "schemaId",
                        schema.id
                    )

                    writeNumberField(
                        "schemaVersion",
                        schema.version
                    )

                    writeFieldName("schema")

                    writeRawValue(loaded.json)
                }

                writeData(result)
            }

            is SchemaLoadResult.Failure ->
                writeFailure(
                    ErrorMapper.fromDispatch(
                        DispatchFailure
                            .SCHEMA_RESOURCE_UNAVAILABLE
                    )
                )
        }
    }

    private fun writeData(
        result: JsonDataBuildResult
    ): CliExitCode = when (result) {

        is JsonDataBuildResult.Success ->
            responseWriter.write(
                response = ResponseEnvelope.Success(
                    requestId = null,
                    data = result.json
                ),
                intendedExit = CliExitCode.SUCCESS
            )

        is JsonDataBuildResult.Failure ->
            writeFailure(
                ErrorMapper.fromResponseEncode(
                    result.error
                )
            )
    }

    private fun writeFailure(
        failure: MappedError
    ): CliExitCode =
        responseWriter.write(
            response = ResponseEnvelope.Failure(
                requestId = null,
                error = failure.error
            ),
            intendedExit = failure.exitCode
        )
}
