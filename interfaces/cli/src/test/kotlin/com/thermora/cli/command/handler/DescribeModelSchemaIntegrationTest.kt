package com.thermora.cli.command.handler

import com.thermora.cli.diagnostics.SafeErrorReporter
import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonToken
import com.thermora.cli.binding.DefaultModelBindings
import com.thermora.cli.binding.ModelBinding
import com.thermora.cli.binding.ModelBindingRegistry
import com.thermora.cli.command.CommandArguments
import com.thermora.cli.command.SchemaDirection
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.protocol.json.JsonDataBuilder
import com.thermora.cli.schema.ClasspathSchemaResourceSource
import com.thermora.cli.schema.SchemaResourceCatalog
import com.thermora.cli.schema.SchemaResourceLoader
import com.thermora.cli.schema.SchemaResourceSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DescribeModelSchemaIntegrationTest {

    companion object {

        private const val MODEL_ID =
            "sealed-housing-legacy"

        private const val SCHEMA_URN =
            "urn:thermora.sealed-housing.legacy.input:1"

        private const val DRAFT =
            "https://json-schema.org/draft/2020-12/schema"

        private const val INPUT_RESOURCE =
            "model-v1/SealedHousingLegacyInput.schema.json"

        private const val OUTPUT_RESOURCE =
            "model-v1/SealedHousingLegacyOutput.schema.json"

        private const val UNAVAILABLE_RESPONSE =
            """{"protocolVersion":1,"requestId":null,"status":"failure","error":{"stage":"dispatch","code":"SCHEMA_RESOURCE_UNAVAILABLE","message":"Requested model schema is unavailable"},"diagnostics":[]}"""

        private const val TOO_LARGE_RESPONSE =
            """{"protocolVersion":1,"requestId":null,"status":"failure","error":{"stage":"output","code":"RESPONSE_TOO_LARGE","message":"Response exceeds the UTF-8 byte limit"},"diagnostics":[]}"""
    }

    // SI-01

    @Test
    fun `returns complete input schema`() {

        val binding = sealedHousingBinding()

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute(
                direction = SchemaDirection.INPUT
            )
        )

        assertSchemaResponse(
            fixture = fixture,
            binding = binding,
            direction = SchemaDirection.INPUT
        )
    }

    // SI-02

    @Test
    fun `returns complete output schema`() {

        val binding = sealedHousingBinding()

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute(
                direction = SchemaDirection.OUTPUT
            )
        )

        assertSchemaResponse(
            fixture = fixture,
            binding = binding,
            direction = SchemaDirection.OUTPUT
        )
    }

    // SI-03

    @Test
    fun `returns every registered model schema`() {

        val bindings = DefaultModelBindings.create()

        assertEquals(6, bindings.size)

        var verified = 0

        for (binding in bindings) {

            for (direction in SchemaDirection.entries) {

                val fixture = Fixture(
                    bindings = bindings
                )

                assertEquals(
                    CliExitCode.SUCCESS,
                    fixture.execute(
                        modelId = binding.descriptor.id.value,
                        direction = direction
                    )
                )

                assertSchemaResponse(
                    fixture = fixture,
                    binding = binding,
                    direction = direction
                )

                verified++
            }
        }

        assertEquals(12, verified)
    }

    // SI-04

    @Test
    fun `preserves complete schema token representation`() {

        val json = validJson(
            extraFields =
                ""","description":"Температура 🌡️","minimum":1.2300e+02,"examples":[0,-0.0,1e-300,true,null,{"value":"test"}]"""
        )

        val fixture = Fixture(
            source = sourceFor(json)
        )

        val exitCode = fixture.execute(
            direction = SchemaDirection.INPUT
        )

        assertEquals(
            CliExitCode.SUCCESS,
            exitCode,
            """
            Schema response generation failed.

            Exit code: $exitCode
            STDOUT: ${fixture.stdout()}
            STDERR: ${fixture.stderr()}
            """.trimIndent()
                )

        assertSchemaResponse(
            fixture = fixture,
            binding = sealedHousingBinding(),
            direction = SchemaDirection.INPUT,
            expectedJson = json
        )
    }

    @Test
    fun `maps a quote after a schema number to the public resource error`() {
        val json = validJson(
            extraFields = ""","minimum":1.2300e+02","examples":[]"""
        )

        assertUnavailable(Fixture(source = sourceFor(json)))
    }

    // SI-05

    @Test
    fun `metadata request does not open schema resources`() {

        var calls = 0

        val fixture = Fixture(
            source = SchemaResourceSource {

                calls++

                error("Resource must not be opened")
            }
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(0, calls)

        assertTrue(
            fixture.stdout().contains(
                "\"inputSchema\""
            )
        )

        assertTrue(
            fixture.stdout().contains(
                "\"outputSchema\""
            )
        )

        assertEquals("", fixture.stderr())
    }

    // SI-06

    @Test
    fun `unknown model does not open schema resources`() {

        for (direction in SchemaDirection.entries) {

            var calls = 0

            val fixture = Fixture(
                source = SchemaResourceSource {

                    calls++

                    error("Resource must not be opened")
                }
            )

            assertEquals(
                CliExitCode.INVALID_REQUEST,
                fixture.execute(
                    modelId = "unknown-model",
                    direction = direction
                )
            )

            assertEquals(0, calls)

            assertEquals(
                """{"protocolVersion":1,"requestId":null,"status":"failure","error":{"stage":"dispatch","code":"MODEL_NOT_FOUND","message":"Requested model is not registered"},"diagnostics":[]}""" +
                        "\n",
                fixture.stdout()
            )

            assertEquals("", fixture.stderr())
        }
    }

    // SI-07

    @Test
    fun `opens only requested schema resource`() {

        for (direction in SchemaDirection.entries) {

            val paths = mutableListOf<String>()

            val fixture = Fixture(
                source = SchemaResourceSource { path ->

                    paths.add(path)

                    ClasspathSchemaResourceSource.open(path)
                }
            )

            assertEquals(
                CliExitCode.SUCCESS,
                fixture.execute(
                    direction = direction
                )
            )

            val expectedPath = when (direction) {

                SchemaDirection.INPUT ->
                    INPUT_RESOURCE

                SchemaDirection.OUTPUT ->
                    OUTPUT_RESOURCE
            }

            assertEquals(
                listOf(expectedPath),
                paths
            )
        }
    }

    // SI-08

    @Test
    fun `maps malformed schema JSON to public resource error`() {

        val resources = listOf(
            "{",
            "[]",
            validJson() + " {}",
            validJson(
                extraFields =
                    ""","type":"duplicate""""
            )
        )

        for (json in resources) {

            assertUnavailable(
                Fixture(
                    source = sourceFor(json)
                )
            )
        }
    }

    // SI-09

    @Test
    fun `maps invalid resource encoding to public resource error`() {

        val resources = listOf(
            byteArrayOf(
                0xC3.toByte(),
                0x28.toByte()
            ),
            byteArrayOf(
                0xEF.toByte(),
                0xBB.toByte(),
                0xBF.toByte()
            ) + validJson().toByteArray(Charsets.UTF_8)
        )

        for (bytes in resources) {

            assertUnavailable(
                Fixture(
                    source = SchemaResourceSource {

                        ByteArrayInputStream(bytes)
                    }
                )
            )
        }
    }

    // SI-10

    @Test
    fun `maps schema identity mismatch to public resource error`() {

        assertUnavailable(
            Fixture(
                source = sourceFor(
                    validJson(
                        id = "urn:PRIVATE_SCHEMA_ID:2"
                    )
                )
            )
        )
    }

    // SI-11

    @Test
    fun `maps unsupported schema draft to public resource error`() {

        assertUnavailable(
            Fixture(
                source = sourceFor(
                    validJson(
                        draft = "PRIVATE_UNSUPPORTED_DRAFT"
                    )
                )
            )
        )
    }

    // SI-12

    @Test
    fun `maps oversized resource to public resource error`() {

        assertUnavailable(
            Fixture(
                source = sourceFor(validJson()),
                maxResourceBytes = 1
            )
        )
    }

    // SI-13

    @Test
    fun `does not expose resource reading exception details`() {

        assertUnavailable(
            Fixture(
                source = SchemaResourceSource {

                    throw IOException(
                        "PRIVATE_RESOURCE_PATH\nPRIVATE_EXCEPTION"
                    )
                }
            )
        )
    }

    // SI-14

    @Test
    fun `returns output error when schema response exceeds byte limit`() {

        val fixture = Fixture(
            dataBuilder = JsonDataBuilder(
                maxBytes = 1
            )
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute(
                direction = SchemaDirection.INPUT
            )
        )

        assertEquals(
            TOO_LARGE_RESPONSE + "\n",
            fixture.stdout()
        )

        assertEquals("", fixture.stderr())
    }

    // SI-15

    @Test
    fun `preserves schema numeric lexemes without conversion`() {

        val numbers = listOf(
            "0",
            "-0",
            "-0.0",
            "1.2300e+02",
            "1E-300",
            "1e+400",
            "123456789012345678901234567890"
        )

        val json = validJson(
            extraFields =
                ""","examples":[${numbers.joinToString(",")}]"""
        )

        val fixture = Fixture(
            source = sourceFor(json)
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute(
                direction = SchemaDirection.INPUT
            )
        )

        assertSchemaResponse(
            fixture = fixture,
            binding = sealedHousingBinding(),
            direction = SchemaDirection.INPUT,
            expectedJson = json
        )

        assertTrue(
            fixture.stdout().contains(
                "\"examples\":[${numbers.joinToString(",")}]"
            )
        )
    }

    // SI-16

    @Test
    fun `schema response is deterministic across repeated executions`() {

        val bindings = DefaultModelBindings.create()

        for (direction in SchemaDirection.entries) {

            val baseline = Fixture(
                bindings = bindings
            )

            assertEquals(
                CliExitCode.SUCCESS,
                baseline.execute(
                    direction = direction
                )
            )

            val expected = baseline.stdout()

            repeat(20) { seed ->

                val fixture = Fixture(
                    bindings = bindings.shuffled(
                        kotlin.random.Random(seed)
                    )
                )

                assertEquals(
                    CliExitCode.SUCCESS,
                    fixture.execute(
                        direction = direction
                    )
                )

                assertEquals(
                    expected,
                    fixture.stdout()
                )

                assertEquals("", fixture.stderr())
            }
        }
    }

    // SI-17

    @Test
    fun `rejects schema exceeding final response nesting limit`() {

        val nested =
            "[".repeat(39) +
                    "0" +
                    "]".repeat(39)

        val json = validJson(
            extraFields =
                ""","examples":$nested"""
        )

        val fixture = Fixture(
            source = sourceFor(json)
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute(
                direction = SchemaDirection.INPUT
            )
        )

        assertEquals(
            """{"protocolVersion":1,"requestId":null,"status":"failure","error":{"stage":"output","code":"OUTPUT_ENCODING_FAILED","message":"Response could not be encoded"},"diagnostics":[]}""" +
                    "\n",
            fixture.stdout()
        )

        assertEquals("", fixture.stderr())
    }

    // Independent wire verification

    private fun assertSchemaResponse(
        fixture: Fixture,
        binding: ModelBinding<*, *>,
        direction: SchemaDirection,
        expectedJson: String? = null
    ) {

        val schema = when (direction) {

            SchemaDirection.INPUT ->
                binding.inputSchema

            SchemaDirection.OUTPUT ->
                binding.outputSchema
        }

        val original = expectedJson ?: run {

            val path = assertNotNull(
                SchemaResourceCatalog.find(schema)
            )

            assertNotNull(
                ClasspathSchemaResourceSource.open(path)
            ).use {

                it.readBytes().toString(Charsets.UTF_8)
            }
        }

        val response = fixture.stdout()

        assertTrue(response.endsWith("\n"))

        assertEquals(
            1,
            response.count { it == '\n' }
        )

        assertFalse(
            response.startsWith("\uFEFF")
        )

        assertEquals("", fixture.stderr())

        JsonFactory()
            .createParser(response)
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

                intField("protocolVersion", 1)

                field("requestId")

                expect(JsonToken.VALUE_NULL)

                stringField("status", "success")

                field("data")

                expect(JsonToken.START_OBJECT)

                stringField(
                    "modelId",
                    binding.descriptor.id.value
                )

                stringField(
                    "modelVersion",
                    binding.descriptor.version
                )

                stringField(
                    "direction",
                    direction.wireName
                )

                stringField(
                    "schemaId",
                    schema.id
                )

                intField(
                    "schemaVersion",
                    schema.version
                )

                field("schema")

                expect(JsonToken.START_OBJECT)

                val actualTokens =
                    mutableListOf<Pair<JsonToken, String>>()

                var depth = 0

                do {

                    val token = assertNotNull(
                        parser.currentToken()
                    )

                    actualTokens.add(
                        token to parser.text
                    )

                    when (token) {

                        JsonToken.START_OBJECT,
                        JsonToken.START_ARRAY ->
                            depth++

                        JsonToken.END_OBJECT,
                        JsonToken.END_ARRAY ->
                            depth--

                        else -> Unit
                    }

                    if (depth > 0) {

                        assertNotNull(
                            parser.nextToken()
                        )
                    }

                } while (depth > 0)

                assertEquals(
                    tokenize(original),
                    actualTokens
                )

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

    private fun tokenize(
        json: String
    ): List<Pair<JsonToken, String>> {

        val tokens =
            mutableListOf<Pair<JsonToken, String>>()

        JsonFactory()
            .createParser(json)
            .use { parser ->

                while (true) {

                    val token =
                        parser.nextToken() ?: break

                    tokens.add(
                        token to parser.text
                    )
                }
            }

        return tokens
    }

    private fun assertUnavailable(
        fixture: Fixture
    ) {

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute(
                direction = SchemaDirection.INPUT
            )
        )

        assertEquals(
            UNAVAILABLE_RESPONSE + "\n",
            fixture.stdout()
        )

        assertEquals("", fixture.stderr())

        assertFalse(
            fixture.stdout().contains("PRIVATE_")
        )
    }

    private fun sealedHousingBinding(): ModelBinding<*, *> =
        DefaultModelBindings.create().single {

            it.descriptor.id.value == MODEL_ID
        }

    private fun validJson(
        id: String = SCHEMA_URN,
        draft: String = DRAFT,
        extraFields: String = ""
    ): String =
        """{"${'$'}schema":"$draft","${'$'}id":"$id","type":"object"$extraFields}"""

    private fun sourceFor(
        json: String
    ): SchemaResourceSource =
        SchemaResourceSource {

            ByteArrayInputStream(
                json.toByteArray(Charsets.UTF_8)
            )
        }

    private class Fixture(
        bindings: Collection<ModelBinding<*, *>> =
            DefaultModelBindings.create(),
        source: SchemaResourceSource =
            ClasspathSchemaResourceSource,
        maxResourceBytes: Int =
            SchemaResourceLoader.MAX_RESOURCE_BYTES,
        dataBuilder: JsonDataBuilder =
            JsonDataBuilder()
    ) {

        private val output =
            ByteArrayOutputStream()

        private val errors =
            ByteArrayOutputStream()

        private val responseWriter =
            MachineResponseWriter(
                output = output,
                errorReporter = SafeErrorReporter(PrintStream(
                    errors,
                    true,
                    Charsets.UTF_8
                ))
            )

        private val handler =
            DescribeModelCommandHandler(
                bindings = ModelBindingRegistry(bindings),
                responseWriter = responseWriter,
                dataBuilder = dataBuilder,
                schemaLoader = SchemaResourceLoader(
                    source = source,
                    maxResourceBytes = maxResourceBytes
                )
            )

        fun execute(
            modelId: String = MODEL_ID,
            direction: SchemaDirection? = null
        ): CliExitCode =
            handler.execute(
                CommandArguments.DescribeModel(
                    modelId = modelId,
                    schemaDirection = direction
                )
            )

        fun stdout(): String =
            output.toString(Charsets.UTF_8)

        fun stderr(): String =
            errors.toString(Charsets.UTF_8)
    }
}