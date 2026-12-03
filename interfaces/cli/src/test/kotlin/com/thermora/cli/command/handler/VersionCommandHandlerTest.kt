package com.thermora.cli.command.handler

import com.thermora.cli.diagnostics.SafeErrorReporter
import com.thermora.cli.command.CommandArguments
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.protocol.json.JsonDataBuilder
import com.thermora.cli.version.CliVersionInfo
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VersionCommandHandlerTest {

    @Test
    fun `returns machine readable version information`() {

        val fixture = Fixture()

        val result = fixture.handler.execute(
            CommandArguments.Version
        )

        assertEquals(CliExitCode.SUCCESS, result)

        assertEquals(
            """{"protocolVersion":1,"requestId":null,"status":"success","data":{"cliVersion":"0.1.0-SNAPSHOT","coreVersion":"1.0.0","supportedProtocolVersions":[1]},"diagnostics":[]}""" +
                    "\n",
            fixture.stdout()
        )

        assertEquals("", fixture.stderr())
    }

    @Test
    fun `uses explicitly supplied component versions`() {

        val fixture = Fixture(
            versionInfo = CliVersionInfo(
                cliVersion = "2.5.0",
                coreVersion = "1.4.2"
            )
        )

        val result = fixture.handler.execute(
            CommandArguments.Version
        )

        assertEquals(CliExitCode.SUCCESS, result)

        assertEquals(
            """{"protocolVersion":1,"requestId":null,"status":"success","data":{"cliVersion":"2.5.0","coreVersion":"1.4.2","supportedProtocolVersions":[1]},"diagnostics":[]}""" +
                    "\n",
            fixture.stdout()
        )
    }

    @Test
    fun `uses generated metadata by default`() {

        val output = ByteArrayOutputStream()
        val errors = ByteArrayOutputStream()

        val handler = VersionCommandHandler(
            responseWriter = MachineResponseWriter(
                output = output,
                errorReporter = SafeErrorReporter(PrintStream(
                    errors,
                    true,
                    Charsets.UTF_8
                ))
            )
        )

        val result = handler.execute(
            CommandArguments.Version
        )

        val info = CliVersionInfo.current()

        assertEquals(CliExitCode.SUCCESS, result)

        assertEquals(
            """{"protocolVersion":1,"requestId":null,"status":"success","data":{"cliVersion":"${info.cliVersion}","coreVersion":"${info.coreVersion}","supportedProtocolVersions":[1]},"diagnostics":[]}""" +
                    "\n",
            output.toString(Charsets.UTF_8)
        )

        assertEquals(
            "",
            errors.toString(Charsets.UTF_8)
        )
    }

    @Test
    fun `escapes dynamic version values`() {

        val fixture = Fixture(
            versionInfo = CliVersionInfo(
                cliVersion = "test\"version",
                coreVersion = "test\\core"
            )
        )

        val result = fixture.handler.execute(
            CommandArguments.Version
        )

        assertEquals(CliExitCode.SUCCESS, result)

        assertEquals(
            """{"protocolVersion":1,"requestId":null,"status":"success","data":{"cliVersion":"test\"version","coreVersion":"test\\core","supportedProtocolVersions":[1]},"diagnostics":[]}""" +
                    "\n",
            fixture.stdout()
        )
    }

    @Test
    fun `rejects incompatible command arguments`() {

        val fixture = Fixture()

        assertFailsWith<IllegalStateException> {

            fixture.handler.execute(
                CommandArguments.Help
            )
        }

        assertEquals("", fixture.stdout())
        assertEquals("", fixture.stderr())

        assertTrue(
            fixture.responseWriter.canWriteResponse
        )
    }

    @Test
    fun `returns protocol failure when data exceeds limit`() {

        val fixture = Fixture(
            dataBuilder = JsonDataBuilder(
                maxBytes = 1
            )
        )

        val result = fixture.handler.execute(
            CommandArguments.Version
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            result
        )

        assertEquals(
            """{"protocolVersion":1,"requestId":null,"status":"failure","error":{"stage":"output","code":"RESPONSE_TOO_LARGE","message":"Response exceeds the UTF-8 byte limit"},"diagnostics":[]}""" +
                    "\n",
            fixture.stdout()
        )

        assertEquals("", fixture.stderr())
    }

    @Test
    fun `returns internal error when output delivery fails`() {

        val errors = ByteArrayOutputStream()

        var writeAttempts = 0

        val output = object : OutputStream() {

            override fun write(value: Int) {

                writeAttempts++

                throw IOException(
                    "PRIVATE_OUTPUT_FAILURE"
                )
            }
        }

        val handler = VersionCommandHandler(
            responseWriter = MachineResponseWriter(
                output = output,
                errorReporter = SafeErrorReporter(PrintStream(
                    errors,
                    true,
                    Charsets.UTF_8
                ))
            )
        )

        val result = handler.execute(
            CommandArguments.Version
        )

        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            result
        )

        assertEquals(1, writeAttempts)

        val stderr = errors.toString(Charsets.UTF_8)

        assertEquals(
            "Failed to write response to output stream" +
                    System.lineSeparator(),
            stderr
        )

        assertFalse(
            stderr.contains("PRIVATE_OUTPUT_FAILURE")
        )
    }

    @Test
    fun `does not deliver second response`() {

        val fixture = Fixture()

        fixture.handler.execute(
            CommandArguments.Version
        )

        val original = fixture.stdout()

        assertFailsWith<IllegalStateException> {

            fixture.handler.execute(
                CommandArguments.Version
            )
        }

        assertEquals(original, fixture.stdout())

        assertEquals(
            1,
            fixture.stdout().count { it == '\n' }
        )
    }

    private class Fixture(
        versionInfo: CliVersionInfo = CliVersionInfo(
            cliVersion = "0.1.0-SNAPSHOT",
            coreVersion = "1.0.0"
        ),
        dataBuilder: JsonDataBuilder =
            JsonDataBuilder()
    ) {

        private val output =
            ByteArrayOutputStream()

        private val errors =
            ByteArrayOutputStream()

        val responseWriter = MachineResponseWriter(
            output = output,
            errorReporter = SafeErrorReporter(PrintStream(
                errors,
                true,
                Charsets.UTF_8
            ))
        )

        val handler = VersionCommandHandler(
            responseWriter = responseWriter,
            versionInfo = versionInfo,
            dataBuilder = dataBuilder
        )

        fun stdout(): String =
            output.toString(Charsets.UTF_8)

        fun stderr(): String =
            errors.toString(Charsets.UTF_8)
    }
}