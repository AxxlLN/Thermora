package com.thermora.cli.command.handler

import com.thermora.cli.diagnostics.SafeErrorReporter
import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonToken
import com.thermora.cli.binding.DefaultModelBindings
import com.thermora.cli.binding.ModelBinding
import com.thermora.cli.binding.ModelBindingRegistry
import com.thermora.cli.command.CommandArguments
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.protocol.json.JsonDataBuilder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.thermora.cli.command.SchemaDirection
import com.thermora.cli.schema.SchemaResourceLoader
import com.thermora.cli.schema.SchemaResourceSource

class DescribeModelCommandHandlerTest {

    @Test
    fun `returns complete sealed housing metadata`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute("sealed-housing-legacy")
        )

        val expected =
            """{"protocolVersion":1,"requestId":null,"status":"success","data":{"model":{"modelId":"sealed-housing-legacy","modelVersion":"1.0.0","name":"Sealed Housing (Legacy)","description":"Empirical sealed housing thermal model based on the original Excel methodology"},"inputSchema":{"schemaId":"thermora.sealed-housing.legacy.input","schemaVersion":1},"outputSchema":{"schemaId":"thermora.sealed-housing.legacy.output","schemaVersion":1}},"diagnostics":[]}""" +
                    "\n"

        assertEquals(expected, fixture.stdout())
        assertEquals("", fixture.stderr())
    }

    @Test
    fun `describes every default model`() {

        val bindings = DefaultModelBindings.create()

        assertEquals(6, bindings.size)

        for (binding in bindings) {

            val fixture = Fixture(bindings = bindings)

            assertEquals(
                CliExitCode.SUCCESS,
                fixture.execute(
                    binding.descriptor.id.value
                )
            )

            assertMetadata(
                json = fixture.stdout(),
                binding = binding
            )

            assertEquals("", fixture.stderr())
        }
    }

    @Test
    fun `returns only requested model metadata`() {

        val bindings = DefaultModelBindings.create()

        val binding = bindings.single {
            it.descriptor.id.value ==
                    "external-cooling-legacy"
        }

        val fixture = Fixture(bindings = bindings)

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute(
                "external-cooling-legacy"
            )
        )

        assertMetadata(
            json = fixture.stdout(),
            binding = binding
        )

        assertFalse(
            fixture.stdout().contains(
                "sealed-housing-legacy"
            )
        )
    }

    @Test
    fun `returns model not found for unknown identifier`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute("unknown-model")
        )

        assertModelNotFound(fixture)
    }

    @Test
    fun `returns model not found for empty registry`() {

        val fixture = Fixture(
            bindings = emptyList()
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute(
                "sealed-housing-legacy"
            )
        )

        assertModelNotFound(fixture)
    }

    @Test
    fun `does not describe unregistered default model`() {

        val bindings = DefaultModelBindings.create()
            .filter {
                it.descriptor.id.value ==
                        "external-cooling-legacy"
            }

        val fixture = Fixture(bindings = bindings)

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute(
                "sealed-housing-legacy"
            )
        )

        assertModelNotFound(fixture)
    }

    @Test
    fun `model lookup takes precedence over schema availability`() {

        for (
        direction in SchemaDirection.entries
        ) {

            val fixture = Fixture()

            assertEquals(
                CliExitCode.INVALID_REQUEST,
                fixture.handler.execute(
                    CommandArguments.DescribeModel(
                        modelId = "unknown-model",
                        schemaDirection = direction
                    )
                )
            )

            assertModelNotFound(fixture)
        }
    }

    @Test
    fun `returns failure when metadata exceeds byte limit`() {

        val fixture = Fixture(
            dataBuilder = JsonDataBuilder(
                maxBytes = 1
            )
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute(
                "sealed-housing-legacy"
            )
        )

        assertEquals(
            """{"protocolVersion":1,"requestId":null,"status":"failure","error":{"stage":"output","code":"RESPONSE_TOO_LARGE","message":"Response exceeds the UTF-8 byte limit"},"diagnostics":[]}""" +
                    "\n",
            fixture.stdout()
        )

        assertEquals("", fixture.stderr())
    }

    @Test
    fun `returns internal error when response delivery fails`() {

        var writeAttempts = 0

        val output = object : OutputStream() {

            override fun write(value: Int) {

                writeAttempts++

                throw IOException(
                    "PRIVATE_OUTPUT_FAILURE"
                )
            }
        }

        val fixture = Fixture(output = output)

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute(
                "sealed-housing-legacy"
            )
        )

        assertEquals(1, writeAttempts)

        assertEquals(
            "Failed to write response to output stream" +
                    System.lineSeparator(),
            fixture.stderr()
        )

        assertFalse(
            fixture.stderr().contains(
                "PRIVATE_OUTPUT_FAILURE"
            )
        )
    }

    @Test
    fun `rejects incompatible command arguments`() {

        val fixture = Fixture()

        assertFailsWith<IllegalStateException> {

            fixture.handler.execute(
                CommandArguments.ListModels
            )
        }

        assertEquals("", fixture.stdout())
        assertEquals("", fixture.stderr())

        assertTrue(
            fixture.responseWriter.canWriteResponse
        )
    }

    @Test
    fun `does not deliver second response`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute(
                "sealed-housing-legacy"
            )
        )

        val original = fixture.stdout()

        assertFailsWith<IllegalStateException> {

            fixture.execute(
                "external-cooling-legacy"
            )
        }

        assertEquals(original, fixture.stdout())
        assertEquals("", fixture.stderr())

        assertFalse(
            fixture.responseWriter.canWriteResponse
        )
    }

    @Test
    fun `does not deliver response after model lookup failure`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            fixture.execute("unknown-model")
        )

        val original = fixture.stdout()

        assertFailsWith<IllegalStateException> {

            fixture.execute(
                "sealed-housing-legacy"
            )
        }

        assertEquals(original, fixture.stdout())
        assertEquals("", fixture.stderr())
    }

    @Test
    fun `response is deterministic across registration orders`() {

        val bindings = DefaultModelBindings.create()

        val baseline = Fixture(
            bindings = bindings
        )

        assertEquals(
            CliExitCode.SUCCESS,
            baseline.execute(
                "sealed-housing-legacy"
            )
        )

        val expected = baseline.stdout()

        repeat(30) { seed ->

            val fixture = Fixture(
                bindings = bindings.shuffled(
                    kotlin.random.Random(seed)
                )
            )

            assertEquals(
                CliExitCode.SUCCESS,
                fixture.execute(
                    "sealed-housing-legacy"
                )
            )

            assertEquals(
                expected,
                fixture.stdout()
            )

            assertEquals("", fixture.stderr())
        }
    }

    @Test
    fun `returns unavailable when input schema resource is missing`() {

        val fixture = Fixture(
            schemaLoader = SchemaResourceLoader(
                source = SchemaResourceSource { null }
            )
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.handler.execute(
                CommandArguments.DescribeModel(
                    modelId = "sealed-housing-legacy",
                    schemaDirection = SchemaDirection.INPUT
                )
            )
        )

        assertSchemaUnavailable(fixture)
    }

    @Test
    fun `returns unavailable when output schema resource is missing`() {

        val fixture = Fixture(
            schemaLoader = SchemaResourceLoader(
                source = SchemaResourceSource { null }
            )
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.handler.execute(
                CommandArguments.DescribeModel(
                    modelId = "sealed-housing-legacy",
                    schemaDirection = SchemaDirection.OUTPUT
                )
            )
        )

        assertSchemaUnavailable(fixture)
    }

    private fun assertModelNotFound(
        fixture: Fixture
    ) {

        assertEquals(
            """{"protocolVersion":1,"requestId":null,"status":"failure","error":{"stage":"dispatch","code":"MODEL_NOT_FOUND","message":"Requested model is not registered"},"diagnostics":[]}""" +
                    "\n",
            fixture.stdout()
        )

        assertEquals("", fixture.stderr())
    }

    private fun assertSchemaUnavailable(
        fixture: Fixture
    ) {

        assertEquals(
            """{"protocolVersion":1,"requestId":null,"status":"failure","error":{"stage":"dispatch","code":"SCHEMA_RESOURCE_UNAVAILABLE","message":"Requested model schema is unavailable"},"diagnostics":[]}""" +
                    "\n",
            fixture.stdout()
        )

        assertEquals("", fixture.stderr())
    }

    /**
     * Independently verifies the public wire representation
     * against the registered model binding.
     */
    private fun assertMetadata(
        json: String,
        binding: ModelBinding<*, *>
    ) {

        val descriptor = binding.descriptor

        assertTrue(json.endsWith("\n"))

        assertEquals(
            1,
            json.count { it == '\n' }
        )

        JsonFactory()
            .createParser(json)
            .use { parser ->

                fun expect(token: JsonToken) {

                    assertEquals(
                        token,
                        parser.nextToken()
                    )
                }

                fun field(name: String) {

                    expect(JsonToken.FIELD_NAME)

                    assertEquals(
                        name,
                        parser.currentName()
                    )
                }

                fun stringField(
                    name: String,
                    value: String
                ) {

                    field(name)

                    expect(JsonToken.VALUE_STRING)

                    assertEquals(
                        value,
                        parser.text
                    )
                }

                fun intField(
                    name: String,
                    value: Int
                ) {

                    field(name)

                    expect(JsonToken.VALUE_NUMBER_INT)

                    assertEquals(
                        value,
                        parser.intValue
                    )
                }

                expect(JsonToken.START_OBJECT)

                intField(
                    "protocolVersion",
                    1
                )

                field("requestId")

                expect(JsonToken.VALUE_NULL)

                stringField(
                    "status",
                    "success"
                )

                field("data")

                expect(JsonToken.START_OBJECT)

                field("model")

                expect(JsonToken.START_OBJECT)

                stringField(
                    "modelId",
                    descriptor.id.value
                )

                stringField(
                    "modelVersion",
                    descriptor.version
                )

                stringField(
                    "name",
                    descriptor.name
                )

                field("description")

                val description =
                    descriptor.description

                if (description == null) {

                    expect(JsonToken.VALUE_NULL)

                } else {

                    expect(JsonToken.VALUE_STRING)

                    assertEquals(
                        description,
                        parser.text
                    )
                }

                expect(JsonToken.END_OBJECT)

                field("inputSchema")

                expect(JsonToken.START_OBJECT)

                stringField(
                    "schemaId",
                    binding.inputSchema.id
                )

                intField(
                    "schemaVersion",
                    binding.inputSchema.version
                )

                expect(JsonToken.END_OBJECT)

                field("outputSchema")

                expect(JsonToken.START_OBJECT)

                stringField(
                    "schemaId",
                    binding.outputSchema.id
                )

                intField(
                    "schemaVersion",
                    binding.outputSchema.version
                )

                expect(JsonToken.END_OBJECT)

                expect(JsonToken.END_OBJECT)

                field("diagnostics")

                expect(JsonToken.START_ARRAY)
                expect(JsonToken.END_ARRAY)

                expect(JsonToken.END_OBJECT)

                assertEquals(
                    null,
                    parser.nextToken()
                )
            }
    }

    private class Fixture(
        bindings: Collection<ModelBinding<*, *>> =
            DefaultModelBindings.create(),
        dataBuilder: JsonDataBuilder =
            JsonDataBuilder(),
        private val output: OutputStream =
            ByteArrayOutputStream(),
        schemaLoader: SchemaResourceLoader =
            SchemaResourceLoader()
    ) {

        private val errors =
            ByteArrayOutputStream()

        val responseWriter = MachineResponseWriter(
            output = output,
            errorReporter = SafeErrorReporter(PrintStream(
                errors,
                true,
                Charsets.UTF_8
            ))
        )

        val handler = DescribeModelCommandHandler(
            bindings = ModelBindingRegistry(bindings),
            responseWriter = responseWriter,
            dataBuilder = dataBuilder,
            schemaLoader = schemaLoader
        )

        fun execute(
            modelId: String
        ): CliExitCode =
            handler.execute(
                CommandArguments.DescribeModel(
                    modelId = modelId
                )
            )

        fun stdout(): String =
            (output as ByteArrayOutputStream)
                .toString(Charsets.UTF_8)

        fun stderr(): String =
            errors.toString(Charsets.UTF_8)
    }
}