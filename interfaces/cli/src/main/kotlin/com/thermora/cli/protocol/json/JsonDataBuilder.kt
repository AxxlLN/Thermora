package com.thermora.cli.protocol.json

import com.thermora.cli.execution.failure.FailureScope
import com.thermora.cli.execution.ensureExecutionNotInterrupted

import com.fasterxml.jackson.core.JsonGenerator
import com.fasterxml.jackson.core.exc.StreamConstraintsException
import com.thermora.cli.protocol.json.ProtocolJsonFactory.MAX_RESPONSE_JSON_BYTES
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Result of constructing a JSON response data object.
 */
internal sealed interface JsonDataBuildResult {

    data class Success(
        val json: String
    ) : JsonDataBuildResult

    data class Failure(
        val error: ResponseEncodeError
    ) : JsonDataBuildResult
}

/**
 * Constructs bounded JSON objects for successful CLI responses.
 *
 * Does not construct response envelopes, perform transport I/O,
 * classify errors or execute calculation models.
 *
 * The supplied writer must write fields of the root object
 * without closing the root object itself.
 */
internal class JsonDataBuilder(
    private val maxBytes: Int = MAX_RESPONSE_JSON_BYTES,
    private val failures: FailureScope = FailureScope()
) {

    init {
        require(maxBytes in 1..MAX_RESPONSE_JSON_BYTES) {
            "JSON data byte limit is outside the supported range"
        }
    }

    fun build(
        writeFields: JsonGenerator.() -> Unit
    ): JsonDataBuildResult = try {

        ensureExecutionNotInterrupted()
        val output = BoundedDataOutput(maxBytes)

        ProtocolJsonFactory
            .createResponseGenerator(output)
            .use { generator ->

                generator.writeStartObject()

                val rootObject = generator.outputContext

                generator.writeFields()
                ensureExecutionNotInterrupted()

                if (
                    generator.isClosed ||
                    generator.outputContext !== rootObject
                ) {
                    throw InvalidProtocolJson()
                }

                generator.writeEndObject()
            }

        val json = output.json(failures)

        validateObject(json)
        ensureExecutionNotInterrupted()

        JsonDataBuildResult.Success(json)

    } catch (exception: DataTooLarge) {
        failures.requireRecoveryAllowed(exception)

        JsonDataBuildResult.Failure(
            ResponseEncodeError.RESPONSE_TOO_LARGE
        )

    } catch (exception: StreamConstraintsException) {
        failures.requireRecoveryAllowed(exception)

        JsonDataBuildResult.Failure(
            ResponseEncodeError.RESPONSE_LIMIT_EXCEEDED
        )

    } catch (exception: InvalidProtocolJson) {
        failures.requireRecoveryAllowed(exception)

        JsonDataBuildResult.Failure(
            ResponseEncodeError.INVALID_RESPONSE
        )

    } catch (exception: com.fasterxml.jackson.core.exc.StreamReadException) {
        failures.requireRecoveryAllowed(exception)

        JsonDataBuildResult.Failure(
            ResponseEncodeError.INVALID_RESPONSE
        )

    } catch (exception: com.fasterxml.jackson.core.exc.StreamWriteException) {
        failures.requireRecoveryAllowed(exception)

        JsonDataBuildResult.Failure(
            ResponseEncodeError.INVALID_RESPONSE
        )

    } catch (exception: InterruptedException) {

        Thread.currentThread().interrupt()

        throw exception
    }

    private fun validateObject(json: String) {

        ProtocolJsonFactory
            .createResponseDataParser(json)
            .use { parser ->

                val reader = ProtocolJsonReader(parser, json)

                if (
                    reader.nextToken() !=
                    com.fasterxml.jackson.core.JsonToken.START_OBJECT
                ) {
                    throw InvalidProtocolJson()
                }

                reader.readValue()
                if (reader.nextToken() != null) {
                    throw InvalidProtocolJson()
                }
            }
    }

    private class DataTooLarge : IOException()

    private class BoundedDataOutput(
        private val maxBytes: Int
    ) : ByteArrayOutputStream(minOf(1024, maxBytes)) {

        override fun write(value: Int) {

            ensureCapacity(1)

            super.write(value)
        }

        override fun write(
            source: ByteArray,
            offset: Int,
            length: Int
        ) {

            java.util.Objects.checkFromIndexSize(
                offset,
                length,
                source.size
            )

            ensureCapacity(length)

            super.write(source, offset, length)
        }

        fun json(failures: FailureScope): String = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(buf, 0, count))
                .toString()
        } catch (exception: CharacterCodingException) {
            failures.requireRecoveryAllowed(exception)
            throw InvalidProtocolJson()
        }

        private fun ensureCapacity(length: Int) {

            if (length > maxBytes - count) {
                throw DataTooLarge()
            }
        }
    }
}
