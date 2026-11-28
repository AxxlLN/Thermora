package com.thermora.cli.protocol.json

import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.StreamReadConstraints
import com.fasterxml.jackson.core.StreamReadFeature
import com.thermora.cli.protocol.ProtocolLimits
import com.thermora.cli.transport.TransportLimits

internal object ProtocolJsonFactory {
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
}
