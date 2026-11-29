package com.thermora.cli.protocol.json

import com.fasterxml.jackson.core.JsonGenerator
import com.thermora.application.ports.snapshot.SnapshotSchema
import com.thermora.calculation.api.metadata.CalculationModelDescriptor

/**
 * Writes public calculation model and schema metadata.
 *
 * Shared by model discovery and description commands.
 * Does not expose implementation-specific JVM types.
 */
internal object ModelMetadataJson {

    fun writeDescriptorFields(
        generator: JsonGenerator,
        descriptor: CalculationModelDescriptor
    ) {

        generator.writeStringField(
            "modelId",
            descriptor.id.value
        )

        generator.writeStringField(
            "modelVersion",
            descriptor.version
        )

        generator.writeStringField(
            "name",
            descriptor.name
        )

        val description = descriptor.description

        if (description == null) {

            generator.writeNullField("description")

        } else {

            generator.writeStringField(
                "description",
                description
            )
        }
    }

    fun writeSchemaField(
        generator: JsonGenerator,
        fieldName: String,
        schema: SnapshotSchema
    ) {

        generator.writeObjectFieldStart(fieldName)

        generator.writeStringField(
            "schemaId",
            schema.id
        )

        generator.writeNumberField(
            "schemaVersion",
            schema.version
        )

        generator.writeEndObject()
    }
}