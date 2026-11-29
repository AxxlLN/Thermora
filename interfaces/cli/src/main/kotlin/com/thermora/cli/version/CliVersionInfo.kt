package com.thermora.cli.version

/**
 * Version information of the CLI and its associated
 * Thermora Core release.
 *
 * CLI and Core versions are independent of the
 * wire protocol and calculation model versions.
 */
internal data class CliVersionInfo(
    val cliVersion: String,
    val coreVersion: String
) {

    init {
        require(cliVersion.isNotBlank()) {
            "CLI version must not be blank"
        }

        require(coreVersion.isNotBlank()) {
            "Core version must not be blank"
        }
    }

    companion object {

        fun current(): CliVersionInfo =
            CliVersionInfo(
                cliVersion = GeneratedBuildMetadata.CLI_VERSION,
                coreVersion = GeneratedBuildMetadata.CORE_VERSION
            )
    }
}