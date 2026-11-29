package com.thermora.cli.execution.response

import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.protocol.response.ResponseEnvelope

/**
 * Represents a prepared calculation response together
 * with its intended process exit code.
 *
 * The intended exit code becomes the actual process exit
 * code only after successful response delivery.
 *
 * Does not perform encoding, transport I/O or manage
 * response delivery state.
 */
internal data class MappedCalculationResponse(
    val response: ResponseEnvelope,
    val intendedExit: CliExitCode
) {

    init {

        when (response) {

            is ResponseEnvelope.Success -> {

                require(
                    intendedExit == CliExitCode.SUCCESS
                ) {
                    "Successful response requires SUCCESS exit code"
                }
            }

            is ResponseEnvelope.Failure -> {

                require(
                    intendedExit != CliExitCode.SUCCESS
                ) {
                    "Failed response requires a non-success exit code"
                }
            }
        }
    }
}
