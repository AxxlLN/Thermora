package com.thermora.cli.command.handler

import com.thermora.cli.diagnostics.SafeErrorReporter
import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import com.thermora.application.ports.codec.SnapshotCodecResult
import com.thermora.application.ports.snapshot.SnapshotPayload
import com.thermora.calculation.api.metadata.CalculationModelId
import com.thermora.calculation.api.model.CalculationInput
import com.thermora.calculation.api.model.CalculationOutput
import com.thermora.calculation.api.validation.ValidationReport
import com.thermora.cli.binding.DefaultModelBindings
import com.thermora.cli.binding.ModelBinding
import com.thermora.cli.binding.ModelBindingRegistry
import com.thermora.cli.command.CliCommand
import com.thermora.cli.command.CommandDispatcher
import com.thermora.cli.command.CommandHandler
import com.thermora.cli.command.CommandParser
import com.thermora.cli.diagnostics.PublicDiagnosticPolicy
import com.thermora.cli.diagnostics.StandardCommandErrorHandler
import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.request.RequestPreparer
import com.thermora.cli.execution.response.MachineResponseWriter
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ValidateCommandIntegrationTest {

    private val registry = ModelBindingRegistry(
        DefaultModelBindings.create()
    )

    // ---------------------------------------------------------
    // External cooling
    // ---------------------------------------------------------

    @Test
    fun `validates external cooling full input`() {
        verifyFixture(EXTERNAL_COOLING, "Full")
    }

    @Test
    fun `validates external cooling minimal input`() {
        verifyFixture(EXTERNAL_COOLING, "Minimal")
    }

    @Test
    fun `validates external cooling reversed input`() {
        verifyFixture(EXTERNAL_COOLING, "Reversed")
    }

    // ---------------------------------------------------------
    // Finned housing
    // ---------------------------------------------------------

    @Test
    fun `validates finned housing full input`() {
        verifyFixture(FINNED_HOUSING, "Full")
    }

    @Test
    fun `validates finned housing minimal input`() {
        verifyFixture(FINNED_HOUSING, "Minimal")
    }

    @Test
    fun `validates finned housing reversed input`() {
        verifyFixture(FINNED_HOUSING, "Reversed")
    }

    // ---------------------------------------------------------
    // Forced cooling
    // ---------------------------------------------------------

    @Test
    fun `validates forced cooling full input`() {
        verifyFixture(FORCED_COOLING, "Full")
    }

    @Test
    fun `validates forced cooling minimal input`() {
        verifyFixture(FORCED_COOLING, "Minimal")
    }

    @Test
    fun `validates forced cooling reversed input`() {
        verifyFixture(FORCED_COOLING, "Reversed")
    }

    // ---------------------------------------------------------
    // Internal mixing
    // ---------------------------------------------------------

    @Test
    fun `validates internal mixing full input`() {
        verifyFixture(INTERNAL_MIXING, "Full")
    }

    @Test
    fun `validates internal mixing minimal input`() {
        verifyFixture(INTERNAL_MIXING, "Minimal")
    }

    @Test
    fun `validates internal mixing reversed input`() {
        verifyFixture(INTERNAL_MIXING, "Reversed")
    }

    // ---------------------------------------------------------
    // Perforated housing
    // ---------------------------------------------------------

    @Test
    fun `validates perforated housing full input`() {
        verifyFixture(PERFORATED_HOUSING, "Full")
    }

    @Test
    fun `validates perforated housing minimal input`() {
        verifyFixture(PERFORATED_HOUSING, "Minimal")
    }

    @Test
    fun `validates perforated housing reversed input`() {
        verifyFixture(PERFORATED_HOUSING, "Reversed")
    }

    // ---------------------------------------------------------
    // Sealed housing
    // ---------------------------------------------------------

    @Test
    fun `validates sealed housing full input`() {
        verifyFixture(SEALED_HOUSING, "Full")
    }

    @Test
    fun `validates sealed housing minimal input`() {
        verifyFixture(SEALED_HOUSING, "Minimal")
    }

    @Test
    fun `validates sealed housing reversed input`() {
        verifyFixture(SEALED_HOUSING, "Reversed")
    }

    // ---------------------------------------------------------
    // Registry completeness
    // ---------------------------------------------------------

    @Test
    fun `covers every registered model`() {

        assertEquals(6, registry.size)

        assertEquals(
            MODELS.map { it.modelId }.toSet(),
            registry.all()
                .map { it.descriptor.id.value }
                .toSet()
        )
    }

    // ---------------------------------------------------------
    // Invalid input payloads
    // ---------------------------------------------------------

    @Test
    fun `rejects empty external cooling payload`() {
        verifyEmptyPayload(EXTERNAL_COOLING)
    }

    @Test
    fun `rejects empty finned housing payload`() {
        verifyEmptyPayload(FINNED_HOUSING)
    }

    @Test
    fun `rejects empty forced cooling payload`() {
        verifyEmptyPayload(FORCED_COOLING)
    }

    @Test
    fun `rejects empty internal mixing payload`() {
        verifyEmptyPayload(INTERNAL_MIXING)
    }

    @Test
    fun `rejects empty perforated housing payload`() {
        verifyEmptyPayload(PERFORATED_HOUSING)
    }

    @Test
    fun `rejects empty sealed housing payload`() {
        verifyEmptyPayload(SEALED_HOUSING)
    }

    @Test
    fun `rejects unknown payload fields for every model`() {

        for (model in MODELS) {

            val binding = bindingFor(model)

            val original = loadFixture(
                model,
                "Full"
            ).trim()

            assertTrue(original.startsWith("{"))

            val payload =
                """{"__unexpected_cli_test_field__":true,""" +
                        original.substring(1)

            val requestId =
                "${model.modelId}-unknown-field"

            val result = execute(
                request(
                    binding = binding,
                    requestId = requestId,
                    payload = payload
                )
            )

            assertFailure(
                result = result,
                requestId = requestId,
                stage = "input",
                code = "INVALID_INPUT_PAYLOAD"
            )
        }
    }

    // ---------------------------------------------------------
    // Model and schema compatibility
    // ---------------------------------------------------------

    @Test
    fun `rejects incompatible model versions`() {

        for (model in MODELS) {

            val binding = bindingFor(model)

            val requestId =
                "${model.modelId}-wrong-version"

            val result = execute(
                request(
                    binding = binding,
                    requestId = requestId,
                    payload = loadFixture(model, "Full"),
                    modelVersion = "999.0.0"
                )
            )

            assertFailure(
                result = result,
                requestId = requestId,
                stage = "dispatch",
                code = "MODEL_VERSION_MISMATCH"
            )
        }
    }

    @Test
    fun `rejects unsupported input schema versions`() {

        for (model in MODELS) {

            val binding = bindingFor(model)

            val requestId =
                "${model.modelId}-wrong-schema-version"

            val result = execute(
                request(
                    binding = binding,
                    requestId = requestId,
                    payload = loadFixture(model, "Full"),
                    schemaVersion =
                        binding.inputSchema.version + 1
                )
            )

            assertFailure(
                result = result,
                requestId = requestId,
                stage = "dispatch",
                code = "UNSUPPORTED_INPUT_SCHEMA"
            )
        }
    }

    @Test
    fun `rejects output schema used as input`() {

        for (model in MODELS) {

            val binding = bindingFor(model)

            val requestId =
                "${model.modelId}-output-schema"

            val result = execute(
                request(
                    binding = binding,
                    requestId = requestId,
                    payload = loadFixture(model, "Full"),
                    schemaId = binding.outputSchema.id,
                    schemaVersion =
                        binding.outputSchema.version
                )
            )

            assertFailure(
                result = result,
                requestId = requestId,
                stage = "dispatch",
                code = "INPUT_SCHEMA_MISMATCH"
            )
        }
    }

    @Test
    fun `rejects foreign input schemas`() {

        for (model in MODELS) {

            val binding = bindingFor(model)

            for (foreignModel in MODELS) {

                if (foreignModel == model) {
                    continue
                }

                val foreignBinding =
                    bindingFor(foreignModel)

                val requestId =
                    "${model.modelId}-foreign-schema"

                val result = execute(
                    request(
                        binding = binding,
                        requestId = requestId,
                        payload = loadFixture(model, "Full"),
                        schemaId =
                            foreignBinding.inputSchema.id
                    )
                )

                assertFailure(
                    result = result,
                    requestId = requestId,
                    stage = "dispatch",
                    code = "INPUT_SCHEMA_MISMATCH"
                )
            }
        }
    }

    // ---------------------------------------------------------
    // Request field ordering
    // ---------------------------------------------------------

    @Test
    fun `validation is independent of envelope field order`() {

        for (model in MODELS) {

            val binding = bindingFor(model)

            val payload = loadFixture(
                model,
                "Full"
            )

            val requestId =
                "${model.modelId}-field-order"

            val original = execute(
                request(
                    binding = binding,
                    requestId = requestId,
                    payload = payload
                )
            )

            val reversed = execute(
                """
                {
                    "input":{
                        "payload":$payload,
                        "schemaVersion":${binding.inputSchema.version},
                        "schemaId":"${binding.inputSchema.id}"
                    },
                    "modelVersion":"${binding.descriptor.version}",
                    "modelId":"${binding.descriptor.id.value}",
                    "requestId":"$requestId",
                    "protocolVersion":1
                }
                """.trimIndent()
            )

            assertEquals(
                CliExitCode.SUCCESS,
                original.exitCode
            )

            assertEquals(
                original,
                reversed,
                model.modelId
            )
        }
    }

    @Test
    fun `full and reversed fixtures produce identical validation`() {

        for (model in MODELS) {

            val binding = bindingFor(model)

            val requestId =
                "${model.modelId}-payload-order"

            val full = execute(
                request(
                    binding = binding,
                    requestId = requestId,
                    payload = loadFixture(model, "Full")
                )
            )

            val reversed = execute(
                request(
                    binding = binding,
                    requestId = requestId,
                    payload = loadFixture(model, "Reversed")
                )
            )

            assertEquals(
                CliExitCode.SUCCESS,
                full.exitCode
            )

            assertEquals(
                full,
                reversed,
                model.modelId
            )
        }
    }

    // ---------------------------------------------------------
    // Determinism and operation isolation
    // ---------------------------------------------------------

    @Test
    fun `validation responses are deterministic`() {

        for (model in MODELS) {

            val binding = bindingFor(model)

            val request = request(
                binding = binding,
                requestId = "${model.modelId}-determinism",
                payload = loadFixture(model, "Full")
            )

            val baseline = execute(request)

            assertEquals(
                CliExitCode.SUCCESS,
                baseline.exitCode
            )

            repeat(5) {

                assertEquals(
                    baseline,
                    execute(request),
                    model.modelId
                )
            }
        }
    }

    @Test
    fun `failed operations do not affect subsequent validation`() {

        repeat(3) { iteration ->

            for (model in MODELS) {

                verifyEmptyPayload(model)

                for (variant in VARIANTS) {

                    verifyFixture(
                        model = model,
                        variant = variant,
                        requestId =
                            "${model.modelId}-$variant-$iteration"
                    )
                }
            }
        }
    }

    // ---------------------------------------------------------
// Physical validation semantics
// ---------------------------------------------------------

    @Test
    fun `physically invalid finned housing input returns successful response`() {

        val binding = bindingFor(FINNED_HOUSING)

        val payload = loadFixture(
            FINNED_HOUSING,
            "Full"
        )

        val requestId = "finned-physical-validation"

        val report = validateDirectly(
            binding,
            payload
        )

        assertFalse(report.isValid)

        assertTrue(
            report.diagnostics.any {
                it.code == "FINNED_HOUSING_INVALID_EXTERNAL_PROBES" &&
                        it.severity == DiagnosticSeverity.ERROR
            }
        )

        assertTrue(
            report.diagnostics.any {
                it.code == "FINNED_HOUSING_INVALID_WALL_CONFIGURATION" &&
                        it.severity == DiagnosticSeverity.ERROR
            }
        )

        val result = execute(
            request(
                binding = binding,
                requestId = requestId,
                payload = payload
            )
        )

        assertSuccess(
            result = result,
            binding = binding,
            requestId = requestId,
            report = report
        )

        assertEquals(
            CliExitCode.SUCCESS,
            result.exitCode
        )

        assertTrue(
            result.stdout.contains("\"isValid\":false")
        )

        assertFalse(
            result.stdout.contains("\"status\":\"failure\"")
        )
    }

    @Test
    fun `finned housing validation preserves warnings alongside errors`() {

        val binding = bindingFor(FINNED_HOUSING)

        val payload = loadFixture(
            FINNED_HOUSING,
            "Full"
        )

        val requestId = "finned-mixed-diagnostics"

        val report = validateDirectly(
            binding,
            payload
        )

        assertFalse(report.isValid)
        assertTrue(report.hasWarnings)

        assertTrue(
            report.diagnostics.any {
                it.code == "FINNED_HOUSING_INVALID_FIN_PACKING" &&
                        it.severity == DiagnosticSeverity.WARNING
            }
        )

        val result = execute(
            request(
                binding = binding,
                requestId = requestId,
                payload = payload
            )
        )

        assertSuccess(
            result = result,
            binding = binding,
            requestId = requestId,
            report = report
        )

        assertTrue(
            result.stdout.contains("\"isValid\":false")
        )

        assertTrue(
            result.stdout.contains("\"hasWarnings\":true")
        )
    }

    @Test
    fun `distinguishes physical validation errors from decoding failures`() {

        val binding = bindingFor(FINNED_HOUSING)

        val requestId = "validation-error-boundary"

        val payload = loadFixture(
            FINNED_HOUSING,
            "Full"
        )

        val report = validateDirectly(
            binding,
            payload
        )

        assertFalse(report.isValid)

        val physicalFailure = execute(
            request(
                binding = binding,
                requestId = requestId,
                payload = payload
            )
        )

        val decodingFailure = execute(
            request(
                binding = binding,
                requestId = requestId,
                payload = "{}"
            )
        )

        assertSuccess(
            result = physicalFailure,
            binding = binding,
            requestId = requestId,
            report = report
        )

        assertFailure(
            result = decodingFailure,
            requestId = requestId,
            stage = "input",
            code = "INVALID_INPUT_PAYLOAD"
        )

        assertEquals(
            CliExitCode.SUCCESS,
            physicalFailure.exitCode
        )

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            decodingFailure.exitCode
        )
    }

    @Test
    fun `sealed housing rejects incomplete heat transfer configuration`() {
        assertPhysicalValidationFailure(
            model = SEALED_HOUSING,
            expectedCode = "SEALED_LEGACY_INVALID_HEAT_TRANSFER_INPUT"
        )
    }

    @Test
    fun `internal mixing rejects inconsistent enclosure temperature`() {
        assertPhysicalValidationFailure(
            model = INTERNAL_MIXING,
            expectedCode = "INCONSISTENT_ENCLOSURE_TEMPERATURE"
        )
    }

    @Test
    fun `external cooling rejects incomplete heat transfer configuration`() {
        assertPhysicalValidationFailure(
            model = EXTERNAL_COOLING,
            expectedCode = "EXTERNAL_COOLING_INVALID_HEAT_TRANSFER_INPUT"
        )
    }

    @Test
    fun `perforated housing rejects inconsistent trial temperatures`() {
        assertPhysicalValidationFailure(
            model = PERFORATED_HOUSING,
            expectedCode = "PERFORATED_HOUSING_INVALID_INPUT",
            transform = { payload ->
                val original =
                    """"trialZoneTemperature":{"kelvin":337.1}"""

                val replacement =
                    """"trialZoneTemperature":{"kelvin":320.9}"""

                assertTrue(payload.contains(original))

                payload.replace(original, replacement)
            }
        )
    }

    @Test
    fun `forced cooling rejects inconsistent trial temperatures`() {
        assertPhysicalValidationFailure(
            model = FORCED_COOLING,
            expectedCode = "FORCED_COOLING_INVALID_INPUT",
            transform = { payload ->
                val original =
                    """"trialZoneTemperature":{"kelvin":327.53}"""

                val replacement =
                    """"trialZoneTemperature":{"kelvin":315.2}"""

                assertTrue(payload.contains(original))

                payload.replace(original, replacement)
            }
        )
    }

    // ---------------------------------------------------------
    // Direct model validation
    // ---------------------------------------------------------

    private fun <
            I : CalculationInput,
            O : CalculationOutput
            > validateDirectly(
        binding: ModelBinding<I, O>,
        payload: String
    ): ValidationReport {

        val decoded = assertIs<
                SnapshotCodecResult.Success<I>
                >(
            binding.inputCodec.decode(
                SnapshotPayload(
                    schema = binding.inputSchema,
                    content = payload
                )
            ),
            "Direct decoding failed for " +
                    binding.descriptor.id.value
        )

        return binding.model.validate(
            decoded.value
        )
    }

    // ---------------------------------------------------------
    // Fixture verification
    // ---------------------------------------------------------

    private fun verifyFixture(
        model: ModelFixture,
        variant: String,
        requestId: String =
            "${model.modelId}-$variant"
    ) {

        val binding = bindingFor(model)

        val payload = loadFixture(
            model,
            variant
        )

        val expected = validateDirectly(
            binding,
            payload
        )

        val result = execute(
            request(
                binding = binding,
                requestId = requestId,
                payload = payload
            )
        )

        assertSuccess(
            result = result,
            binding = binding,
            requestId = requestId,
            report = expected
        )
    }

    private fun assertPhysicalValidationFailure(
        model: ModelFixture,
        expectedCode: String,
        transform: (String) -> String = { it }
    ) {
        val binding = bindingFor(model)

        val originalPayload = loadFixture(
            model,
            "Full"
        )

        val payload = transform(originalPayload)

        val requestId =
            "${model.modelId}-physical-validation"

        val report = validateDirectly(
            binding,
            payload
        )

        assertFalse(
            report.isValid,
            "Expected physically invalid input for ${model.modelId}"
        )

        assertTrue(
            report.diagnostics.any {
                it.code == expectedCode &&
                        it.severity == DiagnosticSeverity.ERROR
            },
            "Expected diagnostic $expectedCode for ${model.modelId}"
        )

        val result = execute(
            request(
                binding = binding,
                requestId = requestId,
                payload = payload
            )
        )

        assertSuccess(
            result = result,
            binding = binding,
            requestId = requestId,
            report = report
        )

        assertEquals(
            CliExitCode.SUCCESS,
            result.exitCode
        )

        assertTrue(
            result.stdout.contains("\"isValid\":false")
        )

        assertFalse(
            result.stdout.contains("\"status\":\"failure\"")
        )
    }

    private fun verifyEmptyPayload(
        model: ModelFixture
    ) {

        val binding = bindingFor(model)

        val requestId =
            "${model.modelId}-empty"

        val result = execute(
            request(
                binding = binding,
                requestId = requestId,
                payload = "{}"
            )
        )

        assertFailure(
            result = result,
            requestId = requestId,
            stage = "input",
            code = "INVALID_INPUT_PAYLOAD"
        )
    }

    // ---------------------------------------------------------
    // Independent wire verification
    // ---------------------------------------------------------

    private fun assertSuccess(
        result: ExecutionResult,
        binding: ModelBinding<*, *>,
        requestId: String,
        report: ValidationReport
    ) {

        assertEquals(
            CliExitCode.SUCCESS,
            result.exitCode,
            result.stdout + result.stderr
        )

        val diagnostics =
            PublicDiagnosticPolicy.project(
                report.diagnostics
            )

        assertEquals(
            report.diagnostics.map { it.severity },
            diagnostics.map { it.severity }
        )

        assertWire(result) { parser ->

            parser.expect(JsonToken.START_OBJECT)

            parser.intField(
                "protocolVersion",
                1
            )

            parser.stringField(
                "requestId",
                requestId
            )

            parser.stringField(
                "status",
                "success"
            )

            parser.field("data")
            parser.expect(JsonToken.START_OBJECT)

            parser.stringField(
                "modelId",
                binding.descriptor.id.value
            )

            parser.stringField(
                "modelVersion",
                binding.descriptor.version
            )

            parser.booleanField(
                "isValid",
                report.diagnostics.none {
                    it.severity == DiagnosticSeverity.ERROR
                }
            )

            parser.booleanField(
                "hasWarnings",
                report.diagnostics.any {
                    it.severity == DiagnosticSeverity.WARNING
                }
            )

            parser.expect(JsonToken.END_OBJECT)

            parser.field("diagnostics")
            parser.expect(JsonToken.START_ARRAY)

            for (diagnostic in diagnostics) {

                assertDiagnostic(
                    parser,
                    diagnostic
                )
            }

            parser.expect(JsonToken.END_ARRAY)
            parser.expect(JsonToken.END_OBJECT)
        }
    }

    private fun assertFailure(
        result: ExecutionResult,
        requestId: String,
        stage: String,
        code: String
    ) {

        assertEquals(
            CliExitCode.INVALID_REQUEST,
            result.exitCode,
            result.stdout + result.stderr
        )

        assertWire(result) { parser ->

            parser.expect(JsonToken.START_OBJECT)

            parser.intField(
                "protocolVersion",
                1
            )

            parser.stringField(
                "requestId",
                requestId
            )

            parser.stringField(
                "status",
                "failure"
            )

            parser.field("error")
            parser.expect(JsonToken.START_OBJECT)

            parser.stringField(
                "stage",
                stage
            )

            parser.stringField(
                "code",
                code
            )

            parser.field("message")
            parser.expect(JsonToken.VALUE_STRING)

            assertTrue(parser.text.isNotBlank())

            parser.expect(JsonToken.END_OBJECT)

            parser.field("diagnostics")
            parser.expect(JsonToken.START_ARRAY)
            parser.expect(JsonToken.END_ARRAY)

            parser.expect(JsonToken.END_OBJECT)
        }
    }

    private fun assertDiagnostic(
        parser: JsonParser,
        diagnostic: Diagnostic
    ) {

        parser.expect(JsonToken.START_OBJECT)

        parser.stringField(
            "code",
            diagnostic.code
        )

        parser.stringField(
            "message",
            diagnostic.message
        )

        val severity = when (diagnostic.severity) {

            DiagnosticSeverity.INFO -> "info"

            DiagnosticSeverity.WARNING -> "warning"

            DiagnosticSeverity.ERROR -> "error"
        }

        parser.stringField(
            "severity",
            severity
        )

        parser.field("source")

        val source = diagnostic.source

        if (source == null) {

            parser.expect(JsonToken.VALUE_NULL)

        } else {

            parser.expect(JsonToken.VALUE_STRING)

            assertEquals(
                source,
                parser.text
            )
        }

        parser.field("details")
        parser.expect(JsonToken.START_OBJECT)

        val details =
            linkedMapOf<String, String>()

        while (
            parser.nextToken() != JsonToken.END_OBJECT
        ) {

            assertEquals(
                JsonToken.FIELD_NAME,
                parser.currentToken()
            )

            val name = assertNotNull(
                parser.currentName()
            )

            assertFalse(
                details.containsKey(name),
                "Duplicate diagnostic detail: $name"
            )

            parser.expect(JsonToken.VALUE_STRING)

            details[name] = parser.text
        }

        assertEquals(
            diagnostic.details,
            details
        )

        parser.expect(JsonToken.END_OBJECT)
    }

    private fun assertWire(
        result: ExecutionResult,
        verify: (JsonParser) -> Unit
    ) {

        assertEquals(
            "",
            result.stderr
        )

        assertTrue(
            result.stdout.endsWith("\n")
        )

        assertEquals(
            1,
            result.stdout.count { it == '\n' }
        )

        assertFalse(
            result.stdout.startsWith("\uFEFF")
        )

        JsonFactory()
            .createParser(result.stdout)
            .use { parser ->

                verify(parser)

                assertEquals(
                    null,
                    parser.nextToken(),
                    "Unexpected trailing JSON content"
                )
            }
    }

    // ---------------------------------------------------------
    // Independent JSON parser helpers
    // ---------------------------------------------------------

    private fun JsonParser.expect(
        token: JsonToken
    ) {

        assertEquals(
            token,
            nextToken()
        )
    }

    private fun JsonParser.field(
        name: String
    ) {

        expect(JsonToken.FIELD_NAME)

        assertEquals(
            name,
            currentName()
        )
    }

    private fun JsonParser.stringField(
        name: String,
        value: String
    ) {

        field(name)
        expect(JsonToken.VALUE_STRING)

        assertEquals(
            value,
            text
        )
    }

    private fun JsonParser.intField(
        name: String,
        value: Int
    ) {

        field(name)
        expect(JsonToken.VALUE_NUMBER_INT)

        assertEquals(
            value,
            intValue
        )
    }

    private fun JsonParser.booleanField(
        name: String,
        value: Boolean
    ) {

        field(name)

        expect(
            if (value) {
                JsonToken.VALUE_TRUE
            } else {
                JsonToken.VALUE_FALSE
            }
        )
    }

    // ---------------------------------------------------------
    // Command execution
    // ---------------------------------------------------------

    private fun execute(
        request: String
    ): ExecutionResult {

        val output = ByteArrayOutputStream()

        val errors = ByteArrayOutputStream()

        val errorOutput = PrintStream(
            errors,
            true,
            Charsets.UTF_8
        )

        val errorReporter = SafeErrorReporter(errorOutput)
        val responseWriter =
            MachineResponseWriter(
                output = output,
                errorReporter = errorReporter
            )

        val dispatcher = CommandDispatcher(

            parser = CommandParser(),

            handlers = mapOf(

                CliCommand.VALIDATE to
                        CommandHandler { arguments ->

                            ValidateCommandHandler(
                                input = request.byteInputStream(
                                    Charsets.UTF_8
                                ),
                                requestPreparer =
                                    RequestPreparer(
                                        bindings = registry
                                    ),
                                responseWriter =
                                    responseWriter
                            ).execute(arguments)
                        }
            ),

            errorHandler =
                StandardCommandErrorHandler(
                    errorReporter
                )
        )

        val exitCode = dispatcher.dispatch(
            arrayOf("validate")
        )

        return ExecutionResult(
            exitCode = exitCode,
            stdout = output.toString(Charsets.UTF_8),
            stderr = errors.toString(Charsets.UTF_8)
        )
    }

    // ---------------------------------------------------------
    // Request construction
    // ---------------------------------------------------------

    private fun request(
        binding: ModelBinding<*, *>,
        requestId: String,
        payload: String,
        modelVersion: String =
            binding.descriptor.version,
        schemaId: String =
            binding.inputSchema.id,
        schemaVersion: Int =
            binding.inputSchema.version
    ): String =
        """
        {
            "protocolVersion":1,
            "requestId":"$requestId",
            "modelId":"${binding.descriptor.id.value}",
            "modelVersion":"$modelVersion",
            "input":{
                "schemaId":"$schemaId",
                "schemaVersion":$schemaVersion,
                "payload":$payload
            }
        }
        """.trimIndent()

    // ---------------------------------------------------------
    // Real model fixtures
    // ---------------------------------------------------------

    private fun bindingFor(
        model: ModelFixture
    ): ModelBinding<*, *> =
        assertNotNull(
            registry.find(
                CalculationModelId(model.modelId)
            ),
            "Missing binding for ${model.modelId}"
        )

    private fun loadFixture(
        model: ModelFixture,
        variant: String
    ): String {

        val path =
            "/model-v1/${model.resourcePrefix}Input$variant.json"

        val resource = assertNotNull(
            javaClass.getResource(path),
            "Missing test fixture: $path"
        )

        return resource.readText(
            Charsets.UTF_8
        )
    }

    private data class ExecutionResult(
        val exitCode: CliExitCode,
        val stdout: String,
        val stderr: String
    )

    private data class ModelFixture(
        val modelId: String,
        val resourcePrefix: String
    )

    private companion object {

        val EXTERNAL_COOLING = ModelFixture(
            modelId = "external-cooling-legacy",
            resourcePrefix = "ExternalCoolingLegacy"
        )

        val FINNED_HOUSING = ModelFixture(
            modelId = "finned-housing-legacy",
            resourcePrefix = "FinnedHousingLegacy"
        )

        val FORCED_COOLING = ModelFixture(
            modelId = "forced-cooling-legacy",
            resourcePrefix = "ForcedCoolingLegacy"
        )

        val INTERNAL_MIXING = ModelFixture(
            modelId = "internal-mixing-legacy",
            resourcePrefix = "InternalMixingLegacy"
        )

        val PERFORATED_HOUSING = ModelFixture(
            modelId = "perforated-housing-legacy",
            resourcePrefix = "PerforatedHousingLegacy"
        )

        val SEALED_HOUSING = ModelFixture(
            modelId = "sealed-housing-legacy",
            resourcePrefix = "SealedHousingLegacy"
        )

        val MODELS = listOf(
            EXTERNAL_COOLING,
            FINNED_HOUSING,
            FORCED_COOLING,
            INTERNAL_MIXING,
            PERFORATED_HOUSING,
            SEALED_HOUSING
        )

        val VARIANTS = listOf(
            "Full",
            "Minimal",
            "Reversed"
        )
    }
}
