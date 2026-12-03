package com.thermora.cli.command.handler

import com.thermora.cli.diagnostics.SafeErrorReporter
import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.StreamReadFeature
import com.thermora.application.ports.codec.SnapshotCodecResult
import com.thermora.application.ports.snapshot.SnapshotPayload
import com.thermora.calculation.api.model.CalculationInput
import com.thermora.calculation.api.model.CalculationOutput
import com.thermora.cli.binding.ModelBinding
import com.thermora.cli.bootstrap.CliBootstrap
import com.thermora.cli.bootstrap.CliRuntime
import com.thermora.cli.command.CliCommand
import com.thermora.cli.command.CommandDispatcher
import com.thermora.cli.command.CommandHandler
import com.thermora.cli.command.CommandParser
import com.thermora.cli.diagnostics.StandardCommandErrorHandler
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.request.RequestPreparer
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.cli.testing.CalculationFixtures
import com.thermora.cli.execution.failure.FailureScope
import com.thermora.foundation.common.result.CalculationResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CalculateCommandIntegrationTest {

    private val jsonFactory = JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION)
        .build()

    // ---------------------------------------------------------
    // Successful calculations
    // ---------------------------------------------------------

    @Test
    fun `should calculate sealed housing`() {
        assertSuccessfulCalculation(
            CalculationFixtures.sealedHousing
        )
    }

    @Test
    fun `should calculate internal mixing`() {
        assertSuccessfulCalculation(
            CalculationFixtures.internalMixing
        )
    }

    @Test
    fun `should calculate external cooling`() {
        assertSuccessfulCalculation(
            CalculationFixtures.externalCooling
        )
    }

    @Test
    fun `should calculate finned housing`() {
        assertSuccessfulCalculation(
            CalculationFixtures.finnedHousing
        )
    }

    @Test
    fun `should calculate perforated housing`() {
        assertSuccessfulCalculation(
            CalculationFixtures.perforatedHousing
        )
    }

    @Test
    fun `should calculate forced cooling`() {
        assertSuccessfulCalculation(
            CalculationFixtures.forcedCooling
        )
    }

    @Test
    fun `should calculate full perforated housing fixture`() {
        assertSuccessfulCalculation(
            fixtureFor(
                "perforated-housing-legacy",
                "InputFull.json"
            )
        )
    }

    @Test
    fun `should calculate reversed perforated housing fixture`() {
        assertSuccessfulCalculation(
            fixtureFor(
                "perforated-housing-legacy",
                "InputReversed.json"
            )
        )
    }

    @Test
    fun `should calculate full forced cooling fixture`() {
        assertSuccessfulCalculation(
            fixtureFor(
                "forced-cooling-legacy",
                "InputFull.json"
            )
        )
    }

    @Test
    fun `should calculate reversed forced cooling fixture`() {
        assertSuccessfulCalculation(
            fixtureFor(
                "forced-cooling-legacy",
                "InputReversed.json"
            )
        )
    }

    // ---------------------------------------------------------
    // Direct Core equivalence
    // ---------------------------------------------------------

    @Test
    fun `sealed housing output should match direct Core`() {
        assertCoreEquivalence(
            CalculationFixtures.sealedHousing
        )
    }

    @Test
    fun `internal mixing output should match direct Core`() {
        assertCoreEquivalence(
            CalculationFixtures.internalMixing
        )
    }

    @Test
    fun `external cooling output should match direct Core`() {
        assertCoreEquivalence(
            CalculationFixtures.externalCooling
        )
    }

    @Test
    fun `finned housing output should match direct Core`() {
        assertCoreEquivalence(
            CalculationFixtures.finnedHousing
        )
    }

    @Test
    fun `perforated housing output should match direct Core`() {
        assertCoreEquivalence(
            CalculationFixtures.perforatedHousing
        )
    }

    @Test
    fun `forced cooling output should match direct Core`() {
        assertCoreEquivalence(
            CalculationFixtures.forcedCooling
        )
    }

    @Test
    fun `full perforated housing output should match Core`() {
        assertCoreEquivalence(
            fixtureFor(
                "perforated-housing-legacy",
                "InputFull.json"
            )
        )
    }

    @Test
    fun `reversed perforated housing output should match Core`() {
        assertCoreEquivalence(
            fixtureFor(
                "perforated-housing-legacy",
                "InputReversed.json"
            )
        )
    }

    @Test
    fun `full forced cooling output should match Core`() {
        assertCoreEquivalence(
            fixtureFor(
                "forced-cooling-legacy",
                "InputFull.json"
            )
        )
    }

    @Test
    fun `reversed forced cooling output should match Core`() {
        assertCoreEquivalence(
            fixtureFor(
                "forced-cooling-legacy",
                "InputReversed.json"
            )
        )
    }

    // ---------------------------------------------------------
    // Physical validation failures
    // ---------------------------------------------------------

    @Test
    fun `should reject physically invalid sealed housing`() {
        assertPhysicalFailure(
            "sealed-housing-legacy"
        )
    }

    @Test
    fun `should reject physically invalid internal mixing`() {
        assertPhysicalFailure(
            "internal-mixing-legacy"
        )
    }

    @Test
    fun `should reject physically invalid external cooling`() {
        assertPhysicalFailure(
            "external-cooling-legacy"
        )
    }

    @Test
    fun `should reject physically invalid finned housing`() {
        assertPhysicalFailure(
            "finned-housing-legacy"
        )
    }

    @Test
    fun `should reject physically invalid perforated housing`() {
        assertPhysicalFailure(
            "perforated-housing-legacy"
        )
    }

    @Test
    fun `should reject physically invalid forced cooling`() {
        assertPhysicalFailure(
            "forced-cooling-legacy"
        )
    }

    // ---------------------------------------------------------
    // Invalid model payloads
    // ---------------------------------------------------------

    @Test
    fun `should reject empty sealed housing payload`() {
        assertInvalidPayload(
            CalculationFixtures.sealedHousing
        )
    }

    @Test
    fun `should reject empty internal mixing payload`() {
        assertInvalidPayload(
            CalculationFixtures.internalMixing
        )
    }

    @Test
    fun `should reject empty external cooling payload`() {
        assertInvalidPayload(
            CalculationFixtures.externalCooling
        )
    }

    @Test
    fun `should reject empty finned housing payload`() {
        assertInvalidPayload(
            CalculationFixtures.finnedHousing
        )
    }

    @Test
    fun `should reject empty perforated housing payload`() {
        assertInvalidPayload(
            CalculationFixtures.perforatedHousing
        )
    }

    @Test
    fun `should reject empty forced cooling payload`() {
        assertInvalidPayload(
            CalculationFixtures.forcedCooling
        )
    }

    // ---------------------------------------------------------
    // Model and schema compatibility
    // ---------------------------------------------------------

    @Test
    fun `should reject incompatible model versions`() {

        val runtime = CliBootstrap.createDefault()

        for (fixture in CalculationFixtures.primary) {

            val execution = execute(
                runtime = runtime,
                request = fixture.requestJson(
                    requestedModelVersion = "99.0.0"
                )
            )

            assertFailure(
                execution = execution,
                expectedExit = CliExitCode.INVALID_REQUEST,
                expectedStage = "dispatch",
                expectedCode = "MODEL_VERSION_MISMATCH",
                expectedMessage =
                    "Requested model version does not match"
            )
        }
    }

    @Test
    fun `should reject incompatible input schema identifiers`() {

        val runtime = CliBootstrap.createDefault()

        for (fixture in CalculationFixtures.primary) {

            val execution = execute(
                runtime = runtime,
                request = fixture.requestJson(
                    requestedSchemaId =
                        "thermora.incompatible.input"
                )
            )

            assertFailure(
                execution = execution,
                expectedExit = CliExitCode.INVALID_REQUEST,
                expectedStage = "dispatch",
                expectedCode = "INPUT_SCHEMA_MISMATCH",
                expectedMessage =
                    "Input schema ID does not match"
            )
        }
    }

    @Test
    fun `should reject incompatible input schema versions`() {

        val runtime = CliBootstrap.createDefault()

        for (fixture in CalculationFixtures.primary) {

            val execution = execute(
                runtime = runtime,
                request = fixture.requestJson(
                    requestedSchemaVersion = 99
                )
            )

            assertFailure(
                execution = execution,
                expectedExit = CliExitCode.INVALID_REQUEST,
                expectedStage = "dispatch",
                expectedCode = "UNSUPPORTED_INPUT_SCHEMA",
                expectedMessage =
                    "Input schema version is not supported"
            )
        }
    }

    // ---------------------------------------------------------
    // Deterministic execution
    // ---------------------------------------------------------

    @Test
    fun `sealed housing calculation should be deterministic`() {
        assertDeterministic(
            CalculationFixtures.sealedHousing
        )
    }

    @Test
    fun `internal mixing calculation should be deterministic`() {
        assertDeterministic(
            CalculationFixtures.internalMixing
        )
    }

    @Test
    fun `external cooling calculation should be deterministic`() {
        assertDeterministic(
            CalculationFixtures.externalCooling
        )
    }

    @Test
    fun `finned housing calculation should be deterministic`() {
        assertDeterministic(
            CalculationFixtures.finnedHousing
        )
    }

    @Test
    fun `perforated housing calculation should be deterministic`() {
        assertDeterministic(
            CalculationFixtures.perforatedHousing
        )
    }

    @Test
    fun `forced cooling calculation should be deterministic`() {
        assertDeterministic(
            CalculationFixtures.forcedCooling
        )
    }

    // ---------------------------------------------------------
    // Independent numerical regression
    // ---------------------------------------------------------

    @Test
    fun `internal mixing should retain reference temperatures`() {

        val fixture = CalculationFixtures.internalMixing

        val response = assertSuccess(
            execution = execute(
                request = fixture.requestJson()
            ),
            fixture = fixture
        )

        val payload = extractPayload(response)

        assertTemperature(
            payload,
            "enclosureTemperature",
            323.872614
        )

        assertTemperature(
            payload,
            "heatedZoneTemperature",
            337.282435
        )

        assertTemperature(
            payload,
            "internalAirTemperature",
            330.577525
        )

        assertTemperature(
            payload,
            "elementTemperature",
            338.075220
        )

        assertTemperature(
            payload,
            "junctionTemperature",
            344.157435
        )
    }

    @Test
    fun `finned housing should retain reference temperatures`() {

        val fixture = CalculationFixtures.finnedHousing

        val response = assertSuccess(
            execution = execute(
                request = fixture.requestJson()
            ),
            fixture = fixture
        )

        val finalResults = asObject(
            extractPayload(response)["finalResults"]
        )

        assertTemperature(
            finalResults,
            "enclosureTemperature",
            320.630984
        )

        assertTemperature(
            finalResults,
            "heatedZoneTemperature",
            340.144911
        )

        assertTemperature(
            finalResults,
            "internalAirTemperature",
            330.387948
        )

        assertTemperature(
            finalResults,
            "elementTemperature",
            341.031152
        )

        assertTemperature(
            finalResults,
            "junctionTemperature",
            347.906152
        )
    }

    // ---------------------------------------------------------
    // Non-converged calculation semantics
    // ---------------------------------------------------------

    @Test
    fun `minimal forced cooling should preserve non-convergence`() {
        assertNonConvergence(
            CalculationFixtures.forcedCooling
        )
    }

    @Test
    fun `full forced cooling should preserve non-convergence`() {
        assertNonConvergence(
            fixtureFor(
                "forced-cooling-legacy",
                "InputFull.json"
            )
        )
    }

    @Test
    fun `reversed forced cooling should preserve non-convergence`() {
        assertNonConvergence(
            fixtureFor(
                "forced-cooling-legacy",
                "InputReversed.json"
            )
        )
    }

    // ---------------------------------------------------------
    // Request identity and operation isolation
    // ---------------------------------------------------------

    @Test
    fun `should preserve distinct request identifiers`() {

        val runtime = CliBootstrap.createDefault()

        for ((index, fixture) in
        CalculationFixtures.primary.withIndex()
        ) {

            val requestId = "integration-request-$index"

            val execution = execute(
                runtime = runtime,
                request = fixture.requestJson(
                    requestId = requestId
                )
            )

            assertSuccess(
                execution = execution,
                fixture = fixture,
                expectedRequestId = requestId
            )
        }
    }

    @Test
    fun `failed calculation should not affect next calculation`() {

        val runtime = CliBootstrap.createDefault()

        for (invalid in
        CalculationFixtures.physicallyInvalid
        ) {

            val fixture = invalid.fixture

            val failure = execute(
                runtime = runtime,
                request = fixture.requestJson(
                    payload = invalid.loadPayload()
                )
            )

            assertFailure(
                execution = failure,
                expectedExit =
                    CliExitCode.CALCULATION_FAILED,
                expectedStage = "calculation",
                expectedCode = "CALCULATION_FAILED",
                expectedMessage =
                    "Calculation could not be completed"
            )

            val success = execute(
                runtime = runtime,
                request = fixture.requestJson()
            )

            assertSuccess(
                execution = success,
                fixture = fixture
            )
        }
    }

    @Test
    fun `should isolate sequential model calculations`() {

        val runtime = CliBootstrap.createDefault()

        val initialResponses =
            CalculationFixtures.primary.associateWith {
                    fixture ->

                execute(
                    runtime = runtime,
                    request = fixture.requestJson()
                ).also {
                    assertSuccess(it, fixture)
                }.stdout
            }

        for (fixture in
        CalculationFixtures.primary.reversed()
        ) {

            val execution = execute(
                runtime = runtime,
                request = fixture.requestJson()
            )

            assertSuccess(
                execution = execution,
                fixture = fixture
            )

            assertContentEquals(
                initialResponses.getValue(fixture),
                execution.stdout,
                fixture.modelId
            )
        }
    }

    // ---------------------------------------------------------
    // Assertion helpers
    // ---------------------------------------------------------

    private fun assertSuccessfulCalculation(
        fixture: CalculationFixtures.Fixture
    ) {

        val execution = execute(
            request = fixture.requestJson()
        )

        assertSuccess(
            execution = execution,
            fixture = fixture
        )
    }

    private fun assertCoreEquivalence(
        fixture: CalculationFixtures.Fixture
    ) {

        // Separate runtime instances intentionally.
        val cliRuntime = CliBootstrap.createDefault()
        val referenceRuntime = CliBootstrap.createDefault()

        val response = assertSuccess(
            execution = execute(
                runtime = cliRuntime,
                request = fixture.requestJson()
            ),
            fixture = fixture
        )

        val binding = referenceRuntime.bindings
            .all()
            .single {
                it.descriptor.id.value == fixture.modelId
            }

        assertTypedCoreEquivalence(
            runtime = referenceRuntime,
            binding = binding,
            fixture = fixture,
            response = response
        )
    }

    private fun <I : CalculationInput, O : CalculationOutput>
            assertTypedCoreEquivalence(
        runtime: CliRuntime,
        binding: ModelBinding<I, O>,
        fixture: CalculationFixtures.Fixture,
        response: Map<String, Any?>
    ) {

        val inputPayload = SnapshotPayload(
            schema = binding.inputSchema,
            content = fixture.loadPayload()
        )

        val decodedInput = assertIs<
                SnapshotCodecResult.Success<I>
                >(
            binding.inputCodec.decode(inputPayload)
        ).value

        val referenceResult = assertIs<
                CalculationResult.Success<O>
                >(
            runtime.calculations.calculate(
                modelId = binding.descriptor.id,
                input = decodedInput,
                expectedOutputType = binding.model.outputType,
                failures = FailureScope()
            )
        )

        val encodedReference = assertIs<
                SnapshotCodecResult.Success<SnapshotPayload>
                >(
            binding.outputCodec.encode(
                referenceResult.value
            )
        ).value

        val actualPayload = extractPayload(response)

        assertEquals(
            parseObject(encodedReference.content),
            actualPayload,
            "CLI output differs from Core: ${fixture.modelId}"
        )

        assertEquals(
            fixture.expectedWarningCodes,
            referenceResult.diagnostics.map { it.code },
            fixture.modelId
        )

        // Verify that the actual wire payload can be decoded
        // using the real model output codec.
        val decodedOutput = assertIs<
                SnapshotCodecResult.Success<O>
                >(
            binding.outputCodec.decode(
                SnapshotPayload(
                    schema = binding.outputSchema,
                    content = extractRawPayload(response)
                )
            )
        ).value

        val reencodedOutput = assertIs<
                SnapshotCodecResult.Success<SnapshotPayload>
                >(
            binding.outputCodec.encode(decodedOutput)
        ).value

        assertEquals(
            parseObject(encodedReference.content),
            parseObject(reencodedOutput.content),
            "Output round-trip differs: ${fixture.modelId}"
        )
    }

    private fun assertPhysicalFailure(
        modelId: String
    ) {

        val invalid = CalculationFixtures.physicallyInvalid
            .single {
                it.fixture.modelId == modelId
            }

        val response = assertFailure(
            execution = execute(
                request = invalid.fixture.requestJson(
                    payload = invalid.loadPayload()
                )
            ),
            expectedExit =
                CliExitCode.CALCULATION_FAILED,
            expectedStage = "calculation",
            expectedCode = "CALCULATION_FAILED",
            expectedMessage =
                "Calculation could not be completed"
        )

        val diagnostics = asArray(
            response["diagnostics"]
        ).map(::asObject)

        assertTrue(
            diagnostics.any {
                it["severity"] == "error" &&
                        it["code"] ==
                        invalid.expectedDiagnosticCode
            },
            "Expected diagnostic not found: " +
                    invalid.expectedDiagnosticCode
        )
    }

    private fun assertInvalidPayload(
        fixture: CalculationFixtures.Fixture
    ) {

        val response = assertFailure(
            execution = execute(
                request = fixture.requestJson(
                    payload = "{}"
                )
            ),
            expectedExit = CliExitCode.INVALID_REQUEST,
            expectedStage = "input",
            expectedCode = "INVALID_INPUT_PAYLOAD",
            expectedMessage =
                "Invalid model input payload"
        )

        assertTrue(
            asArray(response["diagnostics"]).isEmpty()
        )
    }

    private fun assertDeterministic(
        fixture: CalculationFixtures.Fixture
    ) {

        val runtime = CliBootstrap.createDefault()

        val request = fixture.requestJson()

        val first = execute(
            runtime = runtime,
            request = request
        )

        assertSuccess(first, fixture)

        repeat(3) {

            val next = execute(
                runtime = runtime,
                request = request
            )

            assertSuccess(next, fixture)

            assertContentEquals(
                first.stdout,
                next.stdout,
                "Non-deterministic output: ${fixture.modelId}"
            )
        }
    }

    private fun assertNonConvergence(
        fixture: CalculationFixtures.Fixture
    ) {

        val response = assertSuccess(
            execution = execute(
                request = fixture.requestJson()
            ),
            fixture = fixture
        )

        val diagnostics = asArray(
            response["diagnostics"]
        ).map(::asObject)

        assertTrue(
            diagnostics.any {
                it["severity"] == "warning" &&
                        it["code"] ==
                        "FORCED_COOLING_NOT_CONVERGED"
            }
        )

        val payload = extractPayload(response)

        assertIs<Map<*, *>>(payload["convergence"])
        assertIs<Map<*, *>>(payload["nextStep"])
        assertTrue(payload.containsKey("finalResults"))
    }

    private fun assertTemperature(
        parent: Map<String, Any?>,
        field: String,
        expectedKelvin: Double
    ) {

        val temperature = asObject(parent[field])

        val kelvin = assertIs<Number>(
            temperature["kelvin"]
        ).toDouble()

        assertTrue(kelvin.isFinite())

        assertEquals(
            expected = expectedKelvin,
            actual = kelvin,
            absoluteTolerance = 1e-5,
            message = field
        )
    }

    private fun assertSuccess(
        execution: Execution,
        fixture: CalculationFixtures.Fixture,
        expectedRequestId: String =
            "calculation-integration-001"
    ): Map<String, Any?> {

        assertEquals(
            CliExitCode.SUCCESS,
            execution.exitCode,
            fixture.modelId
        )

        val response = parseResponse(execution)

        assertEquals(
            setOf(
                "protocolVersion",
                "requestId",
                "status",
                "data",
                "diagnostics"
            ),
            response.keys
        )

        assertEquals(
            1,
            asInt(response["protocolVersion"])
        )

        assertEquals(
            expectedRequestId,
            response["requestId"]
        )

        assertEquals(
            "success",
            response["status"]
        )

        assertFalse(response.containsKey("error"))

        val data = asObject(response["data"])

        assertEquals(
            setOf(
                "modelId",
                "modelVersion",
                "output"
            ),
            data.keys
        )

        assertEquals(
            fixture.modelId,
            data["modelId"]
        )

        assertEquals(
            fixture.modelVersion,
            data["modelVersion"]
        )

        val output = asObject(data["output"])

        assertEquals(
            setOf(
                "schemaId",
                "schemaVersion",
                "payload"
            ),
            output.keys
        )

        assertEquals(
            fixture.outputSchemaId,
            output["schemaId"]
        )

        assertEquals(
            fixture.schemaVersion,
            asInt(output["schemaVersion"])
        )

        assertTrue(
            asObject(output["payload"]).isNotEmpty()
        )

        val diagnostics = asArray(
            response["diagnostics"]
        ).map(::asObject)

        assertEquals(
            fixture.expectedWarningCodes,
            diagnostics.map { it["code"] },
            fixture.modelId
        )

        for (diagnostic in diagnostics) {

            assertEquals(
                "warning",
                diagnostic["severity"]
            )

            assertTrue(
                assertIs<String>(
                    diagnostic["message"]
                ).isNotBlank()
            )
        }

        return response
    }

    private fun assertFailure(
        execution: Execution,
        expectedExit: CliExitCode,
        expectedStage: String,
        expectedCode: String,
        expectedMessage: String,
        expectedRequestId: String =
            "calculation-integration-001"
    ): Map<String, Any?> {

        assertEquals(
            expectedExit,
            execution.exitCode
        )

        val response = parseResponse(execution)

        assertEquals(
            setOf(
                "protocolVersion",
                "requestId",
                "status",
                "error",
                "diagnostics"
            ),
            response.keys
        )

        assertEquals(
            1,
            asInt(response["protocolVersion"])
        )

        assertEquals(
            expectedRequestId,
            response["requestId"]
        )

        assertEquals(
            "failure",
            response["status"]
        )

        assertFalse(response.containsKey("data"))

        val error = asObject(response["error"])

        assertEquals(
            setOf(
                "stage",
                "code",
                "message"
            ),
            error.keys
        )

        assertEquals(
            expectedStage,
            error["stage"]
        )

        assertEquals(
            expectedCode,
            error["code"]
        )

        assertEquals(
            expectedMessage,
            error["message"]
        )

        assertIs<List<*>>(
            response["diagnostics"]
        )

        return response
    }

    // ---------------------------------------------------------
    // Real CLI command execution
    // ---------------------------------------------------------

    private data class Execution(
        val exitCode: CliExitCode,
        val stdout: ByteArray,
        val stderr: ByteArray
    )

    private fun execute(
        request: String,
        runtime: CliRuntime =
            CliBootstrap.createDefault()
    ): Execution {

        val input = ByteArrayInputStream(
            request.toByteArray(Charsets.UTF_8)
        )

        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()

        val exitCode = PrintStream(
            stderr,
            true,
            Charsets.UTF_8
        ).use { errorOutput ->

            val errorReporter = SafeErrorReporter(errorOutput)
            val writer = MachineResponseWriter(
                output = stdout,
                errorReporter = errorReporter
            )

            val dispatcher = CommandDispatcher(

                parser = CommandParser(),

                handlers = mapOf(

                    CliCommand.CALCULATE to
                            CommandHandler { arguments ->

                                CalculateCommandHandler(
                                    input = input,
                                    requestPreparer =
                                        RequestPreparer(
                                            bindings =
                                                runtime.bindings
                                        ),
                                    calculationExecutor =
                                        runtime.calculations,
                                    responseWriter = writer
                                ).execute(arguments)
                            }
                ),

                errorHandler =
                    StandardCommandErrorHandler(
                        errorReporter
                    )
            )

            dispatcher.dispatch(
                arrayOf("calculate")
            )
        }

        return Execution(
            exitCode = exitCode,
            stdout = stdout.toByteArray(),
            stderr = stderr.toByteArray()
        )
    }

    // ---------------------------------------------------------
    // Independent wire protocol verification
    // ---------------------------------------------------------

    private fun parseResponse(
        execution: Execution
    ): Map<String, Any?> {

        assertTrue(
            execution.stderr.isEmpty(),
            execution.stderr.toString(Charsets.UTF_8)
        )

        val bytes = execution.stdout

        assertTrue(bytes.isNotEmpty())

        assertTrue(
            bytes.size <= 2 * 1024 * 1024
        )

        assertEquals(
            10.toByte(),
            bytes.last()
        )

        assertEquals(
            1,
            bytes.count { it == 10.toByte() }
        )

        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(
                CodingErrorAction.REPORT
            )
            .onUnmappableCharacter(
                CodingErrorAction.REPORT
            )

        val text = decoder.decode(
            ByteBuffer.wrap(bytes)
        ).toString()

        assertFalse(
            text.startsWith('\uFEFF')
        )

        assertTrue(
            text.startsWith("{")
        )

        return parseObject(text)
    }

    private fun parseObject(
        json: String
    ): Map<String, Any?> {

        jsonFactory.createParser(json).use { parser ->

            assertEquals(
                JsonToken.START_OBJECT,
                parser.nextToken()
            )

            val result = asObject(
                readJsonValue(parser)
            )

            assertNull(
                parser.nextToken(),
                "Unexpected content after JSON root"
            )

            return result
        }
    }

    private fun readJsonValue(
        parser: JsonParser
    ): Any? {

        return when (parser.currentToken()) {

            JsonToken.START_OBJECT -> {

                val result =
                    linkedMapOf<String, Any?>()

                while (
                    parser.nextToken() !=
                    JsonToken.END_OBJECT
                ) {

                    assertEquals(
                        JsonToken.FIELD_NAME,
                        parser.currentToken()
                    )

                    val name = assertNotNull(
                        parser.currentName()
                    )

                    assertFalse(
                        result.containsKey(name)
                    )

                    assertNotNull(
                        parser.nextToken()
                    )

                    result[name] =
                        readJsonValue(parser)
                }

                result
            }

            JsonToken.START_ARRAY -> {

                val result = mutableListOf<Any?>()

                while (
                    parser.nextToken() !=
                    JsonToken.END_ARRAY
                ) {

                    assertNotNull(
                        parser.currentToken()
                    )

                    result.add(
                        readJsonValue(parser)
                    )
                }

                result
            }

            JsonToken.VALUE_STRING ->
                parser.text

            JsonToken.VALUE_NUMBER_INT,
            JsonToken.VALUE_NUMBER_FLOAT ->
                parser.decimalValue.stripTrailingZeros()

            JsonToken.VALUE_TRUE ->
                true

            JsonToken.VALUE_FALSE ->
                false

            JsonToken.VALUE_NULL ->
                null

            else -> error(
                "Unexpected JSON token: " +
                        parser.currentToken()
            )
        }
    }

    private fun extractPayload(
        response: Map<String, Any?>
    ): Map<String, Any?> {

        val data = asObject(response["data"])
        val output = asObject(data["output"])

        return asObject(output["payload"])
    }

    private fun extractRawPayload(
        response: Map<String, Any?>
    ): String {

        val output = ByteArrayOutputStream()

        jsonFactory.createGenerator(output).use {
                generator ->

            fun writeValue(value: Any?) {

                when (value) {

                    null ->
                        generator.writeNull()

                    is String ->
                        generator.writeString(value)

                    is Boolean ->
                        generator.writeBoolean(value)

                    is java.math.BigDecimal ->
                        generator.writeNumber(value)

                    is Map<*, *> -> {

                        generator.writeStartObject()

                        for ((key, item) in value) {

                            generator.writeFieldName(
                                assertIs<String>(key)
                            )

                            writeValue(item)
                        }

                        generator.writeEndObject()
                    }

                    is List<*> -> {

                        generator.writeStartArray()

                        for (item in value) {
                            writeValue(item)
                        }

                        generator.writeEndArray()
                    }

                    else -> error(
                        "Unsupported JSON value: $value"
                    )
                }
            }

            writeValue(
                extractPayload(response)
            )
        }

        return output.toString(Charsets.UTF_8)
    }

    @Suppress("UNCHECKED_CAST")
    private fun asObject(
        value: Any?
    ): Map<String, Any?> =
        assertIs<Map<*, *>>(value)
                as Map<String, Any?>

    private fun asArray(
        value: Any?
    ): List<*> =
        assertIs<List<*>>(value)

    private fun asInt(
        value: Any?
    ): Int =
        assertIs<java.math.BigDecimal>(
            value
        ).intValueExact()

    private fun fixtureFor(
        modelId: String,
        resourceSuffix: String
    ): CalculationFixtures.Fixture =
        CalculationFixtures.all.single {
            it.modelId == modelId &&
                    it.resourcePath.endsWith(
                        resourceSuffix
                    )
        }
}
