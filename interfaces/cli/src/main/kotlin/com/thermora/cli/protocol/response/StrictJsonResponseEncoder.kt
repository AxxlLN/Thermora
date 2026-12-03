package com.thermora.cli.protocol.response

import com.thermora.cli.protocol.json.ResponseEncodeError
import com.fasterxml.jackson.core.JsonGenerator
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.exc.StreamConstraintsException
import com.fasterxml.jackson.core.exc.StreamReadException
import com.thermora.cli.execution.failure.FailureScope
import com.thermora.cli.protocol.ProtocolLimits
import com.thermora.cli.protocol.json.InvalidProtocolJson
import com.thermora.cli.protocol.json.ProtocolJsonFactory
import com.thermora.cli.protocol.json.ProtocolJsonFactory.MAX_RESPONSE_JSON_BYTES
import com.thermora.cli.protocol.json.ProtocolJsonReader
import com.thermora.cli.protocol.json.requireProtocolUnicode
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import java.io.IOException
import java.io.OutputStream

internal class StrictJsonResponseEncoder(private val failures: FailureScope = FailureScope()) {
    fun encode(response: ResponseEnvelope): ResponseEncodeResult = try {
        val requestId = response.requestId
        if (requestId != null && !REQUEST_ID.matches(requestId)) throw InvalidProtocolJson()
        if (response.diagnostics.size > ProtocolLimits.MAX_DIAGNOSTICS) throw ResponseLimitExceeded()

        val output = BoundedResponseOutput()
        ProtocolJsonFactory.createResponseGenerator(output).use { generator ->
            generator.writeStartObject()
            generator.writeNumberField("protocolVersion", response.protocolVersion)
            generator.writeStringField("requestId", requestId)
            generator.writeStringField("status", response.status.wireValue)
            when (response) {
                is ResponseEnvelope.Success -> {
                    generator.writeFieldName("data")
                    generator.writeData(response.data)
                }
                is ResponseEnvelope.Failure -> {
                    generator.writeObjectFieldStart("error")
                    generator.writeStringField("stage", response.error.stage.wireValue)
                    generator.writeStringField("code", response.error.code.name)
                    generator.writeCheckedStringField("message", response.error.message)
                    generator.writeEndObject()
                }
            }
            generator.writeArrayFieldStart("diagnostics")
            response.diagnostics.forEach { generator.writeDiagnostic(it) }
            generator.writeEndArray()
            generator.writeEndObject()
        }
        ResponseEncodeResult.Success(output.json())
    } catch (exception: InvalidProtocolJson) {
        failures.requireRecoveryAllowed(exception)
        invalidResponse()
    } catch (exception: StreamReadException) {
        failures.requireRecoveryAllowed(exception)
        invalidResponse()
    } catch (exception: ResponseLimitExceeded) {
        failures.requireRecoveryAllowed(exception)
        limitExceeded()
    } catch (exception: StreamConstraintsException) {
        failures.requireRecoveryAllowed(exception)
        limitExceeded()
    } catch (exception: ResponseTooLarge) {
        failures.requireRecoveryAllowed(exception)
        ResponseEncodeResult.Failure(ResponseEncodeError.RESPONSE_TOO_LARGE, "Response exceeds the UTF-8 byte limit")
    } catch (exception: InterruptedException) {
        Thread.currentThread().interrupt()
        throw exception
    }

    private fun JsonGenerator.writeData(data: String) {
        ProtocolJsonFactory.createResponseDataParser(data).use { parser ->
            val reader = ProtocolJsonReader(parser, data)
            var token = nextDataToken(reader)
            if (token != JsonToken.START_OBJECT) throw InvalidProtocolJson()
            do {
                when (token) {
                    JsonToken.START_OBJECT -> writeStartObject()
                    JsonToken.END_OBJECT -> writeEndObject()
                    JsonToken.START_ARRAY -> writeStartArray()
                    JsonToken.END_ARRAY -> writeEndArray()
                    JsonToken.FIELD_NAME -> writeFieldName(parser.currentName())
                    JsonToken.VALUE_STRING -> writeString(parser.text)
                    JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NUMBER_FLOAT ->
                        writeNumber(parser.textCharacters, parser.textOffset, parser.textLength)
                    JsonToken.VALUE_TRUE -> writeBoolean(true)
                    JsonToken.VALUE_FALSE -> writeBoolean(false)
                    JsonToken.VALUE_NULL -> writeNull()
                    else -> error("Unexpected token while writing response data")
                }
                if (parser.parsingContext.inRoot()) break
                token = nextDataToken(reader)
            } while (true)
            if (nextDataToken(reader) != null) throw InvalidProtocolJson()
        }
    }

    private fun nextDataToken(reader: ProtocolJsonReader): JsonToken? = try {
        reader.nextToken()
    } catch (exception: StreamConstraintsException) {
        failures.requireRecoveryAllowed(exception)
        // Full-response depth is checked by the generator before the parser can exceed its own depth limit.
        throw ResponseTooLarge()
    }

    private fun JsonGenerator.writeDiagnostic(diagnostic: Diagnostic) {
        if (diagnostic.message.length > ProtocolLimits.MAX_MESSAGE_LENGTH ||
            diagnostic.details.size > ProtocolLimits.MAX_DIAGNOSTIC_DETAILS
        ) {
            throw ResponseLimitExceeded()
        }
        val details: Map<*, *> = diagnostic.details
        val sortedDetails = details.map { (name, value) ->
            if (name !is String || value !is String) throw InvalidProtocolJson()
            name to value
        }.sortedBy { it.first }

        writeStartObject()
        writeCheckedStringField("code", diagnostic.code)
        writeCheckedStringField("message", diagnostic.message)
        writeStringField("severity", when (diagnostic.severity) {
            DiagnosticSeverity.INFO -> "info"
            DiagnosticSeverity.WARNING -> "warning"
            DiagnosticSeverity.ERROR -> "error"
        })
        val source = diagnostic.source
        if (source == null) writeNullField("source") else writeCheckedStringField("source", source)
        writeObjectFieldStart("details")
        for ((name, value) in sortedDetails) {
            validateText(name)
            writeCheckedStringField(name, value)
        }
        writeEndObject()
        writeEndObject()
    }

    private fun JsonGenerator.writeCheckedStringField(name: String, value: String) {
        validateText(value)
        writeStringField(name, value)
    }

    private fun validateText(text: String) {
        if (text.length > MAX_RESPONSE_JSON_BYTES) throw ResponseTooLarge()
        requireProtocolUnicode(text)
    }

    private fun invalidResponse() =
        ResponseEncodeResult.Failure(ResponseEncodeError.INVALID_RESPONSE, "Invalid response content")

    private fun limitExceeded() =
        ResponseEncodeResult.Failure(ResponseEncodeError.RESPONSE_LIMIT_EXCEEDED, "Response exceeds a protocol limit")

    private class ResponseLimitExceeded : RuntimeException()

    private class ResponseTooLarge : IOException()

    private class BoundedResponseOutput : OutputStream() {
        private var bytes = ByteArray(1024)
        private var size = 0

        override fun write(value: Int) {
            ensureCapacity(1)
            bytes[size++] = value.toByte()
        }

        override fun write(source: ByteArray, offset: Int, length: Int) {
            ensureCapacity(length)
            source.copyInto(bytes, size, offset, offset + length)
            size += length
        }

        fun json(): String = String(bytes, 0, size, Charsets.UTF_8)

        private fun ensureCapacity(length: Int) {
            if (length > MAX_RESPONSE_JSON_BYTES - size) throw ResponseTooLarge()
            val required = size + length
            if (required > bytes.size) {
                bytes = bytes.copyOf(minOf(MAX_RESPONSE_JSON_BYTES, maxOf(required, bytes.size * 2)))
            }
        }
    }

    private companion object {
        val REQUEST_ID = Regex("[A-Za-z0-9._-]{1,${ProtocolLimits.MAX_REQUEST_ID_LENGTH}}")
    }
}
