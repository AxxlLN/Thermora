package com.thermora.cli.schema

import com.thermora.application.ports.snapshot.SnapshotSchema
import com.thermora.cli.binding.DefaultModelBindings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SchemaResourceCatalogTest {

    @Test
    fun `rejects a repeated schema key before an entry can be overwritten`() {
        val key = SnapshotSchema("test.schema", 1)

        assertFailsWith<IllegalStateException> {
            SchemaResourceCatalog.checkedResources(
                key to "model-v1/First.schema.json",
                key.copy() to "model-v1/Second.schema.json"
            )
        }
    }

    @Test
    fun `rejects paths shared by distinct schema keys`() {
        val path = "model-v1/Shared.schema.json"

        assertFailsWith<IllegalStateException> {
            SchemaResourceCatalog.checkedResources(
                SnapshotSchema("test.schema", 1) to path,
                SnapshotSchema("test.schema", 2) to path
            )
        }
    }

    @Test
    fun `catalog contains exactly twelve schemas`() {

        assertEquals(
            12,
            SchemaResourceCatalog.size
        )
    }

    @Test
    fun `catalog covers every default model schema`() {

        val bindings = DefaultModelBindings.create()

        assertEquals(6, bindings.size)

        for (binding in bindings) {

            assertNotNull(
                SchemaResourceCatalog.find(
                    binding.inputSchema
                )
            )

            assertNotNull(
                SchemaResourceCatalog.find(
                    binding.outputSchema
                )
            )
        }
    }

    @Test
    fun `every registered schema has unique resource path`() {

        val paths = DefaultModelBindings.create()
            .flatMap { binding ->

                listOf(
                    binding.inputSchema,
                    binding.outputSchema
                )
            }
            .map { schema ->

                assertNotNull(
                    SchemaResourceCatalog.find(schema)
                )
            }

        assertEquals(12, paths.size)

        assertEquals(12, paths.toSet().size)
    }

    @Test
    fun `resolves sealed housing input resource`() {

        assertEquals(
            "model-v1/SealedHousingLegacyInput.schema.json",
            SchemaResourceCatalog.find(
                SnapshotSchema(
                    id = "thermora.sealed-housing.legacy.input",
                    version = 1
                )
            )
        )
    }

    @Test
    fun `resolves sealed housing output resource`() {

        assertEquals(
            "model-v1/SealedHousingLegacyOutput.schema.json",
            SchemaResourceCatalog.find(
                SnapshotSchema(
                    id = "thermora.sealed-housing.legacy.output",
                    version = 1
                )
            )
        )
    }

    @Test
    fun `rejects unknown schema identifier`() {

        assertNull(
            SchemaResourceCatalog.find(
                SnapshotSchema(
                    id = "thermora.unknown.input",
                    version = 1
                )
            )
        )
    }

    @Test
    fun `rejects unsupported schema version`() {

        assertNull(
            SchemaResourceCatalog.find(
                SnapshotSchema(
                    id = "thermora.sealed-housing.legacy.input",
                    version = 2
                )
            )
        )
    }

    @Test
    fun `schema identifier matching is case sensitive`() {

        assertNull(
            SchemaResourceCatalog.find(
                SnapshotSchema(
                    id = "THERMORA.SEALED-HOUSING.LEGACY.INPUT",
                    version = 1
                )
            )
        )
    }

    @Test
    fun `does not normalize schema identifiers`() {

        assertNull(
            SchemaResourceCatalog.find(
                SnapshotSchema(
                    id = " thermora.sealed-housing.legacy.input ",
                    version = 1
                )
            )
        )
    }

    @Test
    fun `does not resolve path traversal identifiers`() {

        val identifiers = listOf(
            "../secret",
            "../../secret.json",
            "/etc/passwd",
            "file:///etc/passwd",
            "https://example.com/schema.json",
            "model-v1/SealedHousingLegacyInput.schema.json"
        )

        for (identifier in identifiers) {

            assertNull(
                SchemaResourceCatalog.find(
                    SnapshotSchema(
                        id = identifier,
                        version = 1
                    )
                ),
                identifier
            )
        }
    }

    @Test
    fun `resource lookup is deterministic`() {

        val schema = SnapshotSchema(
            id = "thermora.sealed-housing.legacy.input",
            version = 1
        )

        val expected = assertNotNull(
            SchemaResourceCatalog.find(schema)
        )

        repeat(100) {

            assertEquals(
                expected,
                SchemaResourceCatalog.find(schema)
            )
        }
    }
}