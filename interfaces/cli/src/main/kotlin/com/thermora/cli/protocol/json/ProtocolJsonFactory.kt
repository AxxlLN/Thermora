package com.thermora.cli.protocol.json

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonGenerator
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.StreamReadConstraints
import com.fasterxml.jackson.core.StreamReadFeature
import com.fasterxml.jackson.core.StreamWriteConstraints
import com.fasterxml.jackson.core.StreamWriteFeature
import com.fasterxml.jackson.core.json.JsonWriteFeature
import com.thermora.cli.protocol.ProtocolLimits
import com.thermora.cli.transport.TransportLimits
import java.io.OutputStream

internal object ProtocolJsonFactory {
    const val MAX_RESPONSE_JSON_BYTES = TransportLimits.MAX_RESPONSE_BYTES - 1

    private val factory = JsonFactory.builder()
        .disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES)
        .disable(JsonFactory.Feature.INTERN_FIELD_NAMES)
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION)
        .streamReadConstraints(
            StreamReadConstraints.builder()
                .maxNestingDepth(ProtocolLimits.MAX_JSON_DEPTH)
                .maxDocumentLength(TransportLimits.MAX_REQUEST_BYTES.toLong())
                .maxTokenCount(-1)
                .maxNameLength(TransportLimits.MAX_REQUEST_BYTES)
                .maxStringLength(TransportLimits.MAX_REQUEST_BYTES)
                .maxNumberLength(TransportLimits.MAX_REQUEST_BYTES)
                .build()
        )
        .build()

    fun createParser(json: String): JsonParser = factory.createParser(json)

    private val responseFactory = factory.rebuild()
        .streamReadConstraints(
            StreamReadConstraints.builder()
                .maxNestingDepth(ProtocolLimits.MAX_JSON_DEPTH)
                .maxDocumentLength(-1)
                .maxNameLength(MAX_RESPONSE_JSON_BYTES)
                .maxStringLength(MAX_RESPONSE_JSON_BYTES)
                .maxNumberLength(MAX_RESPONSE_JSON_BYTES)
                .build()
        )
        .streamWriteConstraints(
            StreamWriteConstraints.builder()
                .maxNestingDepth(ProtocolLimits.MAX_JSON_DEPTH)
                .build()
        )
        .enable(StreamWriteFeature.STRICT_DUPLICATE_DETECTION)
        .disable(StreamWriteFeature.AUTO_CLOSE_CONTENT)
        .enable(JsonWriteFeature.COMBINE_UNICODE_SURROGATES_IN_UTF8)
        .build()

    fun createResponseDataParser(json: String): JsonParser = responseFactory.createParser(json)

    fun createResponseGenerator(output: OutputStream): JsonGenerator = responseFactory.createGenerator(output)
}
