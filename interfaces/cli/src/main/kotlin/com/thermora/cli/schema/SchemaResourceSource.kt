package com.thermora.cli.schema

import java.io.InputStream

/**
 * Opens a schema resource from a trusted resource location.
 *
 * A null result indicates that the resource does not exist.
 *
 * The caller owns the returned stream and must close it.
 */
internal fun interface SchemaResourceSource {

    fun open(resourcePath: String): InputStream?
}