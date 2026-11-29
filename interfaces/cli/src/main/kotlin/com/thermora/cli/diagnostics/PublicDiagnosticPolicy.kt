package com.thermora.cli.diagnostics

import com.thermora.foundation.common.diagnostic.Diagnostic
import java.util.Collections

/**
 * Projects Core diagnostics into their approved public form.
 *
 * Preserves diagnostic count, order, severity and duplicates.
 *
 * Does not classify calculation failures, perform I/O,
 * modify original diagnostics or enforce protocol limits.
 */
internal object PublicDiagnosticPolicy {

    private const val UNCLASSIFIED_CODE =
        "UNCLASSIFIED_DIAGNOSTIC"

    private const val UNCLASSIFIED_MESSAGE =
        "An unclassified diagnostic was reported."

    private const val MODEL_DIAGNOSTIC_MESSAGE =
        "A model diagnostic was reported."

    private const val REFERENCE_TEMPERATURE_MESSAGE =
        "Reference zone temperature must exceed calculated enclosure temperature"

    private const val REFERENCE_TEMPERATURE_SOURCE =
        "internalProbes.referenceZoneTemperature"

    private const val REFERENCE_TEMPERATURE_CELL =
        "H16-G16"

    private const val WALL_PARAMETERS_MESSAGE =
        "Wall gap must be a positive length and multiplier must be positive"

    private const val WALL_PARAMETERS_SOURCE =
        "internalProbes.wallGaps"

    private const val MAX_DOUBLE_LENGTH = 24

    private val allowedWallSources = (1..6)
        .map { "$WALL_PARAMETERS_SOURCE[$it]" }
        .toSet()

    /**
     * Returns an immutable public projection of diagnostics.
     */
    fun project(
        diagnostics: List<Diagnostic>
    ): List<Diagnostic> =
        Collections.unmodifiableList(
            diagnostics.map(::project)
        )

    /**
     * Projects a single diagnostic according to its
     * approved publication rule.
     */
    fun project(
        diagnostic: Diagnostic
    ): Diagnostic {

        return when (
            val rule = PublicDiagnosticCatalog.find(diagnostic.code)
        ) {
            null -> unclassified(diagnostic)

            is PublicDiagnosticRule.Sanitize ->
                diagnostic.copy(
                    message = rule.message,
                    source = rule.source,
                    details = emptyMap()
                )

            is PublicDiagnosticRule.Preserve ->
                preserve(diagnostic, rule.allowed)

            is PublicDiagnosticRule.ReferenceTemperature ->
                projectReferenceTemperature(
                    diagnostic,
                    rule.allowed
                )

            PublicDiagnosticRule.WallParameters ->
                projectWallParameters(diagnostic)
        }
    }

    /**
     * Preserves diagnostic content only when the entire
     * tuple matches an approved representation.
     */
    private fun preserve(
        diagnostic: Diagnostic,
        allowed: Set<PublicDiagnosticContent>
    ): Diagnostic {

        val rawDetails: Map<*, *> = diagnostic.details
        if (rawDetails.any { (key, value) -> key !is String || value !is String }) {
            return knownFallback(diagnostic)
        }

        val content = PublicDiagnosticContent(
            message = diagnostic.message,
            source = diagnostic.source,
            details = diagnostic.details
        )

        return if (content in allowed) {
            diagnostic.copy()
        } else {
            knownFallback(diagnostic)
        }
    }

    /**
     * Implements the F1 publication rule.
     */
    private fun projectReferenceTemperature(
        diagnostic: Diagnostic,
        allowed: Set<PublicDiagnosticContent>
    ): Diagnostic {

        if (
            diagnostic.message != REFERENCE_TEMPERATURE_MESSAGE ||
            diagnostic.source != REFERENCE_TEMPERATURE_SOURCE
        ) {
            return preserve(diagnostic, allowed)
        }

        val rawDetails: Map<*, *> = diagnostic.details
        val details = linkedMapOf<String, String>()

        if (
            (rawDetails["cell"] as? String) ==
            REFERENCE_TEMPERATURE_CELL
        ) {
            details["cell"] = REFERENCE_TEMPERATURE_CELL

            val enclosureKelvin =
                rawDetails["enclosureKelvin"] as? String

            if (
                enclosureKelvin != null &&
                isCanonicalTemperature(enclosureKelvin)
            ) {
                details["enclosureKelvin"] = enclosureKelvin
            }
        }

        return diagnostic.copy(
            message = REFERENCE_TEMPERATURE_MESSAGE,
            source = REFERENCE_TEMPERATURE_SOURCE,
            details = details
        )
    }

    /**
     * Implements the F2 publication rule.
     */
    private fun projectWallParameters(
        diagnostic: Diagnostic
    ): Diagnostic {

        if (diagnostic.message != WALL_PARAMETERS_MESSAGE) {
            return knownFallback(diagnostic)
        }

        val source = if (
            diagnostic.source in allowedWallSources
        ) {
            diagnostic.source
        } else {
            WALL_PARAMETERS_SOURCE
        }

        return diagnostic.copy(
            message = WALL_PARAMETERS_MESSAGE,
            source = source,
            details = emptyMap()
        )
    }

    /**
     * Accepts only canonical representations of finite,
     * non-negative binary64 temperature values.
     */
    private fun isCanonicalTemperature(
        text: String
    ): Boolean {

        if (text.isEmpty() || text.length > MAX_DOUBLE_LENGTH) {
            return false
        }

        if (text.any { character ->
                character !in '0'..'9' &&
                        character != '.' &&
                        character != '-' &&
                        character != 'E'
            }
        ) {
            return false
        }

        val value = text.toDoubleOrNull()
            ?: return false

        return value.isFinite() &&
                value >= 0.0 &&
                value.toString() == text
    }

    /**
     * Removes all unapproved content from a known diagnostic.
     */
    private fun knownFallback(
        diagnostic: Diagnostic
    ): Diagnostic = diagnostic.copy(
        message = MODEL_DIAGNOSTIC_MESSAGE,
        source = null,
        details = emptyMap()
    )

    /**
     * Removes unclassified diagnostic content,
     * including the original diagnostic code.
     */
    private fun unclassified(
        diagnostic: Diagnostic
    ): Diagnostic = diagnostic.copy(
        code = UNCLASSIFIED_CODE,
        message = UNCLASSIFIED_MESSAGE,
        source = null,
        details = emptyMap()
    )
}
