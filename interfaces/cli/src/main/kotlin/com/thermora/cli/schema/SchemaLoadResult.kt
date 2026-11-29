package com.thermora.cli.schema

/**
 * Internal failure categories for schema resource loading.
 *
 * These categories are not part of the public CLI protocol.
 */
internal enum class SchemaLoadError {

    SCHEMA_NOT_REGISTERED,

    RESOURCE_NOT_FOUND,

    RESOURCE_READ_FAILED,

    RESOURCE_TOO_LARGE,

    INVALID_RESOURCE_ENCODING,

    INVALID_SCHEMA_JSON,

    SCHEMA_ID_MISMATCH,

    UNSUPPORTED_SCHEMA_DRAFT
}

/**
 * Result of loading and checking a runtime JSON Schema resource.
 */
internal sealed interface SchemaLoadResult {

    data class Success(
        val json: String
    ) : SchemaLoadResult

    data class Failure(
        val error: SchemaLoadError
    ) : SchemaLoadResult
}