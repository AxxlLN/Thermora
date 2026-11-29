package com.thermora.cli.schema

import com.thermora.application.ports.snapshot.SnapshotSchema
import com.thermora.cli.binding.DefaultModelBindings
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull

class SchemaResourceLoaderTest {

    companion object {

        private const val SCHEMA_ID =
            "thermora.sealed-housing.legacy.input"

        private const val SCHEMA_URN =
            "urn:thermora.sealed-housing.legacy.input:1"

        private const val DRAFT =
            "https://json-schema.org/draft/2020-12/schema"

        private const val RESOURCE_PATH =
            "model-v1/SealedHousingLegacyInput.schema.json"

        private val SCHEMA = SnapshotSchema(
            id = SCHEMA_ID,
            version = 1
        )
    }

    // Real resources

    @Test
    fun `loads every registered runtime schema`() {

        val loader = SchemaResourceLoader()

        val schemas = DefaultModelBindings.create()
            .flatMap { binding ->

                listOf(
                    binding.inputSchema,
                    binding.outputSchema
                )
            }

        assertEquals(12, schemas.size)

        for (schema in schemas) {

            val result = assertIs<SchemaLoadResult.Success>(
                loader.load(schema),
                schema.id
            )

            val path = assertNotNull(
                SchemaResourceCatalog.find(schema)
            )

            val expected = assertNotNull(
                ClasspathSchemaResourceSource.open(path)
            ).use {
                it.readBytes().toString(Charsets.UTF_8)
            }

            assertEquals(
                expected,
                result.json,
                schema.id
            )
        }
    }

    @Test
    fun `preserves original resource text`() {

        val json = validJson(
            extraFields = ""","minimum":1.2300e+02"""
        )

        val result = assertIs<SchemaLoadResult.Success>(
            loaderFor(json).load(SCHEMA)
        )

        assertEquals(json, result.json)
    }

    @Test
    fun `preserves a numeric keyword followed by an empty array`() {
        val json = validJson(
            extraFields = ""","minimum":1.2300e+02,"examples":[]"""
        )

        val result = assertIs<SchemaLoadResult.Success>(loaderFor(json).load(SCHEMA))
        assertEquals(json, result.json)
    }

    @Test
    fun `rejects a stray quote between a numeric keyword and the next field`() {
        val json = validJson(
            extraFields = ""","minimum":1.2300e+02","examples":[]"""
        )

        assertFailure(SchemaLoadError.INVALID_SCHEMA_JSON, loaderFor(json).load(SCHEMA))
    }

    @Test
    fun `validates nested array elements and resumes at the next root field`() {
        val json = validJson(
            extraFields = ""","examples":[[true,null],{"value":"Температура 🌡️"},-0.0],"minimum":1.2300e+02"""
        )
        val result = assertIs<SchemaLoadResult.Success>(loaderFor(json).load(SCHEMA))
        assertEquals(json, result.json)

        val invalid = listOf(
            json.replace("Температура 🌡️", """\uD800"""),
            json.replace("},-0.0", ""","value":"duplicate"},-0.0"""),
            json + "{}"
        )
        for (resource in invalid) {
            assertFailure(SchemaLoadError.INVALID_SCHEMA_JSON, loaderFor(resource).load(SCHEMA))
        }
    }

    @Test
    fun `passes exact registered path to resource source`() {

        val paths = mutableListOf<String>()

        val loader = SchemaResourceLoader(
            source = SchemaResourceSource { path ->

                paths.add(path)

                ByteArrayInputStream(
                    validJson().toByteArray(Charsets.UTF_8)
                )
            }
        )

        assertIs<SchemaLoadResult.Success>(
            loader.load(SCHEMA)
        )

        assertEquals(
            listOf(RESOURCE_PATH),
            paths
        )
    }

    // Catalog resolution

    @Test
    fun `does not open resource for unknown schema`() {

        var calls = 0

        val loader = SchemaResourceLoader(
            source = SchemaResourceSource {

                calls++

                error("Resource source must not be called")
            }
        )

        assertFailure(
            SchemaLoadError.SCHEMA_NOT_REGISTERED,
            loader.load(
                SnapshotSchema(
                    id = "thermora.unknown.input",
                    version = 1
                )
            )
        )

        assertEquals(0, calls)
    }

    @Test
    fun `does not open resource for unsupported version`() {

        val loader = SchemaResourceLoader(
            source = SchemaResourceSource {
                error("Resource source must not be called")
            }
        )

        assertFailure(
            SchemaLoadError.SCHEMA_NOT_REGISTERED,
            loader.load(
                SnapshotSchema(
                    id = SCHEMA_ID,
                    version = 2
                )
            )
        )
    }

    @Test
    fun `does not open resource for path traversal identifier`() {

        val loader = SchemaResourceLoader(
            source = SchemaResourceSource {
                error("Resource source must not be called")
            }
        )

        assertFailure(
            SchemaLoadError.SCHEMA_NOT_REGISTERED,
            loader.load(
                SnapshotSchema(
                    id = "../../secret.json",
                    version = 1
                )
            )
        )
    }

    @Test
    fun `returns failure for missing resource`() {

        val loader = SchemaResourceLoader(
            source = SchemaResourceSource { null }
        )

        assertFailure(
            SchemaLoadError.RESOURCE_NOT_FOUND,
            loader.load(SCHEMA)
        )
    }

    // Resource limits

    @Test
    fun `accepts resource at exact byte limit`() {

        val json = validJson()

        val bytes = json.toByteArray(Charsets.UTF_8)

        val result = assertIs<SchemaLoadResult.Success>(
            loaderFor(
                bytes = bytes,
                maxBytes = bytes.size
            ).load(SCHEMA)
        )

        assertEquals(json, result.json)
    }

    @Test
    fun `rejects resource exceeding limit by one byte`() {

        val bytes = validJson()
            .toByteArray(Charsets.UTF_8)

        assertFailure(
            SchemaLoadError.RESOURCE_TOO_LARGE,
            loaderFor(
                bytes = bytes,
                maxBytes = bytes.size - 1
            ).load(SCHEMA)
        )
    }

    @Test
    fun `resource limit counts UTF8 bytes instead of characters`() {

        val json = validJson(
            extraFields = ""","description":"Температура 🌡️""""
        )

        val bytes = json.toByteArray(Charsets.UTF_8)

        assertIs<SchemaLoadResult.Success>(
            loaderFor(
                bytes = bytes,
                maxBytes = bytes.size
            ).load(SCHEMA)
        )

        assertFailure(
            SchemaLoadError.RESOURCE_TOO_LARGE,
            loaderFor(
                bytes = bytes,
                maxBytes = json.length
            ).load(SCHEMA)
        )
    }

    @Test
    fun `accepts resource at maximum supported size`() {

        val json = validJson()

        val padded = json.padEnd(
            SchemaResourceLoader.MAX_RESOURCE_BYTES,
            ' '
        )

        val result = assertIs<SchemaLoadResult.Success>(
            loaderFor(padded).load(SCHEMA)
        )

        assertEquals(padded, result.json)
    }

    @Test
    fun `rejects resource exceeding maximum supported size`() {

        val json = validJson().padEnd(
            SchemaResourceLoader.MAX_RESOURCE_BYTES + 1,
            ' '
        )

        assertFailure(
            SchemaLoadError.RESOURCE_TOO_LARGE,
            loaderFor(json).load(SCHEMA)
        )
    }

    @Test
    fun `rejects invalid resource byte limits`() {

        val invalidLimits = listOf(
            Int.MIN_VALUE,
            -1,
            0,
            SchemaResourceLoader.MAX_RESOURCE_BYTES + 1,
            Int.MAX_VALUE
        )

        for (limit in invalidLimits) {

            assertFailsWith<IllegalArgumentException> {

                SchemaResourceLoader(
                    maxResourceBytes = limit
                )
            }
        }
    }

    // Encoding

    @Test
    fun `rejects invalid UTF8 resource`() {

        val bytes = byteArrayOf(
            0xC3.toByte(),
            0x28.toByte()
        )

        assertFailure(
            SchemaLoadError.INVALID_RESOURCE_ENCODING,
            loaderFor(bytes).load(SCHEMA)
        )
    }

    @Test
    fun `rejects UTF8 byte order mark`() {

        val bytes = byteArrayOf(
            0xEF.toByte(),
            0xBB.toByte(),
            0xBF.toByte()
        ) + validJson().toByteArray(Charsets.UTF_8)

        assertFailure(
            SchemaLoadError.INVALID_RESOURCE_ENCODING,
            loaderFor(bytes).load(SCHEMA)
        )
    }

    @Test
    fun `accepts valid Unicode schema content`() {

        val json = validJson(
            extraFields =
                ""","description":"Температура 温度 🌡️""""
        )

        val result = assertIs<SchemaLoadResult.Success>(
            loaderFor(json).load(SCHEMA)
        )

        assertEquals(json, result.json)
    }

    @Test
    fun `rejects unpaired high surrogate in string`() {

        val json = validJson(
            extraFields =
                ""","description":"\uD800""""
        )

        assertFailure(
            SchemaLoadError.INVALID_SCHEMA_JSON,
            loaderFor(json).load(SCHEMA)
        )
    }

    @Test
    fun `rejects unpaired low surrogate in string`() {

        val json = validJson(
            extraFields =
                ""","description":"\uDC00""""
        )

        assertFailure(
            SchemaLoadError.INVALID_SCHEMA_JSON,
            loaderFor(json).load(SCHEMA)
        )
    }

    @Test
    fun `rejects unpaired surrogate in field name`() {

        val json = validJson(
            extraFields =
                ""","\uD800":true"""
        )

        assertFailure(
            SchemaLoadError.INVALID_SCHEMA_JSON,
            loaderFor(json).load(SCHEMA)
        )
    }

    @Test
    fun `accepts escaped Unicode surrogate pair`() {

        val json = validJson(
            extraFields =
                ""","description":"\uD83D\uDE00""""
        )

        val result = assertIs<SchemaLoadResult.Success>(
            loaderFor(json).load(SCHEMA)
        )

        assertEquals(json, result.json)
    }

    // JSON structure

    @Test
    fun `rejects empty and whitespace only resources`() {

        val resources = listOf(
            "",
            " ",
            "\t",
            "\r\n",
            " \t\r\n "
        )

        for (json in resources) {

            assertFailure(
                SchemaLoadError.INVALID_SCHEMA_JSON,
                loaderFor(json).load(SCHEMA)
            )
        }
    }

    @Test
    fun `rejects non object root values`() {

        val resources = listOf(
            "[]",
            "[{}]",
            "null",
            "true",
            "false",
            "123",
            "\"schema\""
        )

        for (json in resources) {

            assertFailure(
                SchemaLoadError.INVALID_SCHEMA_JSON,
                loaderFor(json).load(SCHEMA)
            )
        }
    }

    @Test
    fun `rejects malformed JSON documents`() {

        val resources = listOf(
            "{",
            """{"name":""",
            """{"name":}""",
            """{"name":"value",}""",
            """{"name":NaN}""",
            """{"name":Infinity}""",
            """{'name':'value'}""",
            """{name:"value"}"""
        )

        for (json in resources) {

            assertFailure(
                SchemaLoadError.INVALID_SCHEMA_JSON,
                loaderFor(json).load(SCHEMA)
            )
        }
    }

    @Test
    fun `rejects trailing JSON values`() {

        val suffixes = listOf(
            " {}",
            " []",
            " null",
            " true",
            " 123",
            " \"extra\""
        )

        for (suffix in suffixes) {

            assertFailure(
                SchemaLoadError.INVALID_SCHEMA_JSON,
                loaderFor(
                    validJson() + suffix
                ).load(SCHEMA)
            )
        }
    }

    @Test
    fun `rejects trailing non JSON content`() {

        assertFailure(
            SchemaLoadError.INVALID_SCHEMA_JSON,
            loaderFor(
                validJson() + " unexpected"
            ).load(SCHEMA)
        )
    }

    @Test
    fun `accepts surrounding JSON whitespace`() {

        val json = " \t\r\n" + validJson() + "\r\n\t "

        val result = assertIs<SchemaLoadResult.Success>(
            loaderFor(json).load(SCHEMA)
        )

        assertEquals(json, result.json)
    }

    @Test
    fun `rejects duplicate root fields`() {

        val json = validJson(
            extraFields =
                ""","${'$'}id":"$SCHEMA_URN""""
        )

        assertFailure(
            SchemaLoadError.INVALID_SCHEMA_JSON,
            loaderFor(json).load(SCHEMA)
        )
    }

    @Test
    fun `rejects duplicate nested fields`() {

        val json = validJson(
            extraFields =
                ""","properties":{"value":1,"value":2}"""
        )

        assertFailure(
            SchemaLoadError.INVALID_SCHEMA_JSON,
            loaderFor(json).load(SCHEMA)
        )
    }

    @Test
    fun `rejects escaped duplicate field names`() {

        val json = validJson(
            extraFields =
                ""","${'$'}\u0069d":"$SCHEMA_URN""""
        )

        assertFailure(
            SchemaLoadError.INVALID_SCHEMA_JSON,
            loaderFor(json).load(SCHEMA)
        )
    }

    @Test
    fun `rejects excessive JSON nesting depth`() {

        val nested =
            "[".repeat(50) +
                    "0" +
                    "]".repeat(50)

        val json = validJson(
            extraFields = ""","nested":$nested"""
        )

        assertFailure(
            SchemaLoadError.INVALID_SCHEMA_JSON,
            loaderFor(json).load(SCHEMA)
        )
    }

    // Schema identity

    @Test
    fun `rejects missing schema identifier`() {

        val json =
            """{"${'$'}schema":"$DRAFT"}"""

        assertFailure(
            SchemaLoadError.SCHEMA_ID_MISMATCH,
            loaderFor(json).load(SCHEMA)
        )
    }

    @Test
    fun `rejects incorrect schema identifier`() {

        val json = validJson(
            id = "urn:thermora.unknown.input:1"
        )

        assertFailure(
            SchemaLoadError.SCHEMA_ID_MISMATCH,
            loaderFor(json).load(SCHEMA)
        )
    }

    @Test
    fun `rejects incorrect schema version in resource`() {

        val json = validJson(
            id = "urn:$SCHEMA_ID:2"
        )

        assertFailure(
            SchemaLoadError.SCHEMA_ID_MISMATCH,
            loaderFor(json).load(SCHEMA)
        )
    }

    @Test
    fun `rejects output schema substituted for input schema`() {

        val json = validJson(
            id =
                "urn:thermora.sealed-housing.legacy.output:1"
        )

        assertFailure(
            SchemaLoadError.SCHEMA_ID_MISMATCH,
            loaderFor(json).load(SCHEMA)
        )
    }

    @Test
    fun `rejects non string schema identifiers`() {

        val values = listOf(
            "null",
            "true",
            "123",
            "{}",
            "[]"
        )

        for (value in values) {

            val json =
                """{"${'$'}schema":"$DRAFT","${'$'}id":$value}"""

            assertFailure(
                SchemaLoadError.SCHEMA_ID_MISMATCH,
                loaderFor(json).load(SCHEMA)
            )
        }
    }

    @Test
    fun `does not normalize schema identifier`() {

        val identifiers = listOf(
            SCHEMA_URN.uppercase(),
            " $SCHEMA_URN",
            "$SCHEMA_URN ",
            "$SCHEMA_URN/"
        )

        for (identifier in identifiers) {

            assertFailure(
                SchemaLoadError.SCHEMA_ID_MISMATCH,
                loaderFor(
                    validJson(id = identifier)
                ).load(SCHEMA)
            )
        }
    }

    // Schema draft

    @Test
    fun `rejects missing schema draft`() {

        val json =
            """{"${'$'}id":"$SCHEMA_URN"}"""

        assertFailure(
            SchemaLoadError.UNSUPPORTED_SCHEMA_DRAFT,
            loaderFor(json).load(SCHEMA)
        )
    }

    @Test
    fun `rejects unsupported schema draft`() {

        val drafts = listOf(
            "http://json-schema.org/draft-07/schema#",
            "https://json-schema.org/draft/2019-09/schema",
            "https://example.com/schema",
            ""
        )

        for (draft in drafts) {

            assertFailure(
                SchemaLoadError.UNSUPPORTED_SCHEMA_DRAFT,
                loaderFor(
                    validJson(draft = draft)
                ).load(SCHEMA)
            )
        }
    }

    @Test
    fun `rejects non string schema drafts`() {

        val values = listOf(
            "null",
            "true",
            "123",
            "{}",
            "[]"
        )

        for (value in values) {

            val json =
                """{"${'$'}id":"$SCHEMA_URN","${'$'}schema":$value}"""

            assertFailure(
                SchemaLoadError.UNSUPPORTED_SCHEMA_DRAFT,
                loaderFor(json).load(SCHEMA)
            )
        }
    }

    @Test
    fun `accepts metadata in arbitrary field order`() {

        val json =
            """{"${'$'}id":"$SCHEMA_URN","type":"object","${'$'}schema":"$DRAFT"}"""

        assertIs<SchemaLoadResult.Success>(
            loaderFor(json).load(SCHEMA)
        )
    }

    // Error precedence

    @Test
    fun `resource size takes precedence over invalid encoding`() {

        val bytes = byteArrayOf(
            0xC3.toByte(),
            0x28.toByte()
        )

        assertFailure(
            SchemaLoadError.RESOURCE_TOO_LARGE,
            loaderFor(
                bytes = bytes,
                maxBytes = 1
            ).load(SCHEMA)
        )
    }

    @Test
    fun `invalid JSON takes precedence over schema identity`() {

        val json = validJson(
            id = "urn:incorrect:1"
        ) + " {}"

        assertFailure(
            SchemaLoadError.INVALID_SCHEMA_JSON,
            loaderFor(json).load(SCHEMA)
        )
    }

    @Test
    fun `schema identity takes precedence over unsupported draft`() {

        val json = validJson(
            id = "urn:incorrect:1",
            draft = "unsupported"
        )

        assertFailure(
            SchemaLoadError.SCHEMA_ID_MISMATCH,
            loaderFor(json).load(SCHEMA)
        )
    }

    // Test helpers

    private fun validJson(
        id: String = SCHEMA_URN,
        draft: String = DRAFT,
        extraFields: String = ""
    ): String =
        """{"${'$'}schema":"$draft","${'$'}id":"$id","type":"object"$extraFields}"""

    private fun loaderFor(
        json: String,
        maxBytes: Int =
            SchemaResourceLoader.MAX_RESOURCE_BYTES
    ): SchemaResourceLoader =
        loaderFor(
            bytes = json.toByteArray(Charsets.UTF_8),
            maxBytes = maxBytes
        )

    private fun loaderFor(
        bytes: ByteArray,
        maxBytes: Int =
            SchemaResourceLoader.MAX_RESOURCE_BYTES
    ): SchemaResourceLoader =
        SchemaResourceLoader(
            source = SchemaResourceSource {

                ByteArrayInputStream(bytes)
            },
            maxResourceBytes = maxBytes
        )

    private fun assertFailure(
        expected: SchemaLoadError,
        actual: SchemaLoadResult
    ) {

        val failure =
            assertIs<SchemaLoadResult.Failure>(actual)

        assertEquals(
            expected,
            failure.error
        )
    }
}