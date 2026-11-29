package com.thermora.cli.schema

import java.io.InputStream

/**
 * Loads schema resources from the application classpath.
 *
 * Resource resolution does not depend on the current
 * working directory.
 */
internal object ClasspathSchemaResourceSource :
    SchemaResourceSource {

    override fun open(resourcePath: String): InputStream? =
        ClasspathSchemaResourceSource::class.java
            .getResourceAsStream("/$resourcePath")
}