package com.thermora.cli.protocol.json

import com.thermora.cli.protocol.response.ResponseEncodeError
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame

class JsonDataBuilderTest {

    private val builder = JsonDataBuilder()

    @Test
    fun `builds empty object`() {

        val result = assertIs<JsonDataBuildResult.Success>(
            builder.build {}
        )

        assertEquals("{}", result.json)
    }

    @Test
    fun `rejects a second root introduced by raw insertion`() {
        val result = builder.build {
            writeFieldName("value")
            writeRawValue("""1} {"second":2""")
        }

        assertEquals(JsonDataBuildResult.Failure(ResponseEncodeError.INVALID_RESPONSE), result)
    }

    @Test
    fun `rejects malformed generator UTF8 without substituting replacement characters`() {
        val malformed = byteArrayOf(0xc3.toByte(), 0x28)
        val result = builder.build {
            writeFieldName("value")
            writeUTF8String(malformed, 0, malformed.size)
        }

        assertEquals(JsonDataBuildResult.Failure(ResponseEncodeError.INVALID_RESPONSE), result)
    }

    @Test
    fun `preserves valid UTF8 and nested raw numeric lexemes`() {
        val raw = """{"values":[1.2300e+02,-0.0,1e-300,"🌡️","\uD83C\uDF21"]}"""
        val result = assertIs<JsonDataBuildResult.Success>(
            builder.build {
                writeStringField("literal", "\uFFFD")
                writeFieldName("raw")
                writeRawValue(raw)
            }
        )

        assertEquals("""{"literal":"�","raw":$raw}""", result.json)
    }

    @Test
    fun `builds object with primitive fields`() {

        val result = assertIs<JsonDataBuildResult.Success>(
            builder.build {
                writeStringField("name", "Thermora")
                writeNumberField("version", 1)
                writeBooleanField("valid", true)
                writeNullField("description")
            }
        )

        assertEquals(
            """{"name":"Thermora","version":1,"valid":true,"description":null}""",
            result.json
        )
    }

    @Test
    fun `builds nested objects and arrays`() {

        val result = assertIs<JsonDataBuildResult.Success>(
            builder.build {

                writeObjectFieldStart("model")
                writeStringField("id", "sealed-housing-legacy")
                writeEndObject()

                writeArrayFieldStart("versions")
                writeNumber(1)
                writeNumber(2)
                writeEndArray()
            }
        )

        assertEquals(
            """{"model":{"id":"sealed-housing-legacy"},"versions":[1,2]}""",
            result.json
        )
    }

    @Test
    fun `escapes dynamic string values`() {

        val result = assertIs<JsonDataBuildResult.Success>(
            builder.build {
                writeStringField(
                    "value",
                    "quote=\" slash=\\ newline=\n"
                )
            }
        )

        assertEquals(
            """{"value":"quote=\" slash=\\ newline=\n"}""",
            result.json
        )
    }

    @Test
    fun `preserves Unicode text`() {

        val result = assertIs<JsonDataBuildResult.Success>(
            builder.build {
                writeStringField(
                    "name",
                    "Тепловой расчёт 🌡"
                )
            }
        )

        assertEquals(
            """{"name":"Тепловой расчёт 🌡"}""",
            result.json
        )
    }

    @Test
    fun `rejects duplicate fields`() {

        val result = assertIs<JsonDataBuildResult.Failure>(
            builder.build {
                writeNumberField("value", 1)
                writeNumberField("value", 2)
            }
        )

        assertEquals(
            ResponseEncodeError.INVALID_RESPONSE,
            result.error
        )
    }

    @Test
    fun `rejects unfinished nested object`() {

        val result = assertIs<JsonDataBuildResult.Failure>(
            builder.build {
                writeObjectFieldStart("nested")
                writeNumberField("value", 1)
            }
        )

        assertEquals(
            ResponseEncodeError.INVALID_RESPONSE,
            result.error
        )
    }

    @Test
    fun `accepts exact byte limit`() {

        val result = assertIs<JsonDataBuildResult.Success>(
            JsonDataBuilder(maxBytes = 7).build {
                writeNumberField("a", 1)
            }
        )

        assertEquals("""{"a":1}""", result.json)
    }

    @Test
    fun `rejects exceeded byte limit`() {

        val result = assertIs<JsonDataBuildResult.Failure>(
            JsonDataBuilder(maxBytes = 6).build {
                writeNumberField("a", 1)
            }
        )

        assertEquals(
            ResponseEncodeError.RESPONSE_TOO_LARGE,
            result.error
        )
    }

    @Test
    fun `measures UTF-8 bytes rather than characters`() {

        val result = assertIs<JsonDataBuildResult.Failure>(
            JsonDataBuilder(maxBytes = 9).build {
                writeStringField("a", "Я")
            }
        )

        assertEquals(
            ResponseEncodeError.RESPONSE_TOO_LARGE,
            result.error
        )
    }

    @Test
    fun `rejects invalid byte limits`() {

        assertFailsWith<IllegalArgumentException> {
            JsonDataBuilder(maxBytes = 0)
        }

        assertFailsWith<IllegalArgumentException> {
            JsonDataBuilder(
                maxBytes =
                    ProtocolJsonFactory.MAX_RESPONSE_JSON_BYTES + 1
            )
        }
    }

    @Test
    fun `propagates unexpected exceptions`() {

        val exception = IllegalStateException("test")

        val actual = assertFailsWith<IllegalStateException> {
            builder.build {
                throw exception
            }
        }

        assertSame(exception, actual)
    }

    @Test
    fun `propagates cancellation`() {

        val exception = CancellationException("test")

        val actual = assertFailsWith<CancellationException> {
            builder.build {
                throw exception
            }
        }

        assertSame(exception, actual)
    }

    @Test
    fun `propagates JVM errors`() {

        val error = AssertionError("test")

        val actual = assertFailsWith<AssertionError> {
            builder.build {
                throw error
            }
        }

        assertSame(error, actual)
    }

    @Test
    fun `restores interruption flag and propagates exception`() {

        val exception = InterruptedException("test")

        try {

            val actual = assertFailsWith<InterruptedException> {
                builder.build {
                    throw exception
                }
            }

            assertSame(exception, actual)

            assertEquals(
                true,
                Thread.currentThread().isInterrupted
            )

        } finally {

            Thread.interrupted()
        }
    }

    @Test
    fun `supports repeated independent invocations`() {

        repeat(100) { index ->

            val result = assertIs<JsonDataBuildResult.Success>(
                builder.build {
                    writeNumberField("index", index)
                }
            )

            assertEquals(
                """{"index":$index}""",
                result.json
            )
        }
    }
}