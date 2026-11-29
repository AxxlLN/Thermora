package com.thermora.cli.execution.encoding

import com.thermora.application.ports.codec.SnapshotCodecError
import com.thermora.application.ports.snapshot.SnapshotPayload
import com.thermora.calculation.api.metadata.CalculationModelDescriptor
import com.thermora.cli.protocol.response.ResponseEncodeError
import com.thermora.foundation.common.diagnostic.Diagnostic
import java.util.Collections

/**
 * Result of encoding a successfully calculated model output.
 *
 * Preserves original calculation diagnostics until the
 * response mapping stage.
 *
 * Does not classify protocol errors, project diagnostics
 * or perform response delivery.
 */
internal sealed interface CalculationOutputEncodingResult {

    val diagnostics: List<Diagnostic>

    /**
     * Successfully encoded model output.
     *
     * The payload has passed schema compatibility,
     * UTF-8 size and JSON structure checks.
     */
    class Success(
        val descriptor: CalculationModelDescriptor,
        val payload: SnapshotPayload,
        diagnostics: List<Diagnostic> = emptyList()
    ) : CalculationOutputEncodingResult {

        override val diagnostics: List<Diagnostic> =
            Collections.unmodifiableList(
                ArrayList(diagnostics)
            )
    }

    /**
     * Represents an expected output encoding failure.
     */
    class Failure(
        val error: CalculationOutputEncodingError,
        diagnostics: List<Diagnostic> = emptyList()
    ) : CalculationOutputEncodingResult {

        override val diagnostics: List<Diagnostic> =
            Collections.unmodifiableList(
                ArrayList(diagnostics)
            )
    }
}

/**
 * Typed failures encountered during calculation output encoding.
 *
 * Reuses existing codec and response encoding error contracts.
 */
internal sealed interface CalculationOutputEncodingError {

    /**
     * Failure reported by the output codec or detected
     * during output schema compatibility verification.
     */
    data class CodecFailure(
        val error: SnapshotCodecError
    ) : CalculationOutputEncodingError

    /**
     * Encoded output violates CLI response requirements.
     */
    data class ResponseFailure(
        val error: ResponseEncodeError
    ) : CalculationOutputEncodingError
}
