package com.thermora.cli.protocol.json

import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.exc.StreamConstraintsException
import com.fasterxml.jackson.core.exc.StreamReadException
import com.thermora.cli.execution.failure.FailureScope
import com.thermora.cli.transport.StrictUtf8Encoder

/**
 * Validates a standalone JSON object intended for inclusion
 * in a CLI protocol response.
 *
 * Enforces UTF-8 byte limits, strict JSON syntax, Unicode
 * validity and response-specific structural constraints.
 *
 * Does not apply input-specific payload limits or perform
 * model-specific schema validation.
 *
 * Returns null when validation succeeds.
 *
 * Stateless and safe for concurrent use.
 */
internal object ResponseJsonObjectValidator {

    fun validate(
        json: String,
        maxBytes: Int =
            ProtocolJsonFactory.MAX_RESPONSE_JSON_BYTES,
        failures: FailureScope = FailureScope()
    ): ResponseEncodeError? {

        require(
            maxBytes in
                    1..ProtocolJsonFactory.MAX_RESPONSE_JSON_BYTES
        ) {
            "JSON object byte limit is outside the supported range"
        }

        return try {

            ensureNotInterrupted()

            val error = validateObject(
                json = json,
                maxBytes = maxBytes,
                failures = failures
            )

            ensureNotInterrupted()

            error

        } catch (exception: InterruptedException) {

            Thread.currentThread().interrupt()

            throw exception
        }
    }

    private fun validateObject(
        json: String,
        maxBytes: Int,
        failures: FailureScope
    ): ResponseEncodeError? {

        when (
            StrictUtf8Encoder.encode(
                text = json,
                maxBytes = maxBytes
            )
        ) {

            is StrictUtf8Encoder.Result.Success -> Unit

            StrictUtf8Encoder.Result.InvalidUnicode ->
                return ResponseEncodeError.INVALID_RESPONSE

            StrictUtf8Encoder.Result.TooLarge ->
                return ResponseEncodeError.RESPONSE_TOO_LARGE
        }

        ensureNotInterrupted()

        return try {

            ProtocolJsonFactory
                .createResponseDataParser(json)
                .use { parser ->

                    val reader = ProtocolJsonReader(
                        parser = parser,
                        source = json
                    )

                    if (
                        reader.nextToken() !=
                        JsonToken.START_OBJECT
                    ) {
                        throw InvalidProtocolJson()
                    }

                    reader.readValue()

                    if (reader.nextToken() != null) {

                        throw InvalidProtocolJson()
                    }
                }

            null

        } catch (exception: StreamConstraintsException) {
            failures.requireRecoveryAllowed(exception)

            ResponseEncodeError.RESPONSE_LIMIT_EXCEEDED

        } catch (exception: InvalidProtocolJson) {
            failures.requireRecoveryAllowed(exception)

            ResponseEncodeError.INVALID_RESPONSE

        } catch (exception: StreamReadException) {
            failures.requireRecoveryAllowed(exception)

            ResponseEncodeError.INVALID_RESPONSE
        }
    }

    private fun ensureNotInterrupted() {

        if (Thread.currentThread().isInterrupted) {

            throw InterruptedException(
                "Response JSON validation was interrupted"
            )
        }
    }
}
