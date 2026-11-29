package com.thermora.cli.schema

import com.thermora.application.ports.snapshot.SnapshotSchema

/**
 * Explicit catalog of JSON Schema resources supported by the CLI.
 *
 * Resource paths are defined exclusively by this catalog and
 * must never be constructed from external command arguments.
 *
 * Schema identity includes both the identifier and version.
 */
internal object SchemaResourceCatalog {

    private const val RESOURCE_DIRECTORY = "model-v1"

    private val resources = checkedResources(

        SnapshotSchema(
            id = "thermora.sealed-housing.legacy.input",
            version = 1
        ) to "$RESOURCE_DIRECTORY/SealedHousingLegacyInput.schema.json",

        SnapshotSchema(
            id = "thermora.sealed-housing.legacy.output",
            version = 1
        ) to "$RESOURCE_DIRECTORY/SealedHousingLegacyOutput.schema.json",

        SnapshotSchema(
            id = "thermora.internal-mixing.legacy.input",
            version = 1
        ) to "$RESOURCE_DIRECTORY/InternalMixingLegacyInput.schema.json",

        SnapshotSchema(
            id = "thermora.internal-mixing.legacy.output",
            version = 1
        ) to "$RESOURCE_DIRECTORY/InternalMixingLegacyOutput.schema.json",

        SnapshotSchema(
            id = "thermora.external-cooling.legacy.input",
            version = 1
        ) to "$RESOURCE_DIRECTORY/ExternalCoolingLegacyInput.schema.json",

        SnapshotSchema(
            id = "thermora.external-cooling.legacy.output",
            version = 1
        ) to "$RESOURCE_DIRECTORY/ExternalCoolingLegacyOutput.schema.json",

        SnapshotSchema(
            id = "thermora.finned-housing.legacy.input",
            version = 1
        ) to "$RESOURCE_DIRECTORY/FinnedHousingLegacyInput.schema.json",

        SnapshotSchema(
            id = "thermora.finned-housing.legacy.output",
            version = 1
        ) to "$RESOURCE_DIRECTORY/FinnedHousingLegacyOutput.schema.json",

        SnapshotSchema(
            id = "thermora.perforated-housing.legacy.input",
            version = 1
        ) to "$RESOURCE_DIRECTORY/PerforatedHousingLegacyInput.schema.json",

        SnapshotSchema(
            id = "thermora.perforated-housing.legacy.output",
            version = 1
        ) to "$RESOURCE_DIRECTORY/PerforatedHousingLegacyOutput.schema.json",

        SnapshotSchema(
            id = "thermora.forced-cooling.legacy.input",
            version = 1
        ) to "$RESOURCE_DIRECTORY/ForcedCoolingLegacyInput.schema.json",

        SnapshotSchema(
            id = "thermora.forced-cooling.legacy.output",
            version = 1
        ) to "$RESOURCE_DIRECTORY/ForcedCoolingLegacyOutput.schema.json"
    )

    internal fun checkedResources(
        vararg entries: Pair<SnapshotSchema, String>
    ): Map<SnapshotSchema, String> = buildMap(entries.size) {
        val paths = HashSet<String>(entries.size)
        for ((schema, path) in entries) {
            check(schema !in this) { "Duplicate schema resource keys" }
            check(paths.add(path)) { "Duplicate schema resource paths" }
            put(schema, path)
        }
    }

    fun find(schema: SnapshotSchema): String? =
        resources[schema]

    val size: Int
        get() = resources.size
}