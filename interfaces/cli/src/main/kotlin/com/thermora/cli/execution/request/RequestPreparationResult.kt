package com.thermora.cli.execution.request

import com.thermora.cli.execution.error.MappedError

/**
 * Result of preparing a request for model execution.
 *
 * A successful result contains a decoded model input.
 *
 * A failed result contains a stable protocol error
 * and the trusted request identifier, when available.
 */
internal sealed interface RequestPreparationResult {

    data class Success(
        val request: PreparedRequest<*, *>
    ) : RequestPreparationResult

    data class Failure(
        val requestId: String?,
        val error: MappedError
    ) : RequestPreparationResult
}