package com.thermora.cli.protocol.json

import com.thermora.application.ports.snapshot.SnapshotSchema
import com.thermora.calculation.api.metadata.CalculationModelDescriptor
import com.thermora.calculation.api.metadata.CalculationModelId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ModelMetadataJsonTest {

    private val builder = JsonDataBuilder()

    @Test
    fun `writes complete model descriptor`() {

        val descriptor = CalculationModelDescriptor(
            id = CalculationModelId("test-model"),
            name = "Test Model",
            version = "1.2.3",
            description = "Test description"
        )

        val result = encodeDescriptor(descriptor)

        assertEquals(
            """{"modelId":"test-model","modelVersion":"1.2.3","name":"Test Model","description":"Test description"}""",
            result
        )
    }

    @Test
    fun `writes null description explicitly`() {

        val descriptor = CalculationModelDescriptor(
            id = CalculationModelId("test-model"),
            name = "Test Model",
            version = "1.0.0"
        )

        val result = encodeDescriptor(descriptor)

        assertEquals(
            """{"modelId":"test-model","modelVersion":"1.0.0","name":"Test Model","description":null}""",
            result
        )
    }

    @Test
    fun `preserves empty description`() {

        val descriptor = CalculationModelDescriptor(
            id = CalculationModelId("test-model"),
            name = "Test Model",
            version = "1.0.0",
            description = ""
        )

        val result = encodeDescriptor(descriptor)

        assertEquals(
            """{"modelId":"test-model","modelVersion":"1.0.0","name":"Test Model","description":""}""",
            result
        )
    }

    @Test
    fun `escapes special characters in descriptor fields`() {

        val descriptor = CalculationModelDescriptor(
            id = CalculationModelId("test-model"),
            name = "Model \"A\"",
            version = "1.0.0",
            description = "Path: A\\B\nNext line"
        )

        val result = encodeDescriptor(descriptor)

        assertEquals(
            """{"modelId":"test-model","modelVersion":"1.0.0","name":"Model \"A\"","description":"Path: A\\B\nNext line"}""",
            result
        )
    }

    @Test
    fun `preserves Unicode metadata`() {

        val descriptor = CalculationModelDescriptor(
            id = CalculationModelId("test-model"),
            name = "Тепловая модель",
            version = "1.0.0",
            description = "Расчёт температуры 🌡"
        )

        val result = encodeDescriptor(descriptor)

        assertEquals(
            """{"modelId":"test-model","modelVersion":"1.0.0","name":"Тепловая модель","description":"Расчёт температуры 🌡"}""",
            result
        )
    }

    @Test
    fun `writes input schema metadata`() {

        val result = assertIs<JsonDataBuildResult.Success>(
            builder.build {

                ModelMetadataJson.writeSchemaField(
                    generator = this,
                    fieldName = "inputSchema",
                    schema = SnapshotSchema(
                        id = "thermora.test.input",
                        version = 1
                    )
                )
            }
        )

        assertEquals(
            """{"inputSchema":{"schemaId":"thermora.test.input","schemaVersion":1}}""",
            result.json
        )
    }

    @Test
    fun `writes output schema metadata`() {

        val result = assertIs<JsonDataBuildResult.Success>(
            builder.build {

                ModelMetadataJson.writeSchemaField(
                    generator = this,
                    fieldName = "outputSchema",
                    schema = SnapshotSchema(
                        id = "thermora.test.output",
                        version = 2
                    )
                )
            }
        )

        assertEquals(
            """{"outputSchema":{"schemaId":"thermora.test.output","schemaVersion":2}}""",
            result.json
        )
    }

    @Test
    fun `writes maximum schema version as integer`() {

        val result = assertIs<JsonDataBuildResult.Success>(
            builder.build {

                ModelMetadataJson.writeSchemaField(
                    generator = this,
                    fieldName = "inputSchema",
                    schema = SnapshotSchema(
                        id = "thermora.test.input",
                        version = Int.MAX_VALUE
                    )
                )
            }
        )

        assertEquals(
            """{"inputSchema":{"schemaId":"thermora.test.input","schemaVersion":2147483647}}""",
            result.json
        )
    }

    @Test
    fun `escapes schema identifier`() {

        val result = assertIs<JsonDataBuildResult.Success>(
            builder.build {

                ModelMetadataJson.writeSchemaField(
                    generator = this,
                    fieldName = "inputSchema",
                    schema = SnapshotSchema(
                        id = "test\"schema\\input",
                        version = 1
                    )
                )
            }
        )

        assertEquals(
            """{"inputSchema":{"schemaId":"test\"schema\\input","schemaVersion":1}}""",
            result.json
        )
    }

    @Test
    fun `combines descriptor and schema metadata`() {

        val descriptor = CalculationModelDescriptor(
            id = CalculationModelId("test-model"),
            name = "Test Model",
            version = "1.0.0"
        )

        val result = assertIs<JsonDataBuildResult.Success>(
            builder.build {

                ModelMetadataJson.writeDescriptorFields(
                    generator = this,
                    descriptor = descriptor
                )

                ModelMetadataJson.writeSchemaField(
                    generator = this,
                    fieldName = "inputSchema",
                    schema = SnapshotSchema(
                        id = "thermora.test.input",
                        version = 1
                    )
                )

                ModelMetadataJson.writeSchemaField(
                    generator = this,
                    fieldName = "outputSchema",
                    schema = SnapshotSchema(
                        id = "thermora.test.output",
                        version = 2
                    )
                )
            }
        )

        assertEquals(
            """{"modelId":"test-model","modelVersion":"1.0.0","name":"Test Model","description":null,"inputSchema":{"schemaId":"thermora.test.input","schemaVersion":1},"outputSchema":{"schemaId":"thermora.test.output","schemaVersion":2}}""",
            result.json
        )
    }

    @Test
    fun `serialization is deterministic`() {

        val descriptor = CalculationModelDescriptor(
            id = CalculationModelId("test-model"),
            name = "Test Model",
            version = "1.0.0",
            description = "Description"
        )

        val expected = encodeDescriptor(descriptor)

        repeat(100) {

            assertEquals(
                expected,
                encodeDescriptor(descriptor)
            )
        }
    }

    private fun encodeDescriptor(
        descriptor: CalculationModelDescriptor
    ): String {

        val result = assertIs<JsonDataBuildResult.Success>(
            builder.build {

                ModelMetadataJson.writeDescriptorFields(
                    generator = this,
                    descriptor = descriptor
                )
            }
        )

        return result.json
    }
}