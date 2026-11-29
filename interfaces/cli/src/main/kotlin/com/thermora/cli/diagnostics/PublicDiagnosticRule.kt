package com.thermora.cli.diagnostics

import java.util.Collections

/**
 * An approved public representation of diagnostic content.
 *
 * Severity is intentionally excluded because it must
 * be preserved from the original diagnostic.
 */
internal class PublicDiagnosticContent(
    val message: String,
    val source: String? = null,
    details: Map<String, String> = emptyMap()
) {
    val details: Map<String, String> = Collections.unmodifiableMap(LinkedHashMap(details))

    override fun equals(other: Any?): Boolean =
        other is PublicDiagnosticContent &&
                message == other.message && source == other.source && details == other.details

    override fun hashCode(): Int {
        var result = message.hashCode()
        result = 31 * result + (source?.hashCode() ?: 0)
        return 31 * result + details.hashCode()
    }
}

/**
 * Publication rules for known Core diagnostic codes.
 */
internal sealed interface PublicDiagnosticRule {

    /**
     * Replaces untrusted content with fixed public content.
     */
    data class Sanitize(
        val message: String,
        val source: String? = null
    ) : PublicDiagnosticRule

    /**
     * Allows only complete approved content tuples.
     */
    class Preserve(allowed: Set<PublicDiagnosticContent>) : PublicDiagnosticRule {
        val allowed: Set<PublicDiagnosticContent> = Collections.unmodifiableSet(LinkedHashSet(allowed))
    }

    /**
     * Finned housing reference temperature diagnostic.
     *
     * Supports approved static tuples and a restricted
     * dynamic enclosure temperature representation.
     */
    class ReferenceTemperature(allowed: Set<PublicDiagnosticContent>) : PublicDiagnosticRule {
        val allowed: Set<PublicDiagnosticContent> = Collections.unmodifiableSet(LinkedHashSet(allowed))
    }

    /**
     * Finned housing wall gap diagnostic.
     *
     * Allows only the approved message and wall indices.
     */
    data object WallParameters : PublicDiagnosticRule
}
