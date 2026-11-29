package com.thermora.cli.testing

internal object CalculationFixtures {

    internal data class Fixture(
        val modelId: String,
        val resourcePath: String,
        val expectedWarningCodes: List<String>,
        val modelVersion: String = "1.0.0",
        val schemaVersion: Int = 1
    ) {

        val inputSchemaId: String
            get() = "thermora.${modelId.removeSuffix("-legacy")}.legacy.input"

        val outputSchemaId: String
            get() = "thermora.${modelId.removeSuffix("-legacy")}.legacy.output"

        fun loadPayload(): String =
            requireNotNull(
                CalculationFixtures::class.java
                    .getResourceAsStream(resourcePath)
            ) {
                "Calculation fixture not found: $resourcePath"
            }.bufferedReader(Charsets.UTF_8).use {
                it.readText()
            }

        fun requestJson(
            requestId: String = "calculation-integration-001",
            payload: String = loadPayload(),
            requestedModelVersion: String = modelVersion,
            requestedSchemaId: String = inputSchemaId,
            requestedSchemaVersion: Int = schemaVersion
        ): String = """
            {
                "protocolVersion": 1,
                "requestId": "$requestId",
                "modelId": "$modelId",
                "modelVersion": "$requestedModelVersion",
                "input": {
                    "schemaId": "$requestedSchemaId",
                    "schemaVersion": $requestedSchemaVersion,
                    "payload": $payload
                }
            }
        """.trimIndent()
    }

    val sealedHousing = Fixture(
        modelId = "sealed-housing-legacy",
        resourcePath =
            "/model-v1/SealedHousingLegacyInputMinimal.json",
        expectedWarningCodes = listOf(
            "SEALED_LEGACY_APPLICABILITY_UNKNOWN"
        )
    )

    val internalMixing = Fixture(
        modelId = "internal-mixing-legacy",
        resourcePath =
            "/calculation-v1/InternalMixingLegacyInputValid.json",
        expectedWarningCodes = listOf(
            "INTERNAL_MIXING_LEGACY_APPLICABILITY_UNKNOWN",
            "INTERNAL_MIXING_LEGACY_JUNCTION_USES_ZONE"
        )
    )

    val externalCooling = Fixture(
        modelId = "external-cooling-legacy",
        resourcePath =
            "/model-v1/ExternalCoolingLegacyInputMinimal.json",
        expectedWarningCodes = listOf(
            "EXTERNAL_COOLING_LEGACY_APPLICABILITY_UNKNOWN"
        )
    )

    val finnedHousing = Fixture(
        modelId = "finned-housing-legacy",
        resourcePath =
            "/calculation-v1/FinnedHousingLegacyInputValid.json",
        expectedWarningCodes = listOf(
            "FINNED_HOUSING_LEGACY_APPLICABILITY_UNKNOWN",
            "FINNED_HOUSING_LEGACY_FIXED_CORRELATIONS"
        )
    )

    val perforatedHousing = Fixture(
        modelId = "perforated-housing-legacy",
        resourcePath =
            "/model-v1/PerforatedHousingLegacyInputMinimal.json",
        expectedWarningCodes = listOf(
            "PERFORATED_HOUSING_LEGACY_CORRELATIONS"
        )
    )

    val forcedCooling = Fixture(
        modelId = "forced-cooling-legacy",
        resourcePath =
            "/model-v1/ForcedCoolingLegacyInputMinimal.json",
        expectedWarningCodes = listOf(
            "FORCED_COOLING_LEGACY_CORRELATIONS",
            "FORCED_COOLING_NOT_CONVERGED"
        )
    )

    val primary: List<Fixture> = listOf(
        sealedHousing,
        internalMixing,
        externalCooling,
        finnedHousing,
        perforatedHousing,
        forcedCooling
    )

    val all: List<Fixture> = primary + listOf(

        perforatedHousing.copy(
            resourcePath =
                "/model-v1/PerforatedHousingLegacyInputFull.json"
        ),

        perforatedHousing.copy(
            resourcePath =
                "/model-v1/PerforatedHousingLegacyInputReversed.json"
        ),

        forcedCooling.copy(
            resourcePath =
                "/model-v1/ForcedCoolingLegacyInputFull.json"
        ),

        forcedCooling.copy(
            resourcePath =
                "/model-v1/ForcedCoolingLegacyInputReversed.json"
        )
    )

    internal data class InvalidFixture(
        val fixture: Fixture,
        val expectedDiagnosticCode: String,
        val payloadProvider: () -> String
    ) {

        fun loadPayload(): String = payloadProvider()
    }

    val physicallyInvalid: List<InvalidFixture> = listOf(

        InvalidFixture(
            fixture = sealedHousing,
            expectedDiagnosticCode =
                "SEALED_LEGACY_INVALID_HEAT_TRANSFER_INPUT",
            payloadProvider = {
                sealedHousing.copy(
                    resourcePath =
                        "/model-v1/SealedHousingLegacyInputFull.json"
                ).loadPayload()
            }
        ),

        InvalidFixture(
            fixture = internalMixing,
            expectedDiagnosticCode =
                "INCONSISTENT_ENCLOSURE_TEMPERATURE",
            payloadProvider = {
                internalMixing.copy(
                    resourcePath =
                        "/model-v1/InternalMixingLegacyInputFull.json"
                ).loadPayload()
            }
        ),

        InvalidFixture(
            fixture = externalCooling,
            expectedDiagnosticCode =
                "EXTERNAL_COOLING_INVALID_HEAT_TRANSFER_INPUT",
            payloadProvider = {
                externalCooling.copy(
                    resourcePath =
                        "/model-v1/ExternalCoolingLegacyInputFull.json"
                ).loadPayload()
            }
        ),

        InvalidFixture(
            fixture = finnedHousing,
            expectedDiagnosticCode =
                "FINNED_HOUSING_INVALID_EXTERNAL_PROBES",
            payloadProvider = {
                finnedHousing.copy(
                    resourcePath =
                        "/model-v1/FinnedHousingLegacyInputFull.json"
                ).loadPayload()
            }
        ),

        InvalidFixture(
            fixture = perforatedHousing,
            expectedDiagnosticCode =
                "PERFORATED_HOUSING_INVALID_INPUT",
            payloadProvider = {
                replaceExactlyOnce(
                    source = perforatedHousing.loadPayload(),
                    original = "337.1",
                    replacement = "320.9"
                )
            }
        ),

        InvalidFixture(
            fixture = forcedCooling,
            expectedDiagnosticCode =
                "FORCED_COOLING_INVALID_INPUT",
            payloadProvider = {
                replaceExactlyOnce(
                    source = forcedCooling.loadPayload(),
                    original = "327.53",
                    replacement = "315.2"
                )
            }
        )
    )

    private fun replaceExactlyOnce(
        source: String,
        original: String,
        replacement: String
    ): String {

        val first = source.indexOf(original)

        check(first >= 0) {
            "Fixture value not found: $original"
        }

        check(
            source.indexOf(
                original,
                first + original.length
            ) == -1
        ) {
            "Fixture value is ambiguous: $original"
        }

        return source.replaceRange(
            first,
            first + original.length,
            replacement
        )
    }
}
