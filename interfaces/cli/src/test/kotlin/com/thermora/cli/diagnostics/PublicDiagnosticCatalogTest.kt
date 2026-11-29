package com.thermora.cli.diagnostics

import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.execution.error.ErrorMapper
import com.thermora.cli.protocol.error.ProtocolErrorCode
import com.thermora.cli.protocol.error.ProtocolErrorStage
import com.thermora.foundation.common.diagnostic.Diagnostic
import com.thermora.foundation.common.diagnostic.DiagnosticSeverity
import com.thermora.foundation.common.result.CalculationResult
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PublicDiagnosticCatalogTest {

    @Test
    fun `all D1 static tuples preserve exact producer content and severity`() {
        for (fixture in fixtures.filter { it.rule == "P" }) {
            val diagnostic = fixture.tuple.diagnostic(fixture.code, DiagnosticSeverity.valueOf(fixture.severity))
            assertEquals(diagnostic, PublicDiagnosticPolicy.project(diagnostic), fixture.label)
        }
    }

    @Test
    fun `N01 N02 all sanitize templates remove original fields for all severities`() {
        val privateText = "/private/input\r\n\u001b[31m com.example.InternalException: {\"value\":true}"
        for (fixture in fixtures.filter { it.rule == "S" }) {
            for (severity in DiagnosticSeverity.entries) {
                val input = Diagnostic(fixture.code, privateText, severity, privateText, mapOf("cell" to privateText))
                assertEquals(
                    fixture.tuple.diagnostic(fixture.code, severity),
                    PublicDiagnosticPolicy.project(input),
                    "${fixture.label} / $severity"
                )
            }
        }
    }

    @Test
    fun `N13 catalog rule kinds and complete static allowlists match the independent inventory`() {
        val expected = fixtures.groupBy { it.code }
        assertCodeInventory(expected.keys, PublicDiagnosticCatalog.codes)
        for ((code, variants) in expected) {
            val label = variants.joinToString { it.label }
            val actual = assertNotNull(PublicDiagnosticCatalog.find(code), label)
            val expectedTuples = variants.filter { it.rule == "P" }.map { it.tuple }.toSet()
            when {
                variants.any { it.rule == "F1" } -> {
                    val rule = assertIs<PublicDiagnosticRule.ReferenceTemperature>(actual, label)
                    assertEquals(expectedTuples, rule.allowed.map { it.asTuple() }.toSet(), label)
                }
                variants.any { it.rule == "F2" } -> assertEquals(PublicDiagnosticRule.WallParameters, actual, label)
                variants.any { it.rule == "S" } -> {
                    val rule = assertIs<PublicDiagnosticRule.Sanitize>(actual, label)
                    assertEquals(variants.single().tuple, Tuple(rule.message, rule.source, emptyMap()), label)
                }
                else -> {
                    val rule = assertIs<PublicDiagnosticRule.Preserve>(actual, label)
                    assertEquals(expectedTuples, rule.allowed.map { it.asTuple() }.toSet(), label)
                }
            }
        }

        val knownCode = "INVALID_TOTAL_POWER"
        for (unknown in listOf(knownCode.lowercase(), "$knownCode ", "UNKNOWN_DIAGNOSTIC", "UNCLASSIFIED_DIAGNOSTIC")) {
            assertNull(PublicDiagnosticCatalog.find(unknown), unknown)
            for (severity in DiagnosticSeverity.entries) {
                val input = Diagnostic(unknown, "raw\r\n\u001b[0m", severity, "raw", mapOf("raw" to "raw"))
                assertEquals(
                    Diagnostic("UNCLASSIFIED_DIAGNOSTIC", "An unclassified diagnostic was reported.", severity),
                    PublicDiagnosticPolicy.project(input),
                    "$unknown / $severity"
                )
            }
        }
    }

    @Test
    fun `N13 inventory check detects additions removals and renamed codes`() {
        val expected = fixtures.map { it.code }.toSet()
        val known = "CALCULATION_MODEL_NOT_FOUND"
        val synthetic = "AUDIT_SYNTHETIC_CODE"
        assertTrue(known in expected)
        assertTrue(synthetic !in expected)

        assertCodeInventory(expected, expected.toMutableSet())

        val extra = assertFailsWith<AssertionError> {
            assertCodeInventory(expected, expected + synthetic)
        }
        assertEquals("Missing codes: []; unexpected codes: [$synthetic]", extra.message)
        val missing = assertFailsWith<AssertionError> {
            assertCodeInventory(expected, expected - known)
        }
        assertEquals("Missing codes: [$known]; unexpected codes: []", missing.message)
        val renamed = assertFailsWith<AssertionError> {
            assertCodeInventory(expected, expected - known + synthetic)
        }
        assertEquals("Missing codes: [$known]; unexpected codes: [$synthetic]", renamed.message)
    }

    @Test
    fun `N13 inventory snapshot cannot mutate catalog lookup`() {
        val codes = PublicDiagnosticCatalog.codes as MutableSet
        val original = codes.toSet()
        assertFailsWith<UnsupportedOperationException> { codes.clear() }
        assertEquals(original, PublicDiagnosticCatalog.codes)
        assertNotNull(PublicDiagnosticCatalog.find("CALCULATION_MODEL_NOT_FOUND"))
    }

    @Test
    fun `N03 to N05 complete tuples reject independently approved fields in an unapproved combination`() {
        val sharedCodes = setOf(
            "INVALID_TOTAL_POWER", "INVALID_ELEMENT_AREA", "EXTERNAL_COOLING_INVALID_TOTAL_POWER",
            "EXTERNAL_COOLING_INVALID_ELEMENT_AREA", "FORCED_COOLING_UNDEFINED_AUXILIARY",
            "PERFORATED_HOUSING_UNDEFINED_AUXILIARY"
        )
        for ((code, variants) in fixtures.filter { it.code in sharedCodes }.groupBy { it.code }) {
            val approved = variants.map { it.tuple }.toSet()
            val sources = approved.map { it.source }.toSet()
            val maps = approved.map { it.details }.toSet()
            for (fixture in variants) {
                for (source in sources) {
                    for (details in maps) {
                        val crossed = fixture.tuple.copy(source = source, details = details)
                        val input = crossed.diagnostic(code, DiagnosticSeverity.WARNING)
                        val label = "${fixture.label} with source=$source and details=$details"
                        if (crossed in approved) {
                            assertEquals(input, PublicDiagnosticPolicy.project(input), label)
                        } else {
                            assertKnownFallback(input, label)
                        }
                    }
                }

                val input = fixture.tuple.diagnostic(code, DiagnosticSeverity.WARNING)
                assertKnownFallback(input.copy(message = input.message + "."), "${fixture.label} punctuation")
                assertKnownFallback(
                    input.copy(details = input.details + ("unexpected" to "fixture")),
                    "${fixture.label} extra details"
                )
                if ("sheet" in input.details) {
                    val otherSheet = if (code.startsWith("FORCED_")) "Перфорированный корпус" else "Продуваемый корпус"
                    assertKnownFallback(
                        input.copy(details = input.details + ("sheet" to otherSheet)),
                        "${fixture.label} foreign worksheet"
                    )
                }
            }
        }

        val power = staticFixture("EXTERNAL_COOLING_INVALID_TOTAL_POWER", source = null)
        assertKnownFallback(power.copy(source = "totalPower"), "N04 external power invented source")
        val magnitude = staticFixture("EXTERNAL_COOLING_INVALID_ELEMENT_AREA", source = null)
        assertKnownFallback(magnitude.copy(source = "elementWithRadiatorArea"), "N04 area magnitude wrong source")
        val dimension = staticFixture("EXTERNAL_COOLING_INVALID_ELEMENT_AREA", source = "elementWithRadiatorArea")
        assertKnownFallback(dimension.copy(source = null), "N04 area dimension missing source")
    }

    @Test
    fun `N06 F1 separates ambient from calculated reference temperature tuples`() {
        val ambient = staticFixture(referenceCode, source = "internalProbes.referenceZoneTemperature")
        val calculated = ambient.copy(message = "Reference zone temperature must exceed calculated enclosure temperature")
        val cell = mapOf("cell" to "H16-G16")
        val temperature = cell + ("enclosureKelvin" to "350.0")

        assertEquals(ambient, PublicDiagnosticPolicy.project(ambient))
        assertKnownFallback(ambient.copy(details = temperature), "N06 ambient with calculated details")
        assertKnownFallback(ambient.copy(source = "internalProbes.referenceZoneTemperature "), "N06 ambient bad source")
        assertKnownFallback(calculated.copy(source = null, details = temperature), "N06 calculated bad source")
        assertEquals(calculated, PublicDiagnosticPolicy.project(calculated))
        assertEquals(calculated, PublicDiagnosticPolicy.project(calculated.copy(details = temperature + ("cell" to "H16-G17"))))
        assertEquals(calculated, PublicDiagnosticPolicy.project(calculated.copy(details = temperature - "cell")))
        assertEquals(calculated.copy(details = cell), PublicDiagnosticPolicy.project(calculated.copy(details = cell)))
        assertEquals(
            calculated.copy(details = temperature),
            PublicDiagnosticPolicy.project(calculated.copy(details = temperature + ("extra" to "fixture")))
        )
    }

    @Test
    fun `N07 F1 uses canonical binary64 at notation and length boundaries`() {
        val values = listOf(
            0.0, -0.0, Double.MIN_VALUE, Math.nextUp(Double.MIN_VALUE), java.lang.Double.MIN_NORMAL, Double.MAX_VALUE,
            Math.nextDown(0.001), 0.001, Math.nextUp(0.001),
            Math.nextDown(1.0e7), 1.0e7, Math.nextUp(1.0e7), 1.2345678901234567e-308
        ).map(java.lang.Double::toString)
        assertTrue(values.any { it.length == 23 }, "Fixtures should reach the long scientific notation frontier")
        val calculated = Diagnostic(
            referenceCode,
            "Reference zone temperature must exceed calculated enclosure temperature",
            DiagnosticSeverity.ERROR,
            "internalProbes.referenceZoneTemperature",
            mapOf("cell" to "H16-G16")
        )
        for (value in values) {
            val input = calculated.copy(details = calculated.details + ("enclosureKelvin" to value))
            assertEquals(input, PublicDiagnosticPolicy.project(input), "N07 canonical $value")
        }

        val rejected = listOf(
            "1".repeat(24), "1".repeat(25), "1.0E+7", "1.0e7", "1.0E07", "1.0E999", "1.0E-999",
            "-1.0", "NaN", "Infinity", "350.0\r\n", "３５０.０", " 350.0", "350.0 "
        )
        for (value in rejected) {
            val input = calculated.copy(details = calculated.details + ("enclosureKelvin" to value))
            assertEquals(calculated, PublicDiagnosticPolicy.project(input), "N07 rejected ${value.encodeToByteArray().contentToString()}")
        }
    }

    @Test
    fun `N08 F2 keeps only exact wall paths and erases all details`() {
        val base = "internalProbes.wallGaps"
        val input = Diagnostic(
            "FINNED_HOUSING_INVALID_WALL_PARAMETERS",
            "Wall gap must be a positive length and multiplier must be positive",
            DiagnosticSeverity.WARNING,
            details = mapOf("secret" to "fixture")
        )
        for (index in 1..6) {
            val source = "$base[$index]"
            assertEquals(input.copy(source = source, details = emptyMap()), PublicDiagnosticPolicy.project(input.copy(source = source)))
        }
        for (source in listOf(null, base, "$base[0]", "$base[7]", "$base[-1]", "$base[01]", "$base[１]", "$base[1]\r\n")) {
            assertEquals(
                input.copy(source = base, details = emptyMap()),
                PublicDiagnosticPolicy.project(input.copy(source = source)),
                "N08 source=$source"
            )
        }
        assertKnownFallback(input.copy(message = input.message + "."), "N08 incorrect message")
    }

    @Test
    fun `N09 Kotlin and Java callers cannot mutate catalog sets`() {
        for (code in listOf("INVALID_TOTAL_POWER", referenceCode)) {
            val allowed = when (val rule = PublicDiagnosticCatalog.find(code)) {
                is PublicDiagnosticRule.Preserve -> rule.allowed
                is PublicDiagnosticRule.ReferenceTemperature -> rule.allowed
                else -> error("Expected tuple allowlist for $code")
            }
            val rejected = PublicDiagnosticContent("Unapproved", "fixture")
            val set = allowed as MutableSet<PublicDiagnosticContent>
            val present = set.first()
            val before = set.toSet()
            assertFailsWith<UnsupportedOperationException> { set.clear() }
            assertFailsWith<UnsupportedOperationException> { set.add(rejected) }
            assertFailsWith<UnsupportedOperationException> { set.remove(present) }
            val iterator = set.iterator()
            iterator.next()
            assertFailsWith<UnsupportedOperationException> { iterator.remove() }
            DiagnosticCatalogJavaMutations.setMutations(set, present, rejected).forEachIndexed { index, attempt ->
                assertFailsWith<UnsupportedOperationException>("$code Java set operation $index") { attempt.run() }
            }
            assertEquals(before, allowed, code)
            for (fixture in fixtures.filter { it.code == code && it.rule == "P" }) {
                val input = fixture.tuple.diagnostic(code, DiagnosticSeverity.ERROR)
                assertEquals(input, PublicDiagnosticPolicy.project(input), fixture.label)
            }
            assertKnownFallback(rejected.asTuple().diagnostic(code, DiagnosticSeverity.ERROR), code)
        }
    }

    @Test
    fun `N10 Kotlin and Java callers cannot mutate nested worksheet details or views`() {
        val code = "FINNED_HOUSING_LEGACY_FIXED_CORRELATIONS"
        val rule = assertIs<PublicDiagnosticRule.Preserve>(PublicDiagnosticCatalog.find(code))
        val content = rule.allowed.single()
        val map = content.details as MutableMap<String, String>
        assertFailsWith<UnsupportedOperationException> { map["cell"] = "AUDIT_FIXTURE_CELL" }
        assertFailsWith<UnsupportedOperationException> { map.remove("cell") }
        assertFailsWith<UnsupportedOperationException> { map.clear() }
        assertFailsWith<UnsupportedOperationException> { map.entries.first { it.key == "cell" }.setValue("AUDIT_FIXTURE_CELL") }
        assertFailsWith<UnsupportedOperationException> { map.keys.remove("cell") }
        assertFailsWith<UnsupportedOperationException> { map.values.remove("AC12,AC25") }
        assertFailsWith<UnsupportedOperationException> { map.entries.remove(map.entries.first()) }
        DiagnosticCatalogJavaMutations.mapMutations(map).forEachIndexed { index, attempt ->
            assertFailsWith<UnsupportedOperationException>("Java map operation $index") { attempt.run() }
        }

        val input = staticFixture(code, source = "finned-housing-legacy")
        assertEquals(input.details, content.details)
        assertEquals(input, PublicDiagnosticPolicy.project(input))
        assertKnownFallback(input.copy(details = input.details + ("cell" to "AUDIT_FIXTURE_CELL")), "N10 changed cell")
    }

    @Test
    fun `N11 constructors snapshot inputs and retain structural hash membership`() {
        val details = linkedMapOf("sheet" to "Fixture", "cell" to "J8")
        val content = PublicDiagnosticContent("Fixture", "source", details)
        val equalContent = PublicDiagnosticContent("Fixture", "source", mapOf("cell" to "J8", "sheet" to "Fixture"))
        val hash = content.hashCode()
        val input = linkedSetOf(content)
        val preserve = PublicDiagnosticRule.Preserve(input)
        val reference = PublicDiagnosticRule.ReferenceTemperature(input)
        val allowed = listOf(preserve.allowed, reference.allowed)

        details["cell"] = "changed"
        details.clear()
        input.clear()
        input += PublicDiagnosticContent("unapproved")

        assertEquals(equalContent, content)
        assertEquals(hash, content.hashCode())
        assertEquals(hash, equalContent.hashCode())
        for (set in allowed) {
            assertEquals(setOf(equalContent), set)
            assertTrue(equalContent in set)
        }
    }

    @Test
    fun `N12 parallel projection stays deterministic during rejected mutation attempts`() {
        val powerCode = "INVALID_TOTAL_POWER"
        val sheetCode = "FINNED_HOUSING_LEGACY_FIXED_CORRELATIONS"
        val power = staticFixture(powerCode, source = "sealed-housing-legacy")
        val sheet = staticFixture(sheetCode, source = "finned-housing-legacy")
        val powerSet = assertIs<PublicDiagnosticRule.Preserve>(PublicDiagnosticCatalog.find(powerCode)).allowed
        val details = assertIs<PublicDiagnosticRule.Preserve>(PublicDiagnosticCatalog.find(sheetCode)).allowed.single().details
        val start = CountDownLatch(1)
        val ready = CountDownLatch(4)
        val executor = Executors.newFixedThreadPool(4)
        try {
            val tasks = (0 until 4).map { worker ->
                executor.submit(Callable {
                    ready.countDown()
                    assertTrue(start.await(5, TimeUnit.SECONDS), "worker $worker start timeout")
                    repeat(32) {
                        if (worker % 2 == 0) {
                            assertFailsWith<UnsupportedOperationException> { (powerSet as MutableSet).clear() }
                            assertFailsWith<UnsupportedOperationException> { (details as MutableMap)["cell"] = "fixture" }
                        } else {
                            val expected = listOf(power, sheet, power)
                            assertEquals(expected, PublicDiagnosticPolicy.project(expected), "worker $worker projection $it")
                        }
                    }
                })
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS), "workers ready timeout")
            start.countDown()
            tasks.forEach { it.get(5, TimeUnit.SECONDS) }
            assertEquals(listOf(power, sheet), PublicDiagnosticPolicy.project(listOf(power, sheet)))
        } finally {
            start.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS), "executor termination timeout")
        }
    }

    @Test
    fun `public projection leaves original failure diagnostics available to the mapper`() {
        val physical = staticFixture("INVALID_TOTAL_POWER", source = "sealed-housing-legacy")
        val reserved = Diagnostic(
            "CALCULATION_EXECUTION_FAILED",
            "private failure",
            DiagnosticSeverity.ERROR,
            "private source",
            mapOf("private" to "fixture")
        )
        for (severity in DiagnosticSeverity.entries) {
            val raw = listOf(physical, reserved.copy(severity = severity))
            val failure = CalculationResult.Failure(raw)
            val before = ErrorMapper.fromCalculationFailure(failure)
            val public = PublicDiagnosticPolicy.project(raw)

            assertEquals(reserved.copy(severity = severity), failure.diagnostics.last())
            assertEquals("Calculation could not be completed.", public.last().message)
            assertEquals(before, ErrorMapper.fromCalculationFailure(failure), severity.name)
            if (severity == DiagnosticSeverity.ERROR) {
                assertEquals(ProtocolErrorStage.INTERNAL, before.error.stage)
                assertEquals(ProtocolErrorCode.INTERNAL_ERROR, before.error.code)
                assertEquals(CliExitCode.INTERNAL_ERROR, before.exitCode)
            } else {
                assertEquals(ProtocolErrorStage.CALCULATION, before.error.stage)
                assertEquals(ProtocolErrorCode.CALCULATION_FAILED, before.error.code)
                assertEquals(CliExitCode.CALCULATION_FAILED, before.exitCode)
            }
        }
    }

    private fun assertCodeInventory(expected: Set<String>, actual: Set<String>) {
        val missing = expected - actual
        val unexpected = actual - expected
        assertTrue(
            missing.isEmpty() && unexpected.isEmpty(),
            "Missing codes: ${missing.sorted()}; unexpected codes: ${unexpected.sorted()}"
        )
    }

    private fun assertKnownFallback(input: Diagnostic, label: String) {
        assertEquals(
            Diagnostic(input.code, "A model diagnostic was reported.", input.severity),
            PublicDiagnosticPolicy.project(input),
            label
        )
    }

    private fun staticFixture(code: String, source: String?): Diagnostic {
        val fixture = fixtures.single { it.rule == "P" && it.code == code && it.tuple.source == source }
        return fixture.tuple.diagnostic(code, DiagnosticSeverity.valueOf(fixture.severity))
    }

    private fun PublicDiagnosticContent.asTuple() = Tuple(message, source, details)

    private data class Tuple(val message: String, val source: String?, val details: Map<String, String>) {
        fun diagnostic(code: String, severity: DiagnosticSeverity) = Diagnostic(code, message, severity, source, details)
    }

    private data class Fixture(val id: String, val rule: String, val code: String, val severity: String, val tuple: Tuple) {
        val label: String get() = "$id $code"
    }

    private companion object {
        const val referenceCode = "FINNED_HOUSING_INVALID_REFERENCE_TEMPERATURE"

        val fixtures: List<Fixture> = checkNotNull(
            PublicDiagnosticCatalogTest::class.java.getResourceAsStream("public-diagnostic-catalog.tsv")
        ).bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.filterNot { it.startsWith("#") }.map { line ->
                val fields = line.split('\t')
                check(fields.size >= 6 && fields.size % 2 == 0) { "Invalid catalog fixture: $line" }
                val details = fields.drop(6).chunked(2).associate { (key, value) -> key to value }
                Fixture(fields[0], fields[1], fields[2], fields[3], Tuple(fields[4], fields[5].takeUnless { it == "-" }, details))
            }.toList().also { parsed ->
                check(parsed.map { it.id }.toSet().size == parsed.size) { "Fixture IDs must be unique" }
            }
        }
    }
}
