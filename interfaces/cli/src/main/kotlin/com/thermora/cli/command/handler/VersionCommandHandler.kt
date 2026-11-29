package com.thermora.cli.command.handler

import com.thermora.cli.command.CommandArguments
import com.thermora.cli.command.CommandHandler
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.error.ErrorMapper
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.protocol.ProtocolVersion
import com.thermora.cli.protocol.json.JsonDataBuilder
import com.thermora.cli.protocol.json.JsonDataBuildResult
import com.thermora.cli.protocol.response.ResponseEnvelope
import com.thermora.cli.version.CliVersionInfo

/**
 * Returns machine-readable CLI and Core version information.
 *
 * Does not initialize the calculation runtime or read stdin.
 */
internal class VersionCommandHandler(
    private val responseWriter: MachineResponseWriter,
    private val versionInfo: CliVersionInfo =
        CliVersionInfo.current(),
    private val dataBuilder: JsonDataBuilder =
        JsonDataBuilder()
) : CommandHandler {

    override fun execute(
        arguments: CommandArguments
    ): CliExitCode {

        check(arguments == CommandArguments.Version) {
            "Unexpected arguments for version command"
        }

        val result = dataBuilder.build {

            writeStringField(
                "cliVersion",
                versionInfo.cliVersion
            )

            writeStringField(
                "coreVersion",
                versionInfo.coreVersion
            )

            writeArrayFieldStart(
                "supportedProtocolVersions"
            )

            ProtocolVersion.supported.forEach {
                writeNumber(it)
            }

            writeEndArray()
        }

        return when (result) {

            is JsonDataBuildResult.Success -> {

                responseWriter.write(
                    response = ResponseEnvelope.Success(
                        requestId = null,
                        data = result.json
                    ),
                    intendedExit = CliExitCode.SUCCESS
                )
            }

            is JsonDataBuildResult.Failure -> {

                val failure = ErrorMapper.fromResponseEncode(
                    result.error
                )

                responseWriter.write(
                    response = ResponseEnvelope.Failure(
                        requestId = null,
                        error = failure.error
                    ),
                    intendedExit = failure.exitCode
                )
            }
        }
    }
}