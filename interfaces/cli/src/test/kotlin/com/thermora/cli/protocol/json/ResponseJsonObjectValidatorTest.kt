package com.thermora.cli.protocol.json

import com.thermora.cli.protocol.ProtocolLimits
import com.thermora.cli.protocol.response.ResponseEncodeError
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ResponseJsonObjectValidatorTest {

    // Valid JSON objects

    @Test
    fun `should accept empty object`() {

        assertNull(
            ResponseJsonObjectValidator.validate("{}")
        )
    }

    @Test
    fun `should accept nested objects`() {

        assertNull(
            ResponseJsonObjectValidator.validate(
                """{"outer":{"inner":{"value":42}}}"""
            )
        )
    }

    @Test
    fun `should accept arrays inside object`() {

        assertNull(
            ResponseJsonObjectValidator.validate(
                """{"values":[1,2,{"value":3},[4,5]]}"""
            )
        )
    }

    @Test
    fun `should accept all supported JSON value types`() {

        val json = """
            {
                "integer":42,
                "decimal":42.5,
                "boolean":true,
                "falseValue":false,
                "nullValue":null,
                "string":"value",
                "array":[],
                "object":{}
            }
        """.trimIndent()

        assertNull(
            ResponseJsonObjectValidator.validate(json)
        )
    }

    @Test
    fun `should accept surrounding JSON whitespace`() {

        assertNull(
            ResponseJsonObjectValidator.validate(
                " \t\r\n{}\n\r\t "
            )
        )
    }

    @Test
    fun `should accept valid scientific notation`() {

        assertNull(
            ResponseJsonObjectValidator.validate(
                """{"a":1e100,"b":-1.25E-10,"c":-0.0}"""
            )
        )
    }

    @Test
    fun `should not require numbers to fit binary64`() {

        assertNull(
            ResponseJsonObjectValidator.validate(
                """{"value":1e10000}"""
            )
        )
    }

    // Invalid roots

    @Test
    fun `should reject empty input`() {

        assertInvalid("")
    }

    @Test
    fun `should reject whitespace only input`() {

        assertInvalid(" \r\n\t ")
    }

    @Test
    fun `should reject array root`() {

        assertInvalid("[]")
    }

    @Test
    fun `should reject primitive roots`() {

        listOf(
            "null",
            "true",
            "false",
            "42",
            "42.5",
            "\"value\""
        ).forEach(::assertInvalid)
    }

    @Test
    fun `should reject multiple root objects`() {

        assertInvalid("{} {}")
    }

    @Test
    fun `should reject trailing primitive value`() {

        assertInvalid("{} true")
    }

    @Test
    fun `should reject trailing invalid content`() {

        assertInvalid("{} trailing")
    }

    // Malformed JSON

    @Test
    fun `should reject incomplete object`() {

        assertInvalid("""{"value":42""")
    }

    @Test
    fun `should reject incomplete nested array`() {

        assertInvalid("""{"value":[1,2}""")
    }

    @Test
    fun `should reject missing field value`() {

        assertInvalid("""{"value":}""")
    }

    @Test
    fun `should reject trailing comma`() {

        assertInvalid("""{"value":42,}""")
    }

    @Test
    fun `should reject unquoted field names`() {

        assertInvalid("{value:42}")
    }

    @Test
    fun `should reject single quoted strings`() {

        assertInvalid("{'value':'text'}")
    }

    @Test
    fun `should reject JSON comments`() {

        assertInvalid("""{/* comment */"value":42}""")
    }

    @Test
    fun `should reject nonstandard numeric literals`() {

        listOf(
            """{"value":NaN}""",
            """{"value":Infinity}""",
            """{"value":-Infinity}""",
            """{"value":01}""",
            """{"value":+1}"""
        ).forEach(::assertInvalid)
    }

    // Duplicate detection

    @Test
    fun `should reject duplicate root fields`() {

        assertInvalid(
            """{"value":1,"value":2}"""
        )
    }

    @Test
    fun `should reject duplicate nested fields`() {

        assertInvalid(
            """{"outer":{"value":1,"value":2}}"""
        )
    }

    @Test
    fun `should reject duplicate fields inside arrays`() {

        assertInvalid(
            """{"items":[{"value":1,"value":2}]}"""
        )
    }

    @Test
    fun `should reject equivalent escaped field names`() {

        assertInvalid(
            """{"value":1,"\u0076alue":2}"""
        )
    }

    @Test
    fun `should accept same field name in separate objects`() {

        assertNull(
            ResponseJsonObjectValidator.validate(
                """{"a":{"value":1},"b":{"value":2}}"""
            )
        )
    }

    // JSON injection protection

    @Test
    fun `should reject sibling field injection`() {

        assertInvalid(
            """{},"injected":true"""
        )
    }

    @Test
    fun `should reject enclosing object escape`() {

        assertInvalid(
            """{}},"injected":{}"""
        )
    }

    @Test
    fun `should accept injection like text inside string`() {

        assertNull(
            ResponseJsonObjectValidator.validate(
                """{"value":"},\"injected\":true"}"""
            )
        )
    }

    // Unicode

    @Test
    fun `should accept literal multilingual text`() {

        assertNull(
            ResponseJsonObjectValidator.validate(
                """{"value":"Температура 温度"}"""
            )
        )
    }

    @Test
    fun `should accept supplementary Unicode characters`() {

        assertNull(
            ResponseJsonObjectValidator.validate(
                """{"value":"😀"}"""
            )
        )
    }

    @Test
    fun `should accept escaped surrogate pair`() {

        assertNull(
            ResponseJsonObjectValidator.validate(
                """{"value":"\uD83D\uDE00"}"""
            )
        )
    }

    @Test
    fun `should reject literal unpaired high surrogate`() {

        assertInvalid(
            "{\"value\":\"\uD800\"}"
        )
    }

    @Test
    fun `should reject literal unpaired low surrogate`() {

        assertInvalid(
            "{\"value\":\"\uDC00\"}"
        )
    }

    @Test
    fun `should reject escaped unpaired high surrogate`() {

        assertInvalid(
            """{"value":"\uD800"}"""
        )
    }

    @Test
    fun `should reject escaped unpaired low surrogate`() {

        assertInvalid(
            """{"value":"\uDC00"}"""
        )
    }

    @Test
    fun `should reject invalid Unicode field name`() {

        assertInvalid(
            """{"\uD800":42}"""
        )
    }

    @Test
    fun `should reject unescaped control characters`() {

        assertInvalid(
            "{\"value\":\"a\u0000b\"}"
        )
    }

    @Test
    fun `should accept escaped control characters`() {

        assertNull(
            ResponseJsonObjectValidator.validate(
                """{"value":"a\u0000b\n\r\t"}"""
            )
        )
    }

    @Test
    fun `should reject leading byte order mark`() {

        assertInvalid("\uFEFF{}")
    }

    @Test
    fun `should accept byte order mark inside string`() {

        assertNull(
            ResponseJsonObjectValidator.validate(
                "{\"value\":\"\uFEFF\"}"
            )
        )
    }

    // Byte limits

    @Test
    fun `should accept object at exact byte limit`() {

        val json = """{"value":"abc"}"""

        assertNull(
            ResponseJsonObjectValidator.validate(
                json = json,
                maxBytes = json.toByteArray(
                    Charsets.UTF_8
                ).size
            )
        )
    }

    @Test
    fun `should reject object one byte above limit`() {

        val json = """{"value":"abc"}"""

        assertTooLarge(
            json = json,
            maxBytes = json.toByteArray(
                Charsets.UTF_8
            ).size - 1
        )
    }

    @Test
    fun `should count UTF8 bytes instead of UTF16 characters`() {

        val json = """{"value":"Температура😀"}"""

        val bytes = json.toByteArray(
            Charsets.UTF_8
        ).size

        assertTrue(bytes > json.length)

        assertNull(
            ResponseJsonObjectValidator.validate(
                json = json,
                maxBytes = bytes
            )
        )

        assertTooLarge(
            json = json,
            maxBytes = bytes - 1
        )
    }

    @Test
    fun `should include surrounding whitespace in byte budget`() {

        assertTooLarge(
            json = " {} ",
            maxBytes = 3
        )
    }

    @Test
    fun `should count original escape sequence bytes`() {

        val json = """{"value":"\u0041"}"""

        assertTooLarge(
            json = json,
            maxBytes = json.length - 1
        )
    }

    @Test
    fun `should accept maximum response object size`() {

        val maxBytes =
            ProtocolJsonFactory.MAX_RESPONSE_JSON_BYTES

        val prefix = "{\"value\":\""
        val suffix = "\"}"

        val json = prefix +
                "a".repeat(
                    maxBytes - prefix.length - suffix.length
                ) +
                suffix

        assertEquals(maxBytes, json.length)

        assertNull(
            ResponseJsonObjectValidator.validate(json)
        )
    }

    @Test
    fun `should reject object above maximum response size`() {

        val json = "{}" + " ".repeat(
            ProtocolJsonFactory.MAX_RESPONSE_JSON_BYTES
        )

        assertTooLarge(
            json = json,
            maxBytes =
                ProtocolJsonFactory.MAX_RESPONSE_JSON_BYTES
        )
    }

    // Structural limits

    @Test
    fun `should accept maximum JSON nesting depth`() {

        assertNull(
            ResponseJsonObjectValidator.validate(
                nestedObject(
                    ProtocolLimits.MAX_JSON_DEPTH
                )
            )
        )
    }

    @Test
    fun `should reject excessive JSON nesting depth`() {

        assertEquals(
            ResponseEncodeError.RESPONSE_LIMIT_EXCEEDED,
            ResponseJsonObjectValidator.validate(
                nestedObject(
                    ProtocolLimits.MAX_JSON_DEPTH + 1
                )
            )
        )
    }

    @Test
    fun `should not apply input array length limit`() {

        val values = List(
            ProtocolLimits.MAX_PAYLOAD_ARRAY_LENGTH + 1
        ) { "0" }.joinToString(",")

        assertNull(
            ResponseJsonObjectValidator.validate(
                """{"values":[$values]}"""
            )
        )
    }

    @Test
    fun `should not apply input string length limit`() {

        val value = "a".repeat(
            ProtocolLimits.MAX_PAYLOAD_STRING_LENGTH + 1
        )

        assertNull(
            ResponseJsonObjectValidator.validate(
                """{"value":"$value"}"""
            )
        )
    }

    @Test
    fun `should not apply input field name length limit`() {

        val name = "a".repeat(
            ProtocolLimits.MAX_PAYLOAD_FIELD_NAME_LENGTH + 1
        )

        assertNull(
            ResponseJsonObjectValidator.validate(
                """{"$name":42}"""
            )
        )
    }

    @Test
    fun `should not apply input number length limit`() {

        val number = "1".repeat(
            ProtocolLimits.MAX_NUMBER_LENGTH + 1
        )

        assertNull(
            ResponseJsonObjectValidator.validate(
                """{"value":$number}"""
            )
        )
    }

    // Configuration

    @Test
    fun `should reject zero byte limit`() {

        assertFailsWith<IllegalArgumentException> {

            ResponseJsonObjectValidator.validate(
                json = "{}",
                maxBytes = 0
            )
        }
    }

    @Test
    fun `should reject negative byte limit`() {

        assertFailsWith<IllegalArgumentException> {

            ResponseJsonObjectValidator.validate(
                json = "{}",
                maxBytes = -1
            )
        }
    }

    @Test
    fun `should reject unsupported byte limit`() {

        assertFailsWith<IllegalArgumentException> {

            ResponseJsonObjectValidator.validate(
                json = "{}",
                maxBytes =
                    ProtocolJsonFactory.MAX_RESPONSE_JSON_BYTES + 1
            )
        }
    }

    // Interruption

    @Test
    fun `should propagate interruption and preserve flag`() {

        val thread = Thread.currentThread()

        try {

            thread.interrupt()

            assertFailsWith<InterruptedException> {

                ResponseJsonObjectValidator.validate("{}")
            }

            assertTrue(thread.isInterrupted)

        } finally {

            Thread.interrupted()
        }
    }

    @Test
    fun `should remain usable after interruption`() {

        try {

            Thread.currentThread().interrupt()

            assertFailsWith<InterruptedException> {

                ResponseJsonObjectValidator.validate("{}")
            }

        } finally {

            Thread.interrupted()
        }

        assertNull(
            ResponseJsonObjectValidator.validate("{}")
        )
    }

    // Reuse and concurrency

    @Test
    fun `should remain usable after validation failure`() {

        assertInvalid("""{"value":}""")

        assertNull(
            ResponseJsonObjectValidator.validate("{}")
        )
    }

    @Test
    fun `should support deterministic repeated validation`() {

        repeat(128) {

            assertNull(
                ResponseJsonObjectValidator.validate(
                    """{"value":42}"""
                )
            )

            assertInvalid(
                """{"value":1,"value":2}"""
            )
        }
    }

    @Test
    fun `should support concurrent validation`() {

        val executor = Executors.newFixedThreadPool(8)

        try {

            val tasks = (0 until 256).map { index ->

                Callable {

                    when (index % 4) {

                        0 -> assertNull(
                            ResponseJsonObjectValidator.validate(
                                """{"value":$index}"""
                            )
                        )

                        1 -> assertInvalid(
                            """{"value":1,"value":2}"""
                        )

                        2 -> assertTooLarge(
                            json = "{}",
                            maxBytes = 1
                        )

                        else -> assertInvalid(
                            """{},"injected":true"""
                        )
                    }
                }
            }

            val futures = executor.invokeAll(
                tasks,
                10,
                TimeUnit.SECONDS
            )

            futures.forEach { future ->

                assertTrue(!future.isCancelled)

                future.get()
            }

        } finally {

            executor.shutdownNow()

            assertTrue(
                executor.awaitTermination(
                    5,
                    TimeUnit.SECONDS
                )
            )
        }
    }

    // Helpers

    private fun assertInvalid(json: String) {

        assertEquals(
            ResponseEncodeError.INVALID_RESPONSE,
            ResponseJsonObjectValidator.validate(json)
        )
    }

    private fun assertTooLarge(
        json: String,
        maxBytes: Int
    ) {

        assertEquals(
            ResponseEncodeError.RESPONSE_TOO_LARGE,
            ResponseJsonObjectValidator.validate(
                json = json,
                maxBytes = maxBytes
            )
        )
    }

    private fun nestedObject(depth: Int): String {

        require(depth >= 1)

        return "{\"nested\":".repeat(depth - 1) +
                "{}" +
                "}".repeat(depth - 1)
    }
}
