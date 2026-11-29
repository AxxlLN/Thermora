package com.thermora.cli.diagnostics

import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

class PublicDiagnosticPolicyTest {

    @Test
    fun `empty diagnostics produce empty projection`() {
        assertTrue(
            PublicDiagnosticPolicy.project(emptyList()).isEmpty()
        )
    }

    // D2 — Unknown and sanitized diagnostics

    @Test
    fun `unknown diagnostic removes all untrusted content`() {
        val original = Diagnostic(
            code = "UNKNOWN_PRIVATE_CODE",
            message = "/private/config.json",
            severity = DiagnosticSeverity.ERROR,
            source = "com.thermora.internal.Engine",
            details = mapOf("secret" to "private-value")
        )

        assertEquals(
            Diagnostic(
                code = "UNCLASSIFIED_DIAGNOSTIC",
                message = "An unclassified diagnostic was reported.",
                severity = DiagnosticSeverity.ERROR
            ),
            PublicDiagnosticPolicy.project(original)
        )
    }

    @Test
    fun `unknown diagnostic preserves every severity`() {
        for (severity in DiagnosticSeverity.entries) {
            val original = Diagnostic(
                code = "UNKNOWN",
                message = "Private message",
                severity = severity
            )

            val projected = PublicDiagnosticPolicy.project(original)

            assertEquals(severity, projected.severity)
            assertEquals("UNCLASSIFIED_DIAGNOSTIC", projected.code)
            assertEquals(null, projected.source)
            assertTrue(projected.details.isEmpty())
        }
    }

    @Test
    fun `reserved diagnostic codes are sanitized for every severity`() {
        val expectedMessages = mapOf(
            "CALCULATION_MODEL_NOT_FOUND" to
                    "Calculation model was not found.",
            "CALCULATION_INPUT_TYPE_MISMATCH" to
                    "Calculation input type is incompatible.",
            "CALCULATION_OUTPUT_TYPE_MISMATCH" to
                    "Calculation output type is incompatible.",
            "CALCULATION_EXECUTION_FAILED" to
                    "Calculation could not be completed.",
            "CALCULATION_INVALID_OUTPUT" to
                    "Calculation returned invalid output.",
            "CALCULATION_MODEL_ALREADY_REGISTERED" to
                    "Calculation model is already registered."
        )

        for ((code, message) in expectedMessages) {
            for (severity in DiagnosticSeverity.entries) {
                val original = Diagnostic(
                    code = code,
                    message = "Internal exception",
                    severity = severity,
                    source = "/private/source",
                    details = mapOf("internal" to "secret")
                )

                assertEquals(
                    Diagnostic(
                        code = code,
                        message = message,
                        severity = severity
                    ),
                    PublicDiagnosticPolicy.project(original)
                )
            }
        }
    }

    @Test
    fun `model errors use canonical model identifiers`() {
        val cases = listOf(
            Triple(
                "SEALED_LEGACY_CALCULATION_ERROR",
                "Sealed housing calculation could not be completed.",
                "sealed-housing-legacy"
            ),
            Triple(
                "INTERNAL_MIXING_CALCULATION_ERROR",
                "Internal mixing calculation could not be completed.",
                "internal-mixing-legacy"
            ),
            Triple(
                "EXTERNAL_COOLING_CALCULATION_ERROR",
                "External cooling calculation could not be completed.",
                "external-cooling-legacy"
            ),
            Triple(
                "FINNED_HOUSING_CALCULATION_ERROR",
                "Finned housing calculation could not be completed.",
                "finned-housing-legacy"
            ),
            Triple(
                "FORCED_COOLING_NUMERICAL_ERROR",
                "Forced cooling calculation could not be completed.",
                "forced-cooling-legacy"
            ),
            Triple(
                "PERFORATED_HOUSING_NUMERICAL_ERROR",
                "Perforated housing calculation could not be completed.",
                "perforated-housing-legacy"
            )
        )

        for ((code, message, source) in cases) {
            for (severity in DiagnosticSeverity.entries) {
                val original = Diagnostic(
                    code = code,
                    message = "Private exception",
                    severity = severity,
                    source = "untrusted-model",
                    details = mapOf("cell" to "untrusted")
                )

                assertEquals(
                    Diagnostic(
                        code = code,
                        message = message,
                        severity = severity,
                        source = source
                    ),
                    PublicDiagnosticPolicy.project(original)
                )
            }
        }
    }

    @Test
    fun `diagnostic code matching is exact`() {
        val code = "CALCULATION_EXECUTION_FAILED"

        val variants = listOf(
            code.lowercase(),
            " $code",
            "$code ",
            "${code}_EXTRA",
            "PREFIX_$code",
            "$code\n",
            "$code\u0000",
            "",
            " "
        )

        for (variant in variants) {
            val projected = PublicDiagnosticPolicy.project(
                Diagnostic(
                    code = variant,
                    message = "Private",
                    severity = DiagnosticSeverity.ERROR
                )
            )

            assertEquals(
                "UNCLASSIFIED_DIAGNOSTIC",
                projected.code,
                "Unexpected match for code: $variant"
            )
        }
    }

    @Test
    fun `hostile diagnostic content is not published`() {
        val hostileValues = listOf(
            "/Users/example/private.json",
            "java.lang.IllegalStateException",
            "\u001B[31mPRIVATE\u001B[0m",
            "first\r\nsecond",
            "\u0000\u0001\u0002",
            """{"private":"value"}""",
            "x".repeat(60_000)
        )

        for (value in hostileValues) {
            val projected = PublicDiagnosticPolicy.project(
                Diagnostic(
                    code = value,
                    message = value,
                    severity = DiagnosticSeverity.WARNING,
                    source = value,
                    details = mapOf(value to value)
                )
            )

            assertEquals(
                Diagnostic(
                    code = "UNCLASSIFIED_DIAGNOSTIC",
                    message = "An unclassified diagnostic was reported.",
                    severity = DiagnosticSeverity.WARNING
                ),
                projected
            )
        }
    }

    // D3 — Exact tuple matching

    @Test
    fun `approved diagnostic tuple is preserved`() {
        val original = approvedDiagnostic()

        assertEquals(
            original,
            PublicDiagnosticPolicy.project(original)
        )
    }

    @Test
    fun `approved tuple preserves every severity`() {
        for (severity in DiagnosticSeverity.entries) {
            val original = approvedDiagnostic().copy(
                severity = severity
            )

            assertEquals(
                original,
                PublicDiagnosticPolicy.project(original)
            )
        }
    }

    @Test
    fun `modified message produces safe fallback`() {
        assertKnownFallback(
            approvedDiagnostic().copy(
                message = "Modified private message"
            )
        )
    }

    @Test
    fun `modified source produces safe fallback`() {
        assertKnownFallback(
            approvedDiagnostic().copy(
                source = "/private/source"
            )
        )
    }

    @Test
    fun `unexpected details produce safe fallback`() {
        assertKnownFallback(
            approvedDiagnostic().copy(
                details = mapOf("private" to "value")
            )
        )
    }

    @Test
    fun `null source is not equivalent to approved source`() {
        assertKnownFallback(
            approvedDiagnostic().copy(source = null)
        )
    }

    @Test
    fun `known code does not authorize arbitrary message`() {
        assertKnownFallback(
            approvedDiagnostic().copy(
                message = "CALCULATION_EXECUTION_FAILED"
            )
        )
    }

    // D4 — F1 reference temperature

    @Test
    fun `F1 preserves canonical nonnegative temperatures`() {
        val values = listOf(
            "0.0",
            "-0.0",
            "293.15",
            "350.0",
            "1.0E100",
            Double.MIN_VALUE.toString(),
            Double.MAX_VALUE.toString(),
            java.lang.Double.MIN_NORMAL.toString()
        )

        for (value in values) {
            val original = referenceTemperature(
                details = mapOf(
                    "cell" to "H16-G16",
                    "enclosureKelvin" to value
                )
            )

            assertEquals(
                original,
                PublicDiagnosticPolicy.project(original),
                "Canonical temperature rejected: $value"
            )
        }
    }

    @Test
    fun `F1 rejects invalid or noncanonical temperatures`() {
        val values = listOf(
            "",
            " ",
            "350",
            "350.00",
            "+350.0",
            " 350.0",
            "350.0 ",
            "350.0\n",
            "0350.0",
            "-1.0",
            "-4.9E-324",
            "NaN",
            "Infinity",
            "-Infinity",
            "1e100",
            "1.0E+100",
            "1.0E999",
            "1.0E-999",
            "0x1.0p0",
            "350.0d",
            "３５０.０",
            "3".repeat(25),
            "/private/path"
        )

        for (value in values) {
            val original = referenceTemperature(
                details = mapOf(
                    "cell" to "H16-G16",
                    "enclosureKelvin" to value
                )
            )

            val expected = original.copy(
                details = mapOf("cell" to "H16-G16")
            )

            assertEquals(
                expected,
                PublicDiagnosticPolicy.project(original),
                "Invalid temperature accepted: $value"
            )
        }
    }

    @Test
    fun `F1 erases non-string Java temperatures and keeps an approved cell`() {
        val cell = mapOf("cell" to "H16-G16")
        val expected = referenceTemperature(cell)
        val invalidValues = listOf(350, 350.0, true, null, Any())

        for (value in invalidValues) {
            val details = DiagnosticCatalogJavaMutations.erasedDetails(
                mapOf("cell" to "H16-G16", "enclosureKelvin" to value)
            )
            assertEquals(expected, PublicDiagnosticPolicy.project(referenceTemperature(details)), "temperature=$value")
        }
    }

    @Test
    fun `F1 drops invalid Java cells and permits only approved string fields`() {
        val invalidCells = listOf(350, 350.0, false, null, Any())
        for (cell in invalidCells) {
            val details = DiagnosticCatalogJavaMutations.erasedDetails(
                mapOf("cell" to cell, "enclosureKelvin" to "350.0")
            )
            assertEquals(referenceTemperature(), PublicDiagnosticPolicy.project(referenceTemperature(details)), "cell=$cell")
        }

        val temperatures = listOf(
            "350.0", "0.0", "-0.0", Double.MIN_VALUE.toString(),
            java.lang.Double.MIN_NORMAL.toString(), Double.MAX_VALUE.toString()
        )
        for (kelvin in temperatures) {
            val approved = mapOf("cell" to "H16-G16", "enclosureKelvin" to kelvin)
            val details = DiagnosticCatalogJavaMutations.erasedDetails(
                approved + mapOf("ignored" to Any(), 42 to false, null to null)
            )
            assertEquals(
                referenceTemperature(approved),
                PublicDiagnosticPolicy.project(referenceTemperature(details)),
                "canonical kelvin=$kelvin"
            )
        }
    }

    @Test
    fun `PRESERVE rejects non-string Java details before comparing tuples`() {
        val approvedCell = "AC12,AC25"
        val cellLookalike = object {
            override fun equals(other: Any?): Boolean = approvedCell == other
            override fun hashCode(): Int = approvedCell.hashCode()
        }
        val sheet = "Оребрение герметичного корпуса"
        val original = Diagnostic(
            code = "FINNED_HOUSING_LEGACY_FIXED_CORRELATIONS",
            message = "Final temperature rises use fixed power correlations and are not recalibrated from fin geometry or trial heat transfer",
            severity = DiagnosticSeverity.WARNING,
            source = "finned-housing-legacy",
            details = mapOf("sheet" to sheet, "cell" to approvedCell)
        )
        val malformed = listOf(
            mapOf("sheet" to sheet, "cell" to cellLookalike),
            mapOf("sheet" to sheet, "cell" to null),
            mapOf("sheet" to sheet, "cell" to approvedCell, 42 to "raw key")
        )
        for (details in malformed) {
            assertKnownFallback(original.copy(details = DiagnosticCatalogJavaMutations.erasedDetails(details)))
        }
        assertEquals(original, PublicDiagnosticPolicy.project(original))
    }

    @Test
    fun `F1 requires approved cell before publishing temperature`() {
        val invalidCells = listOf(
            "",
            "H16",
            "G16-H16",
            "H16-G16 ",
            "h16-g16",
            "/private/path"
        )

        for (cell in invalidCells) {
            val original = referenceTemperature(
                details = mapOf(
                    "cell" to cell,
                    "enclosureKelvin" to "350.0"
                )
            )

            assertEquals(
                original.copy(details = emptyMap()),
                PublicDiagnosticPolicy.project(original)
            )
        }
    }

    @Test
    fun `F1 does not publish temperature without cell`() {
        val original = referenceTemperature(
            details = mapOf("enclosureKelvin" to "350.0")
        )

        assertEquals(
            original.copy(details = emptyMap()),
            PublicDiagnosticPolicy.project(original)
        )
    }

    @Test
    fun `F1 preserves verified cell without temperature`() {
        val original = referenceTemperature(
            details = mapOf("cell" to "H16-G16")
        )

        assertEquals(
            original,
            PublicDiagnosticPolicy.project(original)
        )
    }

    @Test
    fun `F1 discards additional detail fields`() {
        val original = referenceTemperature(
            details = mapOf(
                "cell" to "H16-G16",
                "enclosureKelvin" to "350.0",
                "private" to "secret",
                "path" to "/private/config.json"
            )
        )

        assertEquals(
            original.copy(
                details = mapOf(
                    "cell" to "H16-G16",
                    "enclosureKelvin" to "350.0"
                )
            ),
            PublicDiagnosticPolicy.project(original)
        )
    }

    @Test
    fun `F1 requires exact message`() {
        assertKnownFallback(
            referenceTemperature().copy(
                message = "Modified temperature message"
            )
        )
    }

    @Test
    fun `F1 requires exact source`() {
        assertKnownFallback(
            referenceTemperature().copy(
                source = "internalProbes.referenceZoneTemperature.extra"
            )
        )
    }

    // D4 — F2 wall parameters

    @Test
    fun `F2 preserves all six approved wall sources`() {
        for (index in 1..6) {
            val original = wallDiagnostic(
                source = "internalProbes.wallGaps[$index]"
            )

            assertEquals(
                original,
                PublicDiagnosticPolicy.project(original)
            )
        }
    }

    @Test
    fun `F2 replaces unapproved wall sources`() {
        val invalidSources = listOf(
            null,
            "",
            "internalProbes.wallGaps[0]",
            "internalProbes.wallGaps[7]",
            "internalProbes.wallGaps[-1]",
            "internalProbes.wallGaps[01]",
            "internalProbes.wallGaps[1] ",
            "/private/source"
        )

        for (source in invalidSources) {
            val original = wallDiagnostic(source)

            assertEquals(
                original.copy(
                    source = "internalProbes.wallGaps"
                ),
                PublicDiagnosticPolicy.project(original)
            )
        }
    }

    @Test
    fun `F2 always removes details`() {
        val original = wallDiagnostic(
            source = "internalProbes.wallGaps[3]"
        ).copy(
            details = mapOf(
                "cell" to "A1",
                "private" to "secret"
            )
        )

        assertEquals(
            original.copy(details = emptyMap()),
            PublicDiagnosticPolicy.project(original)
        )
    }

    @Test
    fun `F2 requires exact message`() {
        assertKnownFallback(
            wallDiagnostic(
                source = "internalProbes.wallGaps[1]"
            ).copy(
                message = "Modified wall message"
            )
        )
    }

    // D5 — Ordering and defensive copying

    @Test
    fun `projection preserves count order severity and duplicates`() {
        val approved = approvedDiagnostic()

        val unknown = Diagnostic(
            code = "UNKNOWN",
            message = "Private",
            severity = DiagnosticSeverity.INFO
        )

        val reserved = Diagnostic(
            code = "CALCULATION_EXECUTION_FAILED",
            message = "Private",
            severity = DiagnosticSeverity.ERROR
        )

        val original = listOf(
            approved,
            unknown,
            reserved,
            approved,
            unknown
        )

        val projected = PublicDiagnosticPolicy.project(original)

        assertEquals(original.size, projected.size)

        assertEquals(
            original.map { it.severity },
            projected.map { it.severity }
        )

        assertEquals(
            listOf(
                approved.code,
                "UNCLASSIFIED_DIAGNOSTIC",
                reserved.code,
                approved.code,
                "UNCLASSIFIED_DIAGNOSTIC"
            ),
            projected.map { it.code }
        )

        assertEquals(projected[0], projected[3])
        assertEquals(projected[1], projected[4])
        assertNotSame(projected[0], projected[3])
    }

    @Test
    fun `preserved diagnostic is independently copied`() {
        val original = approvedDiagnostic()

        val projected = PublicDiagnosticPolicy.project(original)

        assertEquals(original, projected)
        assertNotSame(original, projected)
        assertNotSame(original.details, projected.details)
    }

    @Test
    fun `projection does not modify original diagnostics`() {
        val original = referenceTemperature(
            details = mapOf(
                "cell" to "H16-G16",
                "enclosureKelvin" to "350.0",
                "private" to "secret"
            )
        )

        val snapshot = original.copy()

        PublicDiagnosticPolicy.project(original)

        assertEquals(snapshot, original)
        assertEquals("secret", original.details["private"])
    }

    @Test
    fun `projection is independent from mutable input list`() {
        val original = mutableListOf(approvedDiagnostic())

        val projected = PublicDiagnosticPolicy.project(original)

        original.clear()

        assertEquals(1, projected.size)
        assertEquals(approvedDiagnostic(), projected.single())
    }

    @Test
    fun `projected list cannot be modified`() {
        val projected = PublicDiagnosticPolicy.project(
            listOf(approvedDiagnostic())
        )

        assertFailsWith<UnsupportedOperationException> {
            (projected as MutableList<Diagnostic>).clear()
        }
    }

    @Test
    fun `projected details cannot be modified`() {
        val projected = PublicDiagnosticPolicy.project(
            referenceTemperature(
                details = mapOf(
                    "cell" to "H16-G16",
                    "enclosureKelvin" to "350.0"
                )
            )
        )

        assertFailsWith<UnsupportedOperationException> {
            (projected.details as MutableMap<String, String>)
                .put("private", "secret")
        }
    }

    @Test
    fun `projection does not truncate diagnostics`() {
        val original = List(300) {
            approvedDiagnostic()
        }

        val projected = PublicDiagnosticPolicy.project(original)

        assertEquals(300, projected.size)
        assertEquals(original, projected)
    }

    // D6 — Determinism and concurrency

    @Test
    fun `projection is deterministic across repeated calls`() {
        val original = mixedDiagnostics()
        val expected = PublicDiagnosticPolicy.project(original)

        repeat(256) {
            assertEquals(
                expected,
                PublicDiagnosticPolicy.project(original)
            )
        }
    }

    @Test
    fun `projection supports concurrent execution`() {
        val original = mixedDiagnostics()
        val expected = PublicDiagnosticPolicy.project(original)

        val executor = Executors.newFixedThreadPool(4)

        try {
            val tasks = List(512) {
                Callable {
                    PublicDiagnosticPolicy.project(original)
                }
            }

            val futures = executor.invokeAll(
                tasks,
                10,
                TimeUnit.SECONDS
            )

            for (future in futures) {
                assertTrue(!future.isCancelled)
                assertEquals(expected, future.get())
            }
        } finally {
            executor.shutdownNow()

            assertTrue(
                executor.awaitTermination(
                    5,
                    TimeUnit.SECONDS
                )
            )
        }
    }

    // Test fixtures

    private fun approvedDiagnostic(): Diagnostic =
        Diagnostic(
            code = "SEALED_LEGACY_APPLICABILITY_UNKNOWN",
            message = "The applicability range of the empirical Excel correlations has not been established",
            severity = DiagnosticSeverity.WARNING,
            source = "sealed-housing-legacy"
        )

    private fun referenceTemperature(
        details: Map<String, String> = emptyMap()
    ): Diagnostic =
        Diagnostic(
            code = "FINNED_HOUSING_INVALID_REFERENCE_TEMPERATURE",
            message = "Reference zone temperature must exceed calculated enclosure temperature",
            severity = DiagnosticSeverity.ERROR,
            source = "internalProbes.referenceZoneTemperature",
            details = details
        )

    private fun wallDiagnostic(
        source: String?
    ): Diagnostic =
        Diagnostic(
            code = "FINNED_HOUSING_INVALID_WALL_PARAMETERS",
            message = "Wall gap must be a positive length and multiplier must be positive",
            severity = DiagnosticSeverity.ERROR,
            source = source
        )

    private fun assertKnownFallback(
        original: Diagnostic
    ) {
        assertEquals(
            Diagnostic(
                code = original.code,
                message = "A model diagnostic was reported.",
                severity = original.severity
            ),
            PublicDiagnosticPolicy.project(original)
        )
    }

    private fun mixedDiagnostics(): List<Diagnostic> =
        listOf(
            approvedDiagnostic(),
            referenceTemperature(
                details = mapOf(
                    "cell" to "H16-G16",
                    "enclosureKelvin" to "350.0",
                    "private" to "secret"
                )
            ),
            wallDiagnostic(
                source = "internalProbes.wallGaps[4]"
            ),
            Diagnostic(
                code = "CALCULATION_EXECUTION_FAILED",
                message = "Private exception",
                severity = DiagnosticSeverity.ERROR
            ),
            Diagnostic(
                code = "UNKNOWN",
                message = "Private",
                severity = DiagnosticSeverity.INFO
            )
        )
}
