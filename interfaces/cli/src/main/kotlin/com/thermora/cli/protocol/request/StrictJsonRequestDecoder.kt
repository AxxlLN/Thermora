package com.thermora.cli.protocol.request

import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.exc.StreamConstraintsException
import com.fasterxml.jackson.core.exc.StreamReadException
import com.thermora.cli.execution.failure.FailureScope
import com.thermora.cli.protocol.ProtocolLimits
import com.thermora.cli.protocol.ProtocolVersion
import com.thermora.cli.protocol.error.ProtocolError
import com.thermora.cli.protocol.error.ProtocolErrorCode
import com.thermora.cli.protocol.error.ProtocolErrorStage
import com.thermora.cli.protocol.json.InvalidProtocolJson
import com.thermora.cli.protocol.json.ProtocolJsonFactory
import com.thermora.cli.protocol.json.ProtocolJsonReader

internal class StrictJsonRequestDecoder(private val failures: FailureScope = FailureScope()) {
    fun decode(json: String): RequestDecodeResult = try {
        ProtocolJsonFactory.createParser(json).use { parser ->
            val reader = ProtocolJsonReader(parser, json)
            val root = reader.nextToken()
            val request = when (root) {
                JsonToken.START_OBJECT -> readRequest(reader)
                null -> throw InvalidProtocolJson()
                else -> {
                    reader.readValue()
                    null
                }
            }
            if (reader.nextToken() != null) throw InvalidProtocolJson()
            request?.finish(json) ?: invalidRequest(null)
        }
    } catch (exception: StreamReadException) {
        failures.requireRecoveryAllowed(exception)
        invalidJson()
    } catch (exception: StreamConstraintsException) {
        failures.requireRecoveryAllowed(exception)
        invalidJson()
    } catch (exception: InvalidProtocolJson) {
        failures.requireRecoveryAllowed(exception)
        invalidJson()
    } catch (exception: InterruptedException) {
        Thread.currentThread().interrupt()
        throw exception
    }

    private fun readRequest(reader: ProtocolJsonReader): RequestFields {
        val fields = RequestFields()
        reader.readObject { name ->
            when (name) {
                "protocolVersion" -> fields.protocolVersion = reader.readInt()
                "requestId" -> fields.requestId = reader.readString()
                "modelId" -> fields.modelId = reader.readString()
                "modelVersion" -> fields.modelVersion = reader.readString()
                "input" -> fields.input = readInput(reader)
                else -> {
                    fields.hasUnknownField = true
                    reader.readValue()
                }
            }
        }
        return fields
    }

    private fun readInput(reader: ProtocolJsonReader): InputFields? {
        if (reader.currentToken() != JsonToken.START_OBJECT) {
            reader.readValue()
            return null
        }
        val fields = InputFields()
        reader.readObject { name ->
            when (name) {
                "schemaId" -> fields.schemaId = reader.readString()
                "schemaVersion" -> fields.schemaVersion = reader.readInt()
                "payload" -> fields.payload = reader.readPayload()
                else -> {
                    fields.hasUnknownField = true
                    reader.readValue()
                }
            }
        }
        return fields
    }

    private class RequestFields {
        var protocolVersion: Int? = null
        var requestId: String? = null
        var modelId: String? = null
        var modelVersion: String? = null
        var input: InputFields? = null
        var hasUnknownField = false

        fun finish(json: String): RequestDecodeResult {
            val id = requestId?.takeIf(REQUEST_ID::matches)
            val invalid = { invalidRequest(id) }
            val version = protocolVersion ?: return invalid()
            val model = modelId ?: return invalid()
            val modelRevision = modelVersion?.takeIf {
                it.length <= ProtocolLimits.MAX_MODEL_VERSION_LENGTH && it.isNotBlank()
            } ?: return invalid()
            val snapshot = input ?: return invalid()
            val schema = snapshot.schemaId?.takeIf {
                it.length <= ProtocolLimits.MAX_SCHEMA_ID_LENGTH && it.isNotBlank()
            } ?: return invalid()
            val schemaVersion = snapshot.schemaVersion?.takeIf { it > 0 } ?: return invalid()
            val payload = snapshot.payload ?: return invalid()
            if (hasUnknownField || snapshot.hasUnknownField || requestId == null) return invalid()
            if (id == null) return failure(null, ProtocolErrorCode.INVALID_REQUEST_ID, "Invalid request ID")
            if (!ProtocolVersion.isSupported(version)) {
                return failure(id, ProtocolErrorCode.UNSUPPORTED_PROTOCOL_VERSION, "Unsupported protocol version")
            }
            if (model.length > ProtocolLimits.MAX_MODEL_ID_LENGTH || !MODEL_ID.matches(model)) {
                return failure(id, ProtocolErrorCode.INVALID_MODEL_ID, "Invalid model ID")
            }
            if (!payload.withinLimits) {
                return failure(
                    id, ProtocolErrorCode.INVALID_INPUT_PAYLOAD, "Input payload exceeds protocol limits",
                    ProtocolErrorStage.INPUT
                )
            }
            return RequestDecodeResult.Success(
                RequestEnvelope(
                    version, id, model, modelRevision,
                    RequestInput(schema, schemaVersion, json.substring(payload.start, payload.end))
                )
            )
        }
    }

    private class InputFields {
        var schemaId: String? = null
        var schemaVersion: Int? = null
        var payload: ProtocolJsonReader.Payload? = null
        var hasUnknownField = false
    }

    private companion object {
        val REQUEST_ID = Regex("[A-Za-z0-9._-]{1,${ProtocolLimits.MAX_REQUEST_ID_LENGTH}}")
        val MODEL_ID = Regex("[a-z0-9][a-z0-9._-]*")

        fun invalidRequest(id: String?) =
            failure(id, ProtocolErrorCode.INVALID_REQUEST, "Invalid request envelope")

        fun invalidJson() = failure(null, ProtocolErrorCode.INVALID_JSON, "Invalid request JSON")

        fun failure(
            id: String?,
            code: ProtocolErrorCode,
            message: String,
            stage: ProtocolErrorStage = ProtocolErrorStage.PROTOCOL
        ) = RequestDecodeResult.Failure(id, ProtocolError(stage, code, message))
    }
}
