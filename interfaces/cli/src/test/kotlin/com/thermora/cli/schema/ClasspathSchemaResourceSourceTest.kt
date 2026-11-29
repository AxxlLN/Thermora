package com.thermora.cli.schema

import com.thermora.cli.binding.DefaultModelBindings
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClasspathSchemaResourceSourceTest {

    @Test
    fun `opens every registered schema resource`() {

        val schemas = DefaultModelBindings.create()
            .flatMap { binding ->

                listOf(
                    binding.inputSchema,
                    binding.outputSchema
                )
            }

        for (schema in schemas) {

            val path = assertNotNull(
                SchemaResourceCatalog.find(schema)
            )

            val stream = assertNotNull(
                ClasspathSchemaResourceSource.open(path)
            )

            stream.use {

                val bytes = it.readBytes()

                assertTrue(
                    bytes.isNotEmpty(),
                    path
                )

                assertTrue(
                    bytes.size <=
                            SchemaResourceLoader.MAX_RESOURCE_BYTES,
                    path
                )
            }
        }
    }

    @Test
    fun `returns null for missing resource`() {

        assertNull(
            ClasspathSchemaResourceSource.open(
                "model-v1/Nonexistent.schema.json"
            )
        )
    }

    @Test
    fun `opens independent resource streams`() {

        val path =
            "model-v1/SealedHousingLegacyInput.schema.json"

        val first = assertNotNull(
            ClasspathSchemaResourceSource.open(path)
        ).use {
            it.readBytes()
        }

        val second = assertNotNull(
            ClasspathSchemaResourceSource.open(path)
        ).use {
            it.readBytes()
        }

        assertContentEquals(first, second)
    }

    @Test
    fun `resource streams maintain independent read positions`() {

        val path =
            "model-v1/SealedHousingLegacyInput.schema.json"

        assertNotNull(
            ClasspathSchemaResourceSource.open(path)
        ).use { first ->

            assertNotNull(
                ClasspathSchemaResourceSource.open(path)
            ).use { second ->

                val expected = first.read()

                assertTrue(expected >= 0)

                first.read()

                assertTrue(
                    second.read() == expected
                )
            }
        }
    }
}