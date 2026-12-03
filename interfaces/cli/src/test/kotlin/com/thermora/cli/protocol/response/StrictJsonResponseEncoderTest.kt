package com.thermora.cli.protocol.response

import com.thermora.cli.protocol.error.ProtocolError
import com.thermora.cli.protocol.error.ProtocolErrorCode
import com.thermora.cli.protocol.error.ProtocolErrorStage
import com.thermora.cli.protocol.json.ResponseEncodeError
import com.thermora.cli.protocol.json.ResponseEncodeError.*
import com.thermora.cli.transport.BoundedOutputWriter
import com.thermora.cli.transport.OutputWriteResult
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import java.io.ByteArrayOutputStream
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class StrictJsonResponseEncoderTest {
    private val encoder = StrictJsonResponseEncoder()

    @Test
    fun `writes exactly the success fields without a transport LF`() {
        assertEquals(successFixture("{}"), success())
        assertEquals(successFixture("{}", "\"Request-9._\""), success(requestId = "Request-9._"))
    }

    @Test
    fun `writes exactly the failure fields with stable stage and code`() {
        for ((id, encodedId) in listOf(null to "null", "Request-9._" to "\"Request-9._\"")) {
            assertEquals(
                errorFixture("""No \"such\" model\n🚀""", encodedId),
                json(errorResponse(id, "No \"such\" model\n🚀"))
            )
        }
    }

    @Test
    fun `validates the format and length of either response request ID`() {
        for (length in listOf(1, 127, 128)) {
            val id = "R".repeat(length)
            assertEquals(successFixture("{}", "\"$id\""), success(requestId = id))
            assertEquals(errorFixture("Unknown model", "\"$id\""), json(errorResponse(id)))
        }
        for (id in listOf("", "r".repeat(129), " R", "R ", "R\n", "a+b", "é", "🚀")) {
            failure(ResponseEnvelope.Success(id, "{}"), INVALID_RESPONSE)
            failure(errorResponse(id), INVALID_RESPONSE)
        }
    }

    @Test
    fun `compacts a structured data object and preserves numeric lexemes`() {
        val data = """
            {
              "text" : "line\n\t\u0061\uD83d\udE80",
              "nested" : [null, false, true, {}, [], {"𐐷": "x y"}],
              "numbers" : [-0, -0.0, 4.9e-324, 2.00E+003, 1E999, 1e-999]
            }
        """
        val compact = """{"text":"line\n\ta🚀","nested":[null,false,true,{},[],{"𐐷":"x y"}],""" +
            """"numbers":[-0,-0.0,4.9e-324,2.00E+003,1E999,1e-999]}"""
        assertEquals(successFixture(compact), success(data))
    }

    @Test
    fun `keeps schema objects and allows names that repeat only across different objects`() {
        val schema = """{"type":"object","properties":{"a":{"type":"string","pattern":"^\\d+$"},"b":{"type":"array","items":{"type":"string"}}}}"""
        assertEquals(successFixture(schema), success(schema))
    }

    @Test
    fun `rejects non-object or incomplete data and anything after the root object`() {
        for (data in listOf("", " \n\t", "[]", "0", "null", "true", "\"{}\"", "{", "{\"v\":[",
            "{\"v\":\"unterminated", "{} {}", "{}true", "{} trailing", "\uFEFF{}")) {
            failure(ResponseEnvelope.Success(null, data), INVALID_RESPONSE)
        }
    }

    @Test
    fun `rejects malformed JSON and permissive parser extensions inside data`() {
        for (data in listOf(
            """{"n":NaN}""", """{"n":Infinity}""", """{"n":-Infinity}""", """{"n":+1}""",
            """{"n":.5}""", """{"n":1.}""", """{"n":01}""", """{"n":1e+}""", """{"n":}""",
            """{n:0}""", """{'n':0}""", """{"n":0,}""", """{"a":[1,]}""", """{"a":[1,,2]}""",
            """{/* comment */ "n":0}""", "{//comment\n\"n\":0}", "{#comment\n\"n\":0}",
            """{"s":"\x"}""", """{"s":"\u123G"}""", "{\"s\":\"\u0000\"}"
        )) {
            failure(ResponseEnvelope.Success(null, data), INVALID_RESPONSE)
        }
    }

    @Test
    fun `rejects decoded duplicates throughout data`() {
        for (data in listOf(
            """{"x":1,"x":2}""",
            """{"a":[{"name":1,"n\u0061me":2}]}""",
            """{"a":{"🚀":1,"\uD83d\uDE80":2}}"""
        )) {
            failure(ResponseEnvelope.Success(null, data), INVALID_RESPONSE)
        }
    }

    @Test
    fun `validates Unicode scalar values in decoded data names and strings`() {
        val malformed = listOf("\\uD800", "\\uDC00", "\\uDC00\\uD800", "\\uD800\\uD801", "\uD800", "\uDC00")
        for (text in malformed) {
            failure(ResponseEnvelope.Success(null, "{\"$text\":1}"), INVALID_RESPONSE)
            failure(ResponseEnvelope.Success(null, "{\"a\":[{\"b\":\"$text\"}]}"), INVALID_RESPONSE)
        }
        val data = """{"\uD83D\uDE80":["🚀","\u0000","\uFFFE","\uFFFF"]}"""
        val firstNoncharacter = '\uFFFE'
        val secondNoncharacter = '\uFFFF'
        val compact = """{"🚀":["🚀","\u0000","$firstNoncharacter","$secondNoncharacter"]}"""
        assertEquals(successFixture(compact), success(data))
    }

    @Test
    fun `accepts mixed literal and escaped surrogate pairs in data names and values`() {
        val high = '\uD83D'
        val low = '\uDE80'
        for (pair in listOf("$high\\uDE80", "\\uD83D$low")) {
            val fixtures = listOf(
                """{"value":"$pair"}""" to """{"value":"🚀"}""",
                """{"$pair":0}""" to """{"🚀":0}"""
            )
            for ((data, decodedData) in fixtures) {
                assertTrue(!StandardCharsets.UTF_8.newEncoder().canEncode(data))
                val expected = successFixture(decodedData)
                val document = success(data)
                assertEquals(expected, document)
                assertContentEquals(utf8(expected), utf8(document))

                val output = ByteArrayOutputStream()
                val expectedBytes = utf8(expected + "\n")
                assertEquals(OutputWriteResult.Success(expectedBytes.size), BoundedOutputWriter().write(output, document))
                assertContentEquals(expectedBytes, output.toByteArray())
            }
        }
    }

    @Test
    fun `rejects unpaired decoded surrogates and duplicate names formed by mixed pairs`() {
        val high = '\uD83D'
        val low = '\uDE80'
        for (invalid in listOf("$high", "$low", "$low\\uD83D", "\\uDE80$high")) {
            failure(ResponseEnvelope.Success(null, """{"value":"$invalid"}"""), INVALID_RESPONSE)
            failure(ResponseEnvelope.Success(null, """{"$invalid":0}"""), INVALID_RESPONSE)
        }
        val duplicate = """{"$high\uDE80":0,"\uD83D$low":1}"""
        failure(ResponseEnvelope.Success(null, duplicate), INVALID_RESPONSE)
    }

    @Test
    fun `counts data containers together with the response envelope`() {
        fun data(arrayDepth: Int, end: String) =
            """{"nested":""" + "[".repeat(arrayDepth) + end + "]".repeat(arrayDepth) + "}"

        for (arrayDepth in listOf(37, 38, 39)) {
            for (fixture in listOf(data(arrayDepth, ""), data(arrayDepth, "0"))) {
                if (arrayDepth < 39) assertEquals(successFixture(fixture), success(fixture))
                else failure(ResponseEnvelope.Success(null, fixture), RESPONSE_LIMIT_EXCEEDED)
            }
        }
        failure(ResponseEnvelope.Success(null, data(38, "{}")), RESPONSE_LIMIT_EXCEEDED)
    }

    @Test
    fun `does not impose request payload limits on response data`() {
        val field = "n".repeat(600)
        val longText = "a".repeat(1_048_577)
        val array = List(300) { "0" }.joinToString(",", "[", "]")
        val number = "3".repeat(1_200)
        val data = """{"$field":"$longText","items":$array,"number":$number}"""
        assertEquals(successFixture(data), success(data))
    }

    @Test
    fun `measures serialized data after compaction and decoding escapes`() {
        assertEquals(successFixture("{}"), success(" ".repeat(2_097_152) + "{}\r\n\t"))
        val repeated = 360_000
        val escaped = """{"s":"""" + "\\u0061".repeat(repeated) + "\"}"
        val decoded = "a".repeat(repeated)
        assertTrue(escaped.length > 2_097_152)
        assertEquals(successFixture("""{"s":"$decoded"}"""), success(escaped))
    }

    @Test
    fun `rejects data tokens whose minimum encoding cannot fit the response budget`() {
        val tooLong = "7".repeat(2_200_000)
        for (data in listOf("""{"$tooLong":0}""", """{"s":"$tooLong"}""", """{"n":$tooLong}""")) {
            failure(ResponseEnvelope.Success(null, data), RESPONSE_TOO_LARGE)
        }
    }

    @Test
    fun `encodes all diagnostic severities and nullable fields in list order`() {
        val diagnostics = listOf(
            Diagnostic("I\"", "a\b", DiagnosticSeverity.INFO, null),
            Diagnostic("W", "", DiagnosticSeverity.WARNING, "", mapOf("z🚀" to "é", "a\n" to "\\中")),
            Diagnostic("E", "⚠", DiagnosticSeverity.ERROR, "🚀")
        )
        val expected = """[{"code":"I\"","message":"a\b","severity":"info","source":null,"details":{}},""" +
            """{"code":"W","message":"","severity":"warning","source":"","details":{"a\n":"\\中","z🚀":"é"}},""" +
            """{"code":"E","message":"⚠","severity":"error","source":"🚀","details":{}}]"""
        assertEquals(successFixture("{}", diagnostics = expected), success(diagnostics = diagnostics))
        assertEquals(errorFixture("Unknown model", diagnostics = expected), json(errorResponse(diagnostics = diagnostics)))
        val reorderedDetails = diagnostics[1].copy(details = mapOf("a\n" to "\\中", "z🚀" to "é"))
        assertEquals(
            successFixture("{}", diagnostics = expected),
            success(diagnostics = listOf(diagnostics[0], reorderedDetails, diagnostics[2]))
        )
    }

    @Test
    fun `validates Unicode in every generated text field`() {
        for (invalid in listOf("\uD800", "\uDC00", "\uDC00\uD800", "\uD800x")) {
            val valid = Diagnostic("D", "message", DiagnosticSeverity.WARNING)
            for (diagnostic in listOf(
                valid.copy(code = invalid),
                valid.copy(message = invalid),
                valid.copy(source = invalid),
                valid.copy(details = mapOf(invalid to "v")),
                valid.copy(details = mapOf("k" to invalid))
            )) {
                failure(ResponseEnvelope.Success(null, "{}", listOf(diagnostic)), INVALID_RESPONSE)
            }
            failure(errorResponse(message = invalid), INVALID_RESPONSE)
        }
    }

    @Test
    fun `rejects null and nonstring diagnostic detail entries from JVM callers`() {
        val invalidEntries = listOf("key" to null, null to "value", "key" to 42, 42 to "value")
        for (entry in invalidEntries) {
            @Suppress("UNCHECKED_CAST")
            val details = linkedMapOf<Any?, Any?>("ordinary" to "value", entry) as Map<String, String>
            val diagnostics = listOf(Diagnostic("JVM", "Message", DiagnosticSeverity.INFO, details = details))
            val responses = listOf(ResponseEnvelope.Success(null, "{}", diagnostics), errorResponse(diagnostics = diagnostics))
            for (response in responses) {
                assertEquals(
                    ResponseEncodeResult.Failure(INVALID_RESPONSE, "Invalid response content"),
                    encoder.encode(response)
                )
                assertEquals(successFixture("{}"), success())
            }
        }
    }

    @Test
    fun `preserves nullable source and all valid diagnostic details in both envelopes`() {
        val unordered = linkedMapOf("z🚀" to "\\中", "a\n" to "\"", "" to "")
        val fixtures = listOf(
            emptyMap<String, String>() to "{}",
            unordered to """{"":"","a\n":"\"","z🚀":"\\中"}""",
            unordered.toSortedMap() to """{"":"","a\n":"\"","z🚀":"\\中"}"""
        )
        for ((details, expectedDetails) in fixtures) {
            val diagnostic = Diagnostic("JVM", "Message", DiagnosticSeverity.INFO, source = null, details = details)
            val diagnostics = listOf(diagnostic)
            val expected = """[{"code":"JVM","message":"Message","severity":"info","source":null,"details":$expectedDetails}]"""
            assertEquals(successFixture("{}", diagnostics = expected), success(diagnostics = diagnostics))
            assertEquals(errorFixture("Unknown model", diagnostics = expected), json(errorResponse(diagnostics = diagnostics)))
        }
    }

    @Test
    fun `enforces the inclusive number of diagnostics`() {
        val fixture = """{"code":"D","message":"m","severity":"info","source":null,"details":{}}"""
        for (count in listOf(255, 256, 257)) {
            val list = List(count) { Diagnostic("D", "m", DiagnosticSeverity.INFO) }
            if (count == 257) failure(ResponseEnvelope.Success(null, "{}", list), RESPONSE_LIMIT_EXCEEDED)
            else assertEquals(
                successFixture("{}", diagnostics = List(count) { fixture }.joinToString(",", "[", "]")),
                success(diagnostics = list)
            )
        }
    }

    @Test
    fun `enforces the inclusive number of details for each diagnostic`() {
        for (count in listOf(255, 256, 257)) {
            val keys = List(count) { "k" + (it + 100) }
            val details = keys.asReversed().associateWith { "" }
            val diag = Diagnostic("D", "m", DiagnosticSeverity.INFO, details = details)
            val response = ResponseEnvelope.Success(null, "{}", listOf(diag, diag))
            if (count == 257) failure(response, RESPONSE_LIMIT_EXCEEDED)
            else {
                val expectedDetails = keys.joinToString(",", "{", "}") { "\"$it\":\"\"" }
                val fixture = """{"code":"D","message":"m","severity":"info","source":null,"details":$expectedDetails}"""
                assertEquals(successFixture("{}", diagnostics = "[$fixture,$fixture]"), json(response))
            }
        }
    }

    @Test
    fun `measures diagnostic messages in UTF16 with inclusive limits`() {
        for (length in listOf(8191, 8192, 8193)) {
            val message = "🚀".repeat(length / 2) + "m".repeat(length % 2)
            assertEquals(length, message.length)
            val diag = Diagnostic("D", message, DiagnosticSeverity.INFO)
            val response = ResponseEnvelope.Success(null, "{}", listOf(diag))
            if (length > 8192) failure(response, RESPONSE_LIMIT_EXCEEDED)
            else {
                val expected = """[{"code":"D","message":"$message","severity":"info","source":null,"details":{}}]"""
                assertEquals(successFixture("{}", diagnostics = expected), json(response))
            }
        }
    }

    @Test
    fun `accepts error messages above the diagnostic message limit within the byte budget`() {
        val message = "x".repeat(8193)
        assertEquals(errorFixture(message), json(errorResponse(message = message)))
    }

    @Test
    fun `reserves one LF byte and counts the UTF8 and escapes of the complete document`() {
        val budget = 2_097_152
        val head = """{"s":""""
        val tail = "\"}"
        for (prefix in listOf("", """é中🚀\n\"\\\u0000""")) {
            for (target in listOf(budget - 1, budget, budget + 1)) {
                val fixed = successFixture(head + prefix + tail)
                val fill = "x".repeat(target - utf8(fixed).size - 1)
                val data = head + prefix + fill + tail
                val expected = successFixture(data)
                val expectedBytes = utf8(expected + "\n")
                assertEquals(target, expectedBytes.size)
                if (prefix.isNotEmpty()) assertTrue(expected.length + 1 < target)
                val response = ResponseEnvelope.Success(null, data)
                if (target > budget) {
                    failure(response, RESPONSE_TOO_LARGE)
                } else {
                    val document = json(response)
                    assertEquals(expected, document)
                    val output = ByteArrayOutputStream()
                    assertEquals(OutputWriteResult.Success(target), BoundedOutputWriter().write(output, document))
                    assertContentEquals(expectedBytes, output.toByteArray())
                }
            }
        }
    }

    @Test
    fun `counts diagnostic strings after JSON escaping as part of the byte budget`() {
        val diagnostic = Diagnostic("CODE", "\u0000".repeat(8192), DiagnosticSeverity.INFO)
        failure(ResponseEnvelope.Success(null, "{}", List(45) { diagnostic }), RESPONSE_TOO_LARGE)
    }

    @Test
    fun `hands only a complete valid document to the output transport`() {
        val transport = BoundedOutputWriter()
        val response = ResponseEnvelope.Success("R1", "{\r\n\"s\":\"🚀\\n\"}\n")
        val expected = successFixture("""{"s":"🚀\n"}""", "\"R1\"")
        val destination = ByteArrayOutputStream()
        when (val result = encoder.encode(response)) {
            is ResponseEncodeResult.Success -> {
                assertEquals(OutputWriteResult.Success(utf8(expected + "\n").size), transport.write(destination, result.json))
            }
            is ResponseEncodeResult.Failure -> error("Expected a complete response")
        }
        assertContentEquals(utf8(expected + "\n"), destination.toByteArray())

        destination.reset()
        when (val result = encoder.encode(ResponseEnvelope.Success(null, "{} trailing"))) {
            is ResponseEncodeResult.Success -> transport.write(destination, result.json)
            is ResponseEncodeResult.Failure -> assertEquals(INVALID_RESPONSE, result.error)
        }
        assertEquals(0, destination.size())
    }

    @Test
    fun `returns fixed messages and can be reused after failure`() {
        val invalid = ResponseEnvelope.Success("R1", """{"private-value":0,"private-value":1}""")
        val limit = ResponseEnvelope.Success(null, "{}", List(257) { Diagnostic("D", "m", DiagnosticSeverity.INFO) })
        assertEquals(ResponseEncodeResult.Failure(INVALID_RESPONSE, "Invalid response content"), encoder.encode(invalid))
        assertEquals(successFixture("{}"), success())
        assertEquals(
            ResponseEncodeResult.Failure(RESPONSE_LIMIT_EXCEEDED, "Response exceeds a protocol limit"),
            encoder.encode(limit)
        )
        assertEquals(successFixture("""{"n":-0}"""), success("""{"n":-0}"""))
    }

    @Test
    fun `isolates concurrent calls on one encoder instance`() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val jobs = (1..96).map { i ->
                Callable {
                    val id = "Request-$i"
                    val data = """{"value":$i}"""
                    val diagnostic = Diagnostic("D$i", "message-$i", DiagnosticSeverity.INFO, "🚀")
                    val diagnostics = """[{"code":"D$i","message":"message-$i","severity":"info","source":"🚀","details":{}}]"""
                    assertEquals(successFixture(data, "\"$id\"", diagnostics), success(data, id, listOf(diagnostic)))
                    failure(ResponseEnvelope.Success(id, "$data true", listOf(diagnostic)), INVALID_RESPONSE)
                }
            }
            for (job in pool.invokeAll(jobs, 10, TimeUnit.SECONDS)) job.get()
        } finally {
            pool.shutdownNow()
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    private fun errorResponse(
        requestId: String? = null,
        message: String = "Unknown model",
        diagnostics: List<Diagnostic> = emptyList()
    ) = ResponseEnvelope.Failure(
        requestId,
        ProtocolError(ProtocolErrorStage.DISPATCH, ProtocolErrorCode.MODEL_NOT_FOUND, message),
        diagnostics
    )

    private fun success(
        data: String = "{}",
        requestId: String? = null,
        diagnostics: List<Diagnostic> = emptyList()
    ) = json(ResponseEnvelope.Success(requestId, data, diagnostics))

    private fun json(response: ResponseEnvelope) =
        assertIs<ResponseEncodeResult.Success>(encoder.encode(response)).json

    private fun failure(response: ResponseEnvelope, expected: ResponseEncodeError) {
        assertEquals(expected, assertIs<ResponseEncodeResult.Failure>(encoder.encode(response)).error)
    }

    private fun successFixture(data: String, encodedId: String = "null", diagnostics: String = "[]") =
        """{"protocolVersion":1,"requestId":$encodedId,"status":"success","data":$data,"diagnostics":$diagnostics}"""

    private fun errorFixture(message: String, encodedId: String = "null", diagnostics: String = "[]") =
        """{"protocolVersion":1,"requestId":$encodedId,"status":"failure","error":""" +
            """{"stage":"dispatch","code":"MODEL_NOT_FOUND","message":"$message"},"diagnostics":$diagnostics}"""

    private fun utf8(text: String): ByteArray {
        val encoded = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(text))
        return ByteArray(encoded.remaining()).also { encoded.get(it) }
    }
}
