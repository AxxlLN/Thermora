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

class ListModelsCommandHandlerTest {

    @Test
    fun `returns all six default models`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            DEFAULT_MODEL_IDS,
            readModelIds(fixture.stdout())
        )

        assertEquals("", fixture.stderr())
    }

    @Test
    fun `returns models in deterministic identifier order`() {

        val bindings = DefaultModelBindings.create()
            .reversed()

        val fixture = Fixture(bindings = bindings)

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            DEFAULT_MODEL_IDS,
            readModelIds(fixture.stdout())
        )
    }

    @Test
    fun `returns empty array for empty registry`() {

        val fixture = Fixture(
            bindings = emptyList()
        )

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            """{"protocolVersion":1,"requestId":null,"status":"success","data":{"models":[]},"diagnostics":[]}""" +
                    "\n",
            fixture.stdout()
        )

        assertEquals("", fixture.stderr())
    }

    @Test
    fun `returns only registered models`() {

        val bindings = DefaultModelBindings.create()
            .filter {
                it.descriptor.id.value in setOf(
                    "sealed-housing-legacy",
                    "forced-cooling-legacy"
                )
            }

        val fixture = Fixture(bindings = bindings)

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        assertEquals(
            listOf(
                "forced-cooling-legacy",
                "sealed-housing-legacy"
            ),
            readModelIds(fixture.stdout())
        )
    }

    @Test
    fun `preserves registered descriptor metadata`() {

        val bindings = DefaultModelBindings.create()

        val fixture = Fixture(bindings = bindings)

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        val expected = bindings
            .sortedBy { it.descriptor.id.value }
            .map { binding ->

                val descriptor = binding.descriptor

                mapOf(
                    "modelId" to descriptor.id.value,
                    "modelVersion" to descriptor.version,
                    "name" to descriptor.name,
                    "description" to descriptor.description
                )
            }

        assertEquals(
            expected,
            readModels(fixture.stdout())
        )
    }

    @Test
    fun `returns only public descriptor fields`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        val models = readModels(fixture.stdout())

        assertEquals(6, models.size)

        for (model in models) {

            assertEquals(
                setOf(
                    "modelId",
                    "modelVersion",
                    "name",
                    "description"
                ),
                model.keys
            )
        }
    }

    @Test
    fun `returns successful machine response envelope`() {

        val fixture = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            fixture.execute()
        )

        val json = fixture.stdout()

        assertTrue(
            json.startsWith(
                """{"protocolVersion":1,"requestId":null,"status":"success","data":{"models":["""
            )
        )

        assertTrue(
            json.endsWith(
                """]},"diagnostics":[]}""" + "\n"
            )
        )

        assertEquals(
            1,
            json.count { it == '\n' }
        )

        assertEquals("", fixture.stderr())
    }

    @Test
    fun `returns protocol failure when data exceeds limit`() {

        val fixture = Fixture(
            dataBuilder = JsonDataBuilder(
                maxBytes = 1
            )
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            fixture.execute()
        )

        assertEquals(
            """{"protocolVersion":1,"requestId":null,"status":"failure","error":{"stage":"output","code":"RESPONSE_TOO_LARGE","message":"Response exceeds the UTF-8 byte limit"},"diagnostics":[]}""" +
                    "\n",
            fixture.stdout()
        )

        assertEquals("", fixture.stderr())
    }

    @Test
    fun `returns internal error when output delivery fails`() {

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
            fixture.execute()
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
                CommandArguments.Version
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
            fixture.execute()
        )

        val original = fixture.stdout()

        assertFailsWith<IllegalStateException> {
            fixture.execute()
        }

        assertEquals(original, fixture.stdout())
        assertEquals("", fixture.stderr())

        assertFalse(
            fixture.responseWriter.canWriteResponse
        )
    }

    @Test
    fun `response is independent of registration order`() {

        val bindings = DefaultModelBindings.create()

        val baseline = Fixture(bindings = bindings)

        assertEquals(
            CliExitCode.SUCCESS,
            baseline.execute()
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
                fixture.execute()
            )

            assertEquals(
                expected,
                fixture.stdout()
            )

            assertEquals("", fixture.stderr())
        }
    }

    @Test
    fun `independent registries produce identical responses`() {

        val first = Fixture()
        val second = Fixture()

        assertEquals(
            CliExitCode.SUCCESS,
            first.execute()
        )

        assertEquals(
            CliExitCode.SUCCESS,
            second.execute()
        )

        assertEquals(
            first.stdout(),
            second.stdout()
        )
    }

    private fun readModelIds(
        json: String
    ): List<String> =
        readModels(json).map { model ->

            checkNotNull(model["modelId"])
        }

    /**
     * Parses model metadata independently of the production
     * metadata serializer.
     */
    private fun readModels(
        json: String
    ): List<Map<String, String?>> {

        val models =
            mutableListOf<Map<String, String?>>()

        JsonFactory()
            .createParser(json)
            .use { parser ->

                assertEquals(
                    JsonToken.START_OBJECT,
                    parser.nextToken()
                )

                var modelsFound = false

                while (
                    parser.nextToken() !=
                    JsonToken.END_OBJECT
                ) {

                    assertEquals(
                        JsonToken.FIELD_NAME,
                        parser.currentToken()
                    )

                    val field = parser.currentName()

                    parser.nextToken()

                    if (field != "data") {

                        parser.skipChildren()

                        continue
                    }

                    assertEquals(
                        JsonToken.START_OBJECT,
                        parser.currentToken()
                    )

                    assertEquals(
                        JsonToken.FIELD_NAME,
                        parser.nextToken()
                    )

                    assertEquals(
                        "models",
                        parser.currentName()
                    )

                    assertEquals(
                        JsonToken.START_ARRAY,
                        parser.nextToken()
                    )

                    modelsFound = true

                    while (
                        parser.nextToken() !=
                        JsonToken.END_ARRAY
                    ) {

                        assertEquals(
                            JsonToken.START_OBJECT,
                            parser.currentToken()
                        )

                        val model =
                            linkedMapOf<String, String?>()

                        while (
                            parser.nextToken() !=
                            JsonToken.END_OBJECT
                        ) {

                            assertEquals(
                                JsonToken.FIELD_NAME,
                                parser.currentToken()
                            )

                            val name = checkNotNull(
                                parser.currentName()
                            )

                            assertFalse(
                                model.containsKey(name)
                            )

                            val value = when (
                                parser.nextToken()
                            ) {

                                JsonToken.VALUE_STRING ->
                                    parser.text

                                JsonToken.VALUE_NULL ->
                                    null

                                else ->
                                    error(
                                        "Unexpected metadata value"
                                    )
                            }

                            model[name] = value
                        }

                        models.add(model)
                    }

                    assertEquals(
                        JsonToken.END_OBJECT,
                        parser.nextToken()
                    )
                }

                assertTrue(modelsFound)

                assertEquals(
                    null,
                    parser.nextToken()
                )
            }

        return models
    }

    private class Fixture(
        bindings: Collection<ModelBinding<*, *>> =
            DefaultModelBindings.create(),
        dataBuilder: JsonDataBuilder =
            JsonDataBuilder(),
        private val output: OutputStream =
            ByteArrayOutputStream()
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

        val handler = ListModelsCommandHandler(
            bindings = ModelBindingRegistry(bindings),
            responseWriter = responseWriter,
            dataBuilder = dataBuilder
        )

        fun execute(): CliExitCode =
            handler.execute(
                CommandArguments.ListModels
            )

        fun stdout(): String =
            (output as ByteArrayOutputStream)
                .toString(Charsets.UTF_8)

        fun stderr(): String =
            errors.toString(Charsets.UTF_8)
    }

    private companion object {

        val DEFAULT_MODEL_IDS = listOf(
            "external-cooling-legacy",
            "finned-housing-legacy",
            "forced-cooling-legacy",
            "internal-mixing-legacy",
            "perforated-housing-legacy",
            "sealed-housing-legacy"
        )
    }
}