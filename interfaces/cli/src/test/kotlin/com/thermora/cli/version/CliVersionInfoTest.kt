package com.thermora.cli.version

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CliVersionInfoTest {

    @Test
    fun `preserves explicitly supplied versions`() {

        val info = CliVersionInfo(
            cliVersion = "2.1.0-SNAPSHOT",
            coreVersion = "1.3.0"
        )

        assertEquals("2.1.0-SNAPSHOT", info.cliVersion)
        assertEquals("1.3.0", info.coreVersion)
    }

    @Test
    fun `rejects blank CLI version`() {

        for (version in listOf("", " ", "\t", "\n")) {

            assertFailsWith<IllegalArgumentException> {
                CliVersionInfo(
                    cliVersion = version,
                    coreVersion = "1.0.0"
                )
            }
        }
    }

    @Test
    fun `rejects blank Core version`() {

        for (version in listOf("", " ", "\t", "\n")) {

            assertFailsWith<IllegalArgumentException> {
                CliVersionInfo(
                    cliVersion = "0.1.0-SNAPSHOT",
                    coreVersion = version
                )
            }
        }
    }

    @Test
    fun `current versions match generated build metadata`() {

        val info = CliVersionInfo.current()

        assertEquals(
            GeneratedBuildMetadata.CLI_VERSION,
            info.cliVersion
        )

        assertEquals(
            GeneratedBuildMetadata.CORE_VERSION,
            info.coreVersion
        )
    }

    @Test
    fun `generated versions are not blank`() {

        val info = CliVersionInfo.current()

        assertTrue(info.cliVersion.isNotBlank())
        assertTrue(info.coreVersion.isNotBlank())
    }

    @Test
    fun `current version information is deterministic`() {

        assertEquals(
            CliVersionInfo.current(),
            CliVersionInfo.current()
        )
    }
}