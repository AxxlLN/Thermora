package com.thermora.cli.protocol.request

import com.thermora.cli.protocol.error.ProtocolErrorCode
import com.thermora.cli.protocol.error.ProtocolErrorCode.*
import com.thermora.cli.protocol.error.ProtocolErrorStage
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class StrictJsonRequestDecoderTest {
    private val decoder = StrictJsonRequestDecoder()

    @Test
    fun `rejects EOF before the root token`() {
        for (json in listOf("", " \t\r\n")) {
            val result = failure(json, INVALID_JSON, id = null)
            assertEquals("Invalid request JSON", result.error.message)
        }
    }

    @Test
    fun `reads the minimal envelope and preserves unnormalized strings`() {
        assertEquals(RequestEnvelope(1, "Req-1", "model", "v1", RequestInput("schema", 1, "{}")), success())
        val json = request(
            root = mapOf("modelVersion" to "\" v1 😀 \""),
            input = mapOf("schemaId" to "\" custom.schema \u00e9 \"")
        ).replace("\"requestId\"", "\"reque\\u0073tId\"")
        val envelope = success(" \r\n$json\t ")
        assertEquals("Req-1", envelope.requestId)
        assertEquals(" v1 😀 ", envelope.modelVersion)
        assertEquals(" custom.schema é ", envelope.input.schemaId)
    }

    @Test
    fun `validates all required root fields and input fields`() {
        for (name in listOf("protocolVersion", "requestId", "modelId", "modelVersion", "input")) {
            for (value in listOf(null, "null", "false", "[]")) {
                failure(request(root = mapOf(name to value)), INVALID_REQUEST, if (name == "requestId") null else "Req-1")
            }
        }
        for (name in listOf("schemaId", "schemaVersion", "payload")) {
            for (value in listOf(null, "null", "true", "[]")) {
                failure(request(input = mapOf(name to value)), INVALID_REQUEST)
            }
        }
        failure(request(root = mapOf("input" to """{"requestId":"Nested"}""")), INVALID_REQUEST)
        failure(request(root = mapOf("unknown" to """{"a":[true,null,4]}""")), INVALID_REQUEST)
        failure(request(input = mapOf("unknown" to """{"a":[true,null,4]}""")), INVALID_REQUEST)
        failure("""[{"requestId":"Nested"}]""", INVALID_REQUEST, null)
        failure("true", INVALID_REQUEST, null)
    }

    @Test
    fun `validates protocol version as a lexical Int32 and schema version as positive Int32`() {
        for (number in listOf("-2147483648", "2147483647", "0", "-0", "-1", "2")) {
            failure(request(root = mapOf("protocolVersion" to number)), UNSUPPORTED_PROTOCOL_VERSION)
        }
        for (number in listOf("2147483648", "-2147483649", "1.0", "1e0", "\"1\"", "true", "null", "9".repeat(8000))) {
            failure(request(root = mapOf("protocolVersion" to number)), INVALID_REQUEST)
            failure(request(input = mapOf("schemaVersion" to number)), INVALID_REQUEST)
        }
        for (number in listOf("-2147483648", "0", "-0", "-1")) {
            failure(request(input = mapOf("schemaVersion" to number)), INVALID_REQUEST)
        }
        for (number in listOf(1, 2, Int.MAX_VALUE)) {
            assertEquals(number, success(request(input = mapOf("schemaVersion" to number.toString()))).input.schemaVersion)
        }
    }

    @Test
    fun `validates ASCII ID lengths and character sets`() {
        for (length in listOf(1, 127, 128)) {
            val id = "a".repeat(length)
            assertEquals(id, success(request(root = mapOf("requestId" to "\"$id\"", "modelId" to "\"$id\""))).modelId)
            assertEquals(id, success(request(root = mapOf("requestId" to "\"$id\""))).requestId)
        }
        for (id in listOf("", "a".repeat(129), "é", "a b", "a\\t", "a\\u0000", "a+b")) {
            failure(request(root = mapOf("requestId" to "\"$id\"")), INVALID_REQUEST_ID, null)
            failure(request(root = mapOf("modelId" to "\"$id\"")), INVALID_MODEL_ID)
        }
        for (id in listOf("_a", ".a", "-a", "Upper")) {
            assertEquals(id, success(request(root = mapOf("requestId" to "\"$id\""))).requestId)
            failure(request(root = mapOf("modelId" to "\"$id\"")), INVALID_MODEL_ID)
        }
        assertEquals("0a._-z", success(request(root = mapOf("modelId" to "\"0a._-z\""))).modelId)
    }

    @Test
    fun `measures version and schema strings in UTF16 and rejects Kotlin blank strings`() {
        for (value in listOf("\"\"", "\"   \"", "\"\\u2003\"")) {
            failure(request(root = mapOf("modelVersion" to value)), INVALID_REQUEST)
            failure(request(input = mapOf("schemaId" to value)), INVALID_REQUEST)
        }
        val modelVersion = "😀".repeat(64)
        val schemaId = "😀".repeat(128)
        assertEquals(modelVersion, success(request(root = mapOf("modelVersion" to "\"$modelVersion\""))).modelVersion)
        assertEquals(schemaId, success(request(input = mapOf("schemaId" to "\"$schemaId\""))).input.schemaId)
        failure(request(root = mapOf("modelVersion" to "\"${modelVersion}a\"")), INVALID_REQUEST)
        failure(request(input = mapOf("schemaId" to "\"${schemaId}a\"")), INVALID_REQUEST)
    }

    @Test
    fun `rejects nonstandard syntax in every subtree`() {
        val invalid = listOf(
            """{"x":}""", """{"x":[1}""", """{"x":[1,]}""", """{"x":1,}""",
            """{/* comment */"x":1}""", """{#comment
                "x":1}""", """{'x':1}""", """{x:1}""", """{"x":NaN}""",
            """{"x":Infinity}""", """{"x":-Infinity}""", """{"x":01}""", """{"x":+1}""",
            """{"x":1.}""", """{"x":.1}""", """{"x":1e+}""", """{"x":"\x"}"""
        )
        for (fragment in invalid) {
            failure(request(payload = fragment), INVALID_JSON, null)
            failure(request(root = mapOf("unknown" to fragment)), INVALID_JSON, null)
            failure(request(root = mapOf("modelId" to fragment)), INVALID_JSON, null)
        }
        for (truncated in listOf("{", "[[1", request().dropLast(1), """{"a":"unterminated""")) {
            failure(truncated, INVALID_JSON, null)
        }
        for (trailing in listOf(" {}", " true", " [", " junk")) {
            failure(request() + trailing, INVALID_JSON, null)
        }
    }

    @Test
    fun `rejects decoded duplicate names in all objects`() {
        val cases = listOf(
            request().dropLast(1) + ""","requestId":"Second"}""",
            request().replace("\"schemaVersion\":1", "\"schemaVersion\":1,\"schema\\u0056ersion\":2"),
            request(payload = """{"nested":[{"x":1,"\u0078":2}]}"""),
            request(root = mapOf("unknown" to """{"x":1,"x":2}""")),
            request(root = mapOf("unknown" to """{"😀":1,"\uD83D\uDE00":2}"""))
        )
        for (json in cases) failure(json, INVALID_JSON, null)
    }

    @Test
    fun `validates escaped Unicode in names and values even in rejected and unknown fields`() {
        val valid = """{"\uD83D\uDE00":["😀","\uD83D\uDE00"],"é":true}"""
        assertEquals(valid, success(request(valid)).input.payload)
        for (escaped in listOf("\\uD800", "\\uDC00", "\\uDC00\\uD800", "\\uD800x", "\\uD800\\uD801")) {
            failure(request(payload = "{\"$escaped\":1}"), INVALID_JSON, null)
            failure(request(payload = "{\"x\":[\"$escaped\"]}"), INVALID_JSON, null)
            failure(request(root = mapOf("unknown" to "[{\"$escaped\":0}]")), INVALID_JSON, null)
            failure(request(root = mapOf("requestId" to "{\"x\":\"$escaped\"}")), INVALID_JSON, null)
        }
        failure(request(payload = """{"x":"\uD83D😀"}"""), INVALID_JSON, null)
    }

    @Test
    fun `preserves the exact payload across field permutations and parser buffers`() {
        val payload = """{ "😀" : [ -0, -0.0, 4.9e-324, 1e999, 1e-999, 1.20E+03, "\uD83D\uDE00",
            {"\u0061":["é",{}]}  ]   }"""
        for (padding in listOf(0, 3998, 12000)) {
            for (index in 0..2) {
                val fields = mutableListOf("\"schemaId\":\"schema\"", "\"schemaVersion\":1")
                fields.add(index, "\"payload\":\r\n $payload \t")
                val json = request(root = mapOf(
                    "modelVersion" to "\"😀\"",
                    "input" to fields.joinToString(",", "{", "}")
                ), reverse = index % 2 == 0)
                assertEquals(payload, success(" ".repeat(padding) + json).input.payload)
            }
        }
    }

    @Test
    fun `preserves the exact payload across a Jackson StringReader buffer refill`() {
        val payload = "{\r\n\t" +
            """"🌒" : [ -0, -0.0, 4.9e-324, 1E999, 1e-999, 1.00e+03, "\u0061\uD83d\udE80", "🚀",
            {"\u0000":[[],{},false,null]} ], "n\u0061me" : {"a":0}""" +
            "\r\n}"
        val readerBufferLength = 4_000
        val stringCopyLimit = 32_768
        val task = FutureTask<Unit> {
            for (index in 0..2) {
                val fields = mutableListOf("\"schemaId\":\"Schema🚀\"", "\"schemaVersion\":77")
                fields.add(index, "\"payload\": \r\n\t$payload \t ")
                val envelope = request(root = mapOf(
                    "modelVersion" to "\"🚀 version\"",
                    "input" to fields.joinToString(",", "{", "}")
                ))
                val payloadStart = envelope.indexOf(payload)
                val padding = " ".repeat(readerBufferLength - 1 - payloadStart)
                val json = padding + envelope + " ".repeat(stringCopyLimit)

                assertTrue(json.length > stringCopyLimit)
                assertEquals('{', json[readerBufferLength - 1])
                assertEquals(payload, success(json).input.payload, "payload at input field index $index")
            }
        }
        // A fresh thread gets the default Jackson token buffer of 4000 UTF-16 units.
        Thread.ofVirtual().start(task)
        task.get(10, TimeUnit.SECONDS)
    }

    @Test
    fun `trusts only a complete valid root and a valid root request ID`() {
        for (reverse in listOf(false, true)) {
            failure(request(root = mapOf("modelId" to "\"!bad\""), reverse = reverse), INVALID_MODEL_ID)
            failure(request(root = mapOf("requestId" to "3"), reverse = reverse), INVALID_REQUEST, null)
            failure(request(root = mapOf("requestId" to "\"!\""), reverse = reverse), INVALID_REQUEST_ID, null)
            failure(request(root = mapOf("requestId" to null), payload = """{"requestId":"Nested"}""", reverse = reverse),
                INVALID_REQUEST, null)
            failure(request(payload = """{"x":"\uDC00"}""", reverse = reverse), INVALID_JSON, null)
            failure(request(reverse = reverse) + " {}", INVALID_JSON, null)
        }
        val error = failure(request(root = mapOf("SECRET" to "1")), INVALID_REQUEST)
        assertFalse(error.error.message.contains("SECRET"))
    }

    @Test
    fun `applies precedence 5 through 10 independently of field order`() {
        val largeArray = List(257) { "0" }.joinToString(",", "[", "]")
        for (reverse in listOf(false, true)) {
            failure(request(root = mapOf("modelId" to "null"), payload = """{"x":}""", reverse = reverse),
                INVALID_JSON, null)
            failure(request(root = mapOf("requestId" to "\"!\""), input = mapOf("schemaVersion" to null), reverse = reverse),
                INVALID_REQUEST, null)
            failure(request(root = mapOf("requestId" to "\"!\"", "protocolVersion" to "2"), reverse = reverse),
                INVALID_REQUEST_ID, null)
            failure(request(root = mapOf("modelId" to "\"!\"", "protocolVersion" to "2"), reverse = reverse),
                UNSUPPORTED_PROTOCOL_VERSION)
            failure(request("""{"a":$largeArray}""", root = mapOf("modelId" to "\"!\""), reverse = reverse),
                INVALID_MODEL_ID)
            failure(request("""{"a":$largeArray}""", input = mapOf("schemaVersion" to null), reverse = reverse),
                INVALID_REQUEST)
            failure(request(root = mapOf("protocolVersion" to "2"), payload = """{"x":1,"x":2}""", reverse = reverse),
                INVALID_JSON, null)
            failure(request(root = mapOf("requestId" to "\"!\"", "modelId" to "\"!\""), reverse = reverse),
                INVALID_REQUEST_ID, null)
            failure(request("""{"a":$largeArray,"z":"\uDC00"}""", reverse = reverse), INVALID_JSON, null)
        }
        val oversized = byteSizedPayload(1_048_577).dropLast(1) + ""","a":[] }"""
        failure(request(oversized), INVALID_JSON, null)
    }

    @Test
    fun `measures payload bytes including escaped spelling and excluding external space`() {
        for (size in listOf(1_048_575, 1_048_576, 1_048_577)) {
            val payload = byteSizedPayload(size)
            assertEquals(size, payload.encodeToByteArray().size)
            assertTrue(payload.length < size)
            if (size <= 1_048_576) assertEquals(payload, success(request(payload)).input.payload)
            else failure(request(payload), INVALID_INPUT_PAYLOAD)
        }
        // A wire-valid document at the 2 MiB budget must reach contextual classification.
        val json = request(payload = """{"x":1}""", root = mapOf("modelVersion" to "\"too long${"x".repeat(500)}\""))
        val padded = json + " ".repeat(2_097_152 - json.length)
        failure(padded, INVALID_REQUEST)
    }

    @Test
    fun `measures depth locally and globally with inclusive limits`() {
        for (localDepth in listOf(31, 32, 33, 37, 38, 39)) {
            val payload = """{"x":""" + "[".repeat(localDepth - 1) + "0" + "]".repeat(localDepth - 1) + "}"
            when {
                localDepth + 2 > 40 -> failure(request(payload), INVALID_JSON, null)
                localDepth > 32 -> failure(request(payload), INVALID_INPUT_PAYLOAD)
                else -> assertEquals(payload, success(request(payload)).input.payload)
            }
        }
        for (globalDepth in listOf(39, 40, 41)) {
            val unknown = "[".repeat(globalDepth - 1) + "0" + "]".repeat(globalDepth - 1)
            if (globalDepth <= 40) failure(request(root = mapOf("unknown" to unknown)), INVALID_REQUEST)
            else failure(request(root = mapOf("unknown" to unknown)), INVALID_JSON, null)
        }
    }

    @Test
    fun `measures each array and complete numeric lexemes including signs and exponent`() {
        for (count in listOf(255, 256, 257)) {
            val array = List(count) { "0" }.joinToString(",", "[", "]")
            assertPayloadLimit("""{"a":$array,"b":$array}""", count <= 256)
        }
        for (length in listOf(63, 64, 65, 8192)) {
            for (number in listOf("-" + "9".repeat(length - 1), "-1." + "2".repeat(length - 7) + "E-02")) {
                assertEquals(length, number.length)
                assertPayloadLimit("""{"num":$number}""", length <= 64)
            }
        }
    }

    @Test
    fun `measures decoded names and strings using UTF16 and allows large tokens globally`() {
        for (length in listOf(255, 256, 257, 51_000)) {
            val text = "😀".repeat(length / 2) + "a".repeat(length % 2)
            assertPayloadLimit("{\"$text\":true}", length <= 256)
            assertPayloadLimit("{\"x\":\"$text\"}", length <= 256)
        }
        val escaped = "\\u0061".repeat(256)
        assertPayloadLimit("{\"$escaped\":\"$escaped\"}", true)
        val global = request(root = mapOf("x".repeat(51_000) to "0"))
        failure(global, INVALID_REQUEST)
    }

    @Test
    fun `lets tokens at the transport budget reach contextual validation`() {
        val budget = 2_097_152
        for ((prefix, suffix) in listOf(
            "{\"x\":" to "}", "{\"x\":\"" to "\"}", "{\"" to "\":0}"
        )) {
            val available = budget - request(prefix + suffix).length
            val json = request(prefix + "7".repeat(available) + suffix)
            assertEquals(budget, json.length)
            failure(json, INVALID_INPUT_PAYLOAD)
        }
    }

    @Test
    fun `reuses one instance sequentially and concurrently without mixing requests`() {
        failure(request(root = mapOf("modelId" to "\"!\"")), INVALID_MODEL_ID)
        assertEquals("{}", success().input.payload)
        failure(request() + " false", INVALID_JSON, null)
        val executor = Executors.newFixedThreadPool(4)
        try {
            val jobs = (1..96).map { index ->
                Callable {
                    val id = "id-$index"
                    val payload = "{\"i\":$index,\"😀\":[-0,4.9e-324]}"
                    val json = request(payload, root = mapOf("requestId" to "\"$id\""), reverse = index % 2 == 0)
                    val envelope = success(json)
                    assertEquals(id, envelope.requestId)
                    assertEquals(payload, envelope.input.payload)
                    failure(json + " {}", INVALID_JSON, null)
                }
            }
            for (task in executor.invokeAll(jobs, 10, TimeUnit.SECONDS)) task.get()
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    private fun assertPayloadLimit(payload: String, valid: Boolean) {
        if (valid) assertEquals(payload, success(request(payload)).input.payload)
        else failure(request(payload), INVALID_INPUT_PAYLOAD)
    }

    private fun byteSizedPayload(size: Int): String {
        val prefix = """{"a":["😀","\u0061","é","中"],"space":0"""
        val bytes = prefix.encodeToByteArray().size + 1
        return prefix + " ".repeat(size - bytes) + "}"
    }

    private fun success(json: String = request()) = assertIs<RequestDecodeResult.Success>(decoder.decode(json)).request

    private fun failure(json: String, code: ProtocolErrorCode, id: String? = "Req-1"): RequestDecodeResult.Failure {
        val result = assertIs<RequestDecodeResult.Failure>(decoder.decode(json), "Expected $code")
        assertEquals(code, result.error.code)
        assertEquals(id, result.requestId)
        val stage = if (code == INVALID_INPUT_PAYLOAD) ProtocolErrorStage.INPUT else ProtocolErrorStage.PROTOCOL
        assertEquals(stage, result.error.stage)
        return result
    }

    private fun request(
        payload: String = "{}",
        root: Map<String, String?> = emptyMap(),
        input: Map<String, String?> = emptyMap(),
        reverse: Boolean = false
    ): String {
        val inputFields = linkedMapOf(
            "schemaId" to "\"schema\"", "schemaVersion" to "1", "payload" to "  $payload "
        ) + input
        val rootFields = linkedMapOf(
            "protocolVersion" to "1", "requestId" to "\"Req-1\"", "modelId" to "\"model\"",
            "modelVersion" to "\"v1\"", "input" to obj(inputFields, reverse)
        ) + root
        return obj(rootFields, reverse)
    }

    private fun obj(fields: Map<String, String?>, reverse: Boolean): String {
        val entries = fields.entries.toList().let { if (reverse) it.reversed() else it }
        return entries.mapNotNull { (name, value) -> value?.let { "\"$name\":$it" } }
            .joinToString(",", "{", "}")
    }
}
