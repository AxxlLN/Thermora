package com.thermora.cli.execution.error

/**
 * Represents a typed failure during model dispatch
 * or schema resource resolution.
 */
internal enum class DispatchFailure {
    MODEL_NOT_FOUND,
    MODEL_VERSION_MISMATCH,
    INPUT_SCHEMA_MISMATCH,
    UNSUPPORTED_INPUT_SCHEMA,
    SCHEMA_RESOURCE_UNAVAILABLE
}
