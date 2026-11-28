package com.thermora.cli.protocol.response

import com.thermora.cli.protocol.ProtocolVersion
import com.thermora.cli.protocol.error.ProtocolError
import com.thermora.foundation.common.diagnostic.Diagnostic
import java.util.Collections

/**
 * Response envelope of CLI Protocol v1.
 *
 * Successful responses contain data.
 * Failed responses contain an error.
 *
 * Diagnostics may be present in both cases.
 */
internal sealed interface ResponseEnvelope {

    val protocolVersion: Int

    val requestId: String?

    val status: ResponseStatus

    val diagnostics: List<Diagnostic>

    class Success(
        override val requestId: String?,
        val data: String,
        diagnostics: List<Diagnostic> = emptyList()
    ) : ResponseEnvelope {

        override val protocolVersion: Int =
            ProtocolVersion.CURRENT

        override val status: ResponseStatus =
            ResponseStatus.SUCCESS

        override val diagnostics: List<Diagnostic> =
            Collections.unmodifiableList(
                ArrayList(diagnostics)
            )
    }

    class Failure(
        override val requestId: String?,
        val error: ProtocolError,
        diagnostics: List<Diagnostic> = emptyList()
    ) : ResponseEnvelope {

        override val protocolVersion: Int =
            ProtocolVersion.CURRENT

        override val status: ResponseStatus =
            ResponseStatus.FAILURE

        override val diagnostics: List<Diagnostic> =
            Collections.unmodifiableList(
                ArrayList(diagnostics)
            )
    }
}