package com.thermora.cli.diagnostics

import java.util.Collections

/**
 * Approved public diagnostic catalog for Thermora Core v1.0.0.
 *
 * Contains only explicitly approved diagnostic representations.
 * Unknown codes are handled by PublicDiagnosticPolicy.
 */
internal object PublicDiagnosticCatalog {

    private const val SEALED = "sealed-housing-legacy"
    private const val INTERNAL = "internal-mixing-legacy"
    private const val EXTERNAL = "external-cooling-legacy"
    private const val FINNED = "finned-housing-legacy"
    private const val FORCED = "forced-cooling-legacy"
    private const val PERFORATED = "perforated-housing-legacy"

    private const val FINNED_SHEET = "Оребрение герметичного корпуса"
    private const val FORCED_SHEET = "Продуваемый корпус"
    private const val PERFORATED_SHEET = "Перфорированный корпус"

    private val rules = rulesOf(

        // Calculation engine and registry

        "CALCULATION_MODEL_NOT_FOUND" to sanitize(
            "Calculation model was not found."
        ),

        "CALCULATION_INPUT_TYPE_MISMATCH" to sanitize(
            "Calculation input type is incompatible."
        ),

        "CALCULATION_OUTPUT_TYPE_MISMATCH" to sanitize(
            "Calculation output type is incompatible."
        ),

        "CALCULATION_EXECUTION_FAILED" to sanitize(
            "Calculation could not be completed."
        ),

        "CALCULATION_INVALID_OUTPUT" to sanitize(
            "Calculation returned invalid output."
        ),

        "CALCULATION_MODEL_ALREADY_REGISTERED" to sanitize(
            "Calculation model is already registered."
        ),

        // Generic validation rules

        "NOT_POSITIVE_NUMBER" to sanitize(
            "A value must be finite and positive."
        ),

        "NON_FINITE_NUMBER" to sanitize(
            "A value must be finite."
        ),

        "OUT_OF_RANGE" to sanitize(
            "A value is outside the permitted range."
        ),

        // Shared sealed housing and internal mixing diagnostics

        "INVALID_TOTAL_POWER" to preserve(
            content(
                "Total dissipated power must be positive and finite",
                SEALED
            ),
            content(
                "totalPower must be positive and finite",
                INTERNAL
            )
        ),

        "INVALID_ELEMENT_AREA" to preserve(
            content(
                "Element with radiator area must be positive and have area dimension",
                SEALED
            ),
            content(
                "Element with radiator must have area dimension",
                INTERNAL
            ),
            content(
                "elementWithRadiatorArea must be positive and finite",
                INTERNAL
            )
        ),

        // Sealed housing legacy

        "SEALED_LEGACY_INVALID_HEAT_TRANSFER_INPUT" to preserve(
            content(
                "Invalid explicit heat transfer parameters",
                "heatTransfer"
            )
        ),

        "SEALED_LEGACY_INTERMEDIATE_SOURCE_LIMITATIONS" to preserve(
            content(
                "Excel empty Q15/Q16 references are treated as zero; S13 mixes height and element power, and E27/E28 use C26 in the final ratio; manual trial resistances are preserved",
                SEALED,
                mapOf("cells" to "S12:S13,E27:E28,V11:V13,W24:W26")
            )
        ),

        "SEALED_LEGACY_APPLICABILITY_UNKNOWN" to preserve(
            content(
                "The applicability range of the empirical Excel correlations has not been established",
                SEALED
            )
        ),

        "SEALED_LEGACY_CALCULATION_ERROR" to sanitize(
            "Sealed housing calculation could not be completed.",
            SEALED
        ),

        // Internal mixing legacy

        "INVALID_ELEMENT_POWER" to preserve(
            content(
                "Critical element power must be finite and non-negative",
                INTERNAL
            )
        ),

        "INVALID_ENCLOSURE_RISE" to preserve(
            content(
                "Enclosure temperature rise must be finite and non-negative",
                INTERNAL
            )
        ),

        "INCONSISTENT_ENCLOSURE_TEMPERATURE" to preserve(
            content(
                "Enclosure temperature must equal ambient temperature plus enclosure rise",
                INTERNAL
            )
        ),

        "INTERNAL_MIXING_INVALID_HEAT_TRANSFER_INPUT" to preserve(
            content(
                "Invalid explicit heat transfer parameters",
                "heatTransfer"
            )
        ),

        "INTERNAL_MIXING_LEGACY_CONVECTION_ONLY_RESISTANCE" to preserve(
            content(
                "Total coefficients include radiation, but trial resistance and dissipated power use convection alone as in Excel",
                INTERNAL,
                mapOf("cells" to "Q11:Q13,Q22:Q24,Q33:Q35")
            )
        ),

        "INTERNAL_MIXING_LEGACY_APPLICABILITY_UNKNOWN" to preserve(
            content(
                "The applicability range of the empirical internal mixing correlation has not been established",
                INTERNAL
            )
        ),

        "INTERNAL_MIXING_LEGACY_JUNCTION_USES_ZONE" to preserve(
            content(
                "Legacy Excel calculates junction temperature from heated-zone temperature rather than element temperature",
                INTERNAL
            )
        ),

        "INTERNAL_MIXING_CALCULATION_ERROR" to sanitize(
            "Internal mixing calculation could not be completed.",
            INTERNAL
        ),

        // External cooling legacy

        "EXTERNAL_COOLING_INVALID_TOTAL_POWER" to preserve(
            content(
                "Total thermal power must be finite and positive"
            )
        ),

        "EXTERNAL_COOLING_INVALID_ELEMENT_AREA" to preserve(
            content(
                "Element area must have area dimension",
                "elementWithRadiatorArea"
            ),
            content(
                "Element area must be finite and positive"
            )
        ),

        "EXTERNAL_COOLING_INVALID_HEAT_TRANSFER_INPUT" to preserve(
            content(
                "Invalid explicit heat transfer parameters",
                "heatTransfer"
            )
        ),

        "EXTERNAL_COOLING_LEGACY_INTERMEDIATE_LIMITATIONS" to preserve(
            content(
                "Manual trial resistances and the V13 face area in reduced emissivity are preserved; intermediate transfer does not recalibrate final power correlations",
                EXTERNAL,
                mapOf("cells" to "R16,E18,W11:W13,AA11,AA23")
            )
        ),

        "EXTERNAL_COOLING_LEGACY_APPLICABILITY_UNKNOWN" to preserve(
            content(
                "The applicability range of the empirical Excel correlations has not been established",
                EXTERNAL
            )
        ),

        "EXTERNAL_COOLING_CALCULATION_ERROR" to sanitize(
            "External cooling calculation could not be completed.",
            EXTERNAL
        ),

        // Finned housing legacy

        "FINNED_HOUSING_INVALID_TOTAL_POWER" to preserve(
            content(
                "Total thermal power must be positive",
                "source.power"
            )
        ),

        "FINNED_HOUSING_INVALID_ELEMENT_AREA" to preserve(
            content(
                "Element area must be positive and have area dimension",
                "elementWithRadiatorArea"
            )
        ),

        "FINNED_HOUSING_INVALID_EMISSIVITY" to preserve(
            content(
                "Enclosure emissivity must be in range (0, 1]",
                "enclosureEmissivity"
            )
        ),

        "FINNED_HOUSING_INVALID_FIN_PACKING" to preserve(
            content(
                "Fins do not fit within enclosure width",
                "fins"
            )
        ),

        "FINNED_HOUSING_INVALID_EXTERNAL_PROBES" to preserve(
            content(
                "Exactly three positive external trial rises are required",
                "externalProbes.enclosureRises"
            )
        ),

        "FINNED_HOUSING_INVALID_WALL_CONFIGURATION" to preserve(
            content(
                "Exactly six uniquely indexed walls (1..6) are required",
                "internalProbes.wallGaps"
            )
        ),

        "FINNED_HOUSING_INVALID_WALL_PARAMETERS" to
                PublicDiagnosticRule.WallParameters,

        "FINNED_HOUSING_INVALID_INTERNAL_PROBES" to preserve(
            content(
                "Exactly three trial rises and resistances are required",
                "internalProbes"
            )
        ),

        "FINNED_HOUSING_INVALID_INTERNAL_RISE" to preserve(
            content(
                "Internal trial rises must be positive",
                "internalProbes.trialZoneRises"
            )
        ),

        "FINNED_HOUSING_INVALID_INTERNAL_RESISTANCE" to preserve(
            content(
                "Internal trial resistances must be positive",
                "internalProbes.trialResistances"
            )
        ),

        "FINNED_HOUSING_INVALID_REFERENCE_TEMPERATURE" to
                PublicDiagnosticRule.ReferenceTemperature(
                    allowed = setOf(
                        content(
                            "Reference zone temperature must exceed ambient temperature",
                            "internalProbes.referenceZoneTemperature"
                        )
                    )
                ),

        "FINNED_HOUSING_LEGACY_APPLICABILITY_UNKNOWN" to preserve(
            worksheetContent(
                message = "The applicability range of the empirical Excel correlations has not been established",
                source = FINNED,
                sheet = FINNED_SHEET,
                cell = "AC12,AC25"
            )
        ),

        "FINNED_HOUSING_LEGACY_FIXED_CORRELATIONS" to preserve(
            worksheetContent(
                message = "Final temperature rises use fixed power correlations and are not recalibrated from fin geometry or trial heat transfer",
                source = FINNED,
                sheet = FINNED_SHEET,
                cell = "AC12,AC25"
            )
        ),

        "FINNED_HOUSING_CHANNEL_CORRECTION_OUTSIDE_RANGE" to preserve(
            worksheetContent(
                message = "Channel correction exceeds one and predicts channel air below ambient temperature",
                source = FINNED,
                sheet = FINNED_SHEET,
                cell = "L5"
            ),
            worksheetContent(
                message = "Channel correction exceeds one and predicts channel air below ambient temperature",
                source = FINNED,
                sheet = FINNED_SHEET,
                cell = "L6"
            ),
            worksheetContent(
                message = "Channel correction exceeds one and predicts channel air below ambient temperature",
                source = FINNED,
                sheet = FINNED_SHEET,
                cell = "L7"
            )
        ),

        "FINNED_HOUSING_CALCULATION_ERROR" to sanitize(
            "Finned housing calculation could not be completed.",
            FINNED
        ),

        // Forced cooling legacy

        "FORCED_COOLING_INVALID_INPUT" to preserve(
            content(
                "Wrong dimension or non-positive value",
                "elementWithRadiatorArea"
            ),
            content(
                "Wrong dimension or non-positive value",
                "fanVolumeFlow"
            ),
            content(
                "Wrong dimension or non-positive value",
                "componentLength"
            ),
            content(
                "Total power must be positive (T18 divides by power)",
                "source.power"
            ),
            content(
                "Ambient must exceed zero kelvin",
                "ambient.temperature"
            ),
            worksheetContent(
                message = "Zone trial must exceed enclosure trial (J8)",
                source = "trialZoneTemperature",
                sheet = FORCED_SHEET,
                cell = "J8"
            ),
            content(
                "Enclosure trial must exceed ambient",
                "trialEnclosureTemperature"
            ),
            content(
                "Heated zone must fit inside enclosure",
                "heatedZone"
            )
        ),

        "FORCED_COOLING_NUMERICAL_ERROR" to sanitize(
            "Forced cooling calculation could not be completed.",
            FORCED
        ),

        "FORCED_COOLING_UNDEFINED_AUXILIARY" to preserve(
            cellContent(
                "Relative convergence is undefined",
                FORCED_SHEET,
                "P4"
            ),
            cellContent(
                "Relative convergence is undefined",
                FORCED_SHEET,
                "P5"
            ),
            cellContent(
                "Relative convergence is undefined",
                FORCED_SHEET,
                "P6"
            ),
            cellContent(
                "Suggested temperature is not representable",
                FORCED_SHEET,
                "O12"
            ),
            cellContent(
                "Suggested temperature is not representable",
                FORCED_SHEET,
                "O13"
            ),
            cellContent(
                "Zero denominator in suggested zone update",
                FORCED_SHEET,
                "O13"
            )
        ),

        "FORCED_COOLING_LEGACY_CORRELATIONS" to preserve(
            cellContent(
                "Unverified empirical correlations and legacy Celsius convergence coordinates are preserved literally",
                FORCED_SHEET,
                "G10:G17"
            )
        ),

        "FORCED_COOLING_CONVERGENCE_UNDEFINED" to preserve(
            cellContent(
                "One or more relative convergence percentages are undefined",
                FORCED_SHEET,
                "P4:P6"
            )
        ),

        "FORCED_COOLING_NOT_CONVERGED" to preserve(
            cellContent(
                "Manual trial does not meet the 3 percent criterion",
                FORCED_SHEET,
                "P4:P6"
            )
        ),

        "FORCED_COOLING_NEGATIVE_AIR_POWER" to preserve(
            cellContent(
                "Legacy polynomial predicts negative air power",
                FORCED_SHEET,
                "G12"
            )
        ),

        // Perforated housing legacy

        "PERFORATED_HOUSING_INVALID_INPUT" to preserve(
            content(
                "Wrong dimension or non-positive value",
                "elementWithRadiatorArea"
            ),
            content(
                "Wrong dimension or non-positive value",
                "convectionCoefficient"
            ),
            content(
                "Wrong dimension or non-positive value",
                "firstIterationPower"
            ),
            content(
                "Total power must be positive (T18 divides by power)",
                "source.power"
            ),
            content(
                "Ambient must exceed zero kelvin",
                "ambient.temperature"
            ),
            content(
                "Zone trial must exceed enclosure trial (J9)",
                "trialZoneTemperature"
            ),
            content(
                "Enclosure trial must exceed ambient",
                "trialEnclosureTemperature"
            ),
            content(
                "Heated zone must fit inside enclosure",
                "heatedZone"
            ),
            content(
                "Opening areas cannot exceed the enclosure surface",
                "perforation"
            )
        ),

        "PERFORATED_HOUSING_NUMERICAL_ERROR" to sanitize(
            "Perforated housing calculation could not be completed.",
            PERFORATED
        ),

        "PERFORATED_HOUSING_UNDEFINED_AUXILIARY" to preserve(
            cellContent(
                "Relative convergence is undefined",
                PERFORATED_SHEET,
                "P4"
            ),
            cellContent(
                "Relative convergence is undefined",
                PERFORATED_SHEET,
                "P5"
            ),
            cellContent(
                "Relative convergence is undefined",
                PERFORATED_SHEET,
                "P6"
            ),
            cellContent(
                "Suggested temperature is not representable",
                PERFORATED_SHEET,
                "N16"
            ),
            cellContent(
                "Suggested temperature is not representable",
                PERFORATED_SHEET,
                "N15"
            ),
            cellContent(
                "Zero denominator in suggested zone update",
                PERFORATED_SHEET,
                "N15"
            )
        ),

        "PERFORATED_HOUSING_LEGACY_CORRELATIONS" to preserve(
            cellContent(
                "Unverified empirical correlations and legacy Celsius coordinates are preserved literally",
                PERFORATED_SHEET,
                "C10,H16"
            )
        ),

        "PERFORATED_HOUSING_CONVERGENCE_UNDEFINED" to preserve(
            cellContent(
                "One or more relative convergence percentages are undefined",
                PERFORATED_SHEET,
                "P4:P6"
            )
        ),

        "PERFORATED_HOUSING_NOT_CONVERGED" to preserve(
            cellContent(
                "Manual trial does not meet the 3 percent convergence criterion",
                PERFORATED_SHEET,
                "P4:P6"
            )
        )
    )

    /** Read-only snapshot of the declared codes for inventory verification. */
    val codes: Set<String> = Collections.unmodifiableSet(LinkedHashSet(rules.keys))

    /**
     * Finds the publication rule for an exact diagnostic code.
     */
    fun find(code: String): PublicDiagnosticRule? =
        rules[code]

    private fun rulesOf(
        vararg entries: Pair<String, PublicDiagnosticRule>
    ): Map<String, PublicDiagnosticRule> = buildMap(entries.size) {
        for ((code, rule) in entries) {
            require(put(code, rule) == null) { "Duplicate public diagnostic code: $code" }
        }
    }

    private fun sanitize(
        message: String,
        source: String? = null
    ): PublicDiagnosticRule.Sanitize =
        PublicDiagnosticRule.Sanitize(
            message = message,
            source = source
        )

    private fun preserve(
        vararg allowed: PublicDiagnosticContent
    ): PublicDiagnosticRule.Preserve =
        PublicDiagnosticRule.Preserve(
            allowed = allowed.toSet()
        )

    private fun content(
        message: String,
        source: String? = null,
        details: Map<String, String> = emptyMap()
    ): PublicDiagnosticContent =
        PublicDiagnosticContent(
            message = message,
            source = source,
            details = details
        )

    private fun worksheetContent(
        message: String,
        source: String,
        sheet: String,
        cell: String
    ): PublicDiagnosticContent =
        content(
            message = message,
            source = source,
            details = mapOf(
                "sheet" to sheet,
                "cell" to cell
            )
        )

    private fun cellContent(
        message: String,
        sheet: String,
        cell: String
    ): PublicDiagnosticContent =
        worksheetContent(
            message = message,
            source = cell,
            sheet = sheet,
            cell = cell
        )
}
