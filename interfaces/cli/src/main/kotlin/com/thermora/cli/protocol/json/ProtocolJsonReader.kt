package com.thermora.cli.protocol.json

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import com.thermora.cli.protocol.ProtocolLimits

internal class InvalidProtocolJson : RuntimeException()

/** Token traversal shared by payloads and values rejected by the envelope. */
internal class ProtocolJsonReader(
    private val parser: JsonParser,
    private val source: String
) {
    class Payload(val start: Int, val end: Int, val withinLimits: Boolean)

    fun currentToken(): JsonToken? = parser.currentToken()

    fun nextToken(): JsonToken? {
        val token = parser.nextToken()
        if (token == JsonToken.FIELD_NAME || token == JsonToken.VALUE_STRING) {
            validateUnicode(parser.text)
        }
        return token
    }

    fun readObject(readField: (String) -> Unit) {
        check(parser.currentToken() == JsonToken.START_OBJECT)
        while (nextToken() != JsonToken.END_OBJECT) {
            check(parser.currentToken() == JsonToken.FIELD_NAME)
            val name = parser.currentName()
            nextToken()
            readField(name)
        }
    }

    fun readString(): String? {
        if (parser.currentToken() == JsonToken.VALUE_STRING) return parser.text
        readValue()
        return null
    }

    fun readInt(): Int? {
        if (parser.currentToken() == JsonToken.VALUE_NUMBER_INT) return parser.text.toIntOrNull()
        readValue()
        return null
    }

    fun readPayload(): Payload? {
        if (parser.currentToken() != JsonToken.START_OBJECT) {
            readValue()
            return null
        }
        val start = parser.currentTokenLocation().charOffset
        val limits = PayloadLimits()
        readValue(limits)
        val end = parser.currentLocation().charOffset
        check(start >= 0 && end > start && end <= source.length.toLong()) {
            "Invalid Jackson UTF-16 offsets for payload"
        }
        val from = start.toInt()
        val to = end.toInt()
        return Payload(from, to, limits.withinLimits && fitsPayloadByteBudget(from, to))
    }

    fun readValue() = readValue(null)

    private fun readValue(limits: PayloadLimits?, depth: Int = 1) {
        when (parser.currentToken()) {
            JsonToken.START_OBJECT -> {
                limits?.record(depth <= ProtocolLimits.MAX_PAYLOAD_DEPTH)
                readObject { name ->
                    limits?.record(name.length <= ProtocolLimits.MAX_PAYLOAD_FIELD_NAME_LENGTH)
                    readValue(limits, depth + 1)
                }
            }
            JsonToken.START_ARRAY -> {
                limits?.record(depth <= ProtocolLimits.MAX_PAYLOAD_DEPTH)
                var count = 0
                while (nextToken() != JsonToken.END_ARRAY) {
                    count++
                    limits?.record(count <= ProtocolLimits.MAX_PAYLOAD_ARRAY_LENGTH)
                    readValue(limits, depth + 1)
                }
            }
            JsonToken.VALUE_STRING ->
                limits?.record(parser.textLength <= ProtocolLimits.MAX_PAYLOAD_STRING_LENGTH)
            JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NUMBER_FLOAT ->
                limits?.record(parser.textLength <= ProtocolLimits.MAX_NUMBER_LENGTH)
            JsonToken.VALUE_TRUE, JsonToken.VALUE_FALSE, JsonToken.VALUE_NULL -> Unit
            else -> error("Expected a JSON value")
        }
    }

    private fun validateUnicode(text: String) {
        var index = 0
        while (index < text.length) {
            val char = text[index++]
            if (char.isHighSurrogate()) {
                if (index == text.length || !text[index].isLowSurrogate()) throw InvalidProtocolJson()
                index++
            } else if (char.isLowSurrogate()) {
                throw InvalidProtocolJson()
            }
        }
    }

    private fun fitsPayloadByteBudget(start: Int, end: Int): Boolean {
        var index = start
        var bytes = 0
        while (index < end) {
            val char = source[index++]
            bytes += when {
                char.code <= 0x7f -> 1
                char.code <= 0x7ff -> 2
                char.isHighSurrogate() -> {
                    index++
                    4
                }
                else -> 3
            }
            if (bytes > ProtocolLimits.MAX_PAYLOAD_BYTES) return false
        }
        return true
    }

    private class PayloadLimits {
        var withinLimits = true
            private set

        fun record(condition: Boolean) {
            if (!condition) withinLimits = false
        }
    }
}
