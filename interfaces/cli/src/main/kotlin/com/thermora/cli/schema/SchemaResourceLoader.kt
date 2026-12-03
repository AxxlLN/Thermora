package com.thermora.cli.schema

import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.exc.StreamConstraintsException
import com.fasterxml.jackson.core.exc.StreamReadException
import com.thermora.application.ports.snapshot.SnapshotSchema
import com.thermora.cli.execution.failure.FailureDisposition
import com.thermora.cli.execution.failure.FailureScope
import com.thermora.cli.protocol.json.InvalidProtocolJson
import com.thermora.cli.protocol.json.ProtocolJsonFactory
import com.thermora.cli.protocol.json.ProtocolJsonReader
import com.thermora.cli.transport.BoundedInputReader
import com.thermora.cli.transport.InputReadError
import com.thermora.cli.transport.InputReadResult
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.SocketTimeoutException

/**
 * Loads and validates registered runtime JSON Schema resources.
 *
 * Resource paths are resolved exclusively through the explicit
 * schema resource catalog.
 *
 * Validation covers:
 *
 * - bounded resource size;
 * - strict UTF-8 encoding;
 * - complete JSON object structure;
 * - duplicate field detection;
 * - Unicode scalar validity;
 * - schema identity and version;
 * - supported JSON Schema draft.
 *
 * This loader does not perform full JSON Schema meta-schema
 * validation or resolve schema references.
 */
internal class SchemaResourceLoader(
    private val source: SchemaResourceSource =
        ClasspathSchemaResourceSource,
    maxResourceBytes: Int = MAX_RESOURCE_BYTES,
    private val failures: FailureScope = FailureScope()
) {

    companion object {

        const val MAX_RESOURCE_BYTES = 256 * 1024

        private const val SUPPORTED_DRAFT =
            "https://json-schema.org/draft/2020-12/schema"
    }

    init {
        require(maxResourceBytes in 1..MAX_RESOURCE_BYTES) {
            "Schema resource byte limit is outside the supported range"
        }
    }

    private val inputReader =
        BoundedInputReader(
            maxRequestBytes = maxResourceBytes,
            failures = failures
        )

    fun load(schema: SnapshotSchema): SchemaLoadResult {

        ensureNotInterrupted()

        val resourcePath =
            SchemaResourceCatalog.find(schema)
                ?: return failure(
                    SchemaLoadError.SCHEMA_NOT_REGISTERED
                )

        val bytes = try {

            val stream = source.open(resourcePath)
                ?: run {
                    ensureNotInterrupted()

                    return failure(
                        SchemaLoadError.RESOURCE_NOT_FOUND
                    )
                }

            readAndClose(stream)

        } catch (exception: InterruptedException) {

            Thread.currentThread().interrupt()

            throw exception

        } catch (exception: SocketTimeoutException) {
            failures.requireRecoveryAllowed(exception)

            ensureNotInterrupted()

            return failure(
                SchemaLoadError.RESOURCE_READ_FAILED
            )

        } catch (exception: InterruptedIOException) {

            throw exception

        } catch (exception: IOException) {
            failures.requireRecoveryAllowed(exception)

            ensureNotInterrupted()

            return failure(
                SchemaLoadError.RESOURCE_READ_FAILED
            )
        }

        ensureNotInterrupted()

        return when (val readResult = inputReader.decode(bytes)) {

            is InputReadResult.Success ->
                validate(
                    schema = schema,
                    json = readResult.text
                )

            is InputReadResult.Failure ->
                failure(
                    mapReadError(readResult.error)
                )
        }
    }

    private fun readAndClose(stream: InputStream): ByteArray? {
        var primary: Throwable? = null
        var readRejected = false
        try {
            return try {
                ensureNotInterrupted()
                inputReader.readBytes(stream)
            } catch (exception: Exception) {
                // A recoverable decision remains provisional until cleanup completes.
                readRejected = failures.decision(exception).disposition == FailureDisposition.REJECTED
                throw exception
            }
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            val interruptedBeforeClose = Thread.currentThread().isInterrupted
            try {
                stream.close()
            } catch (close: Throwable) {
                val read = primary ?: throw close
                if (read !== close) {
                    read.addSuppressed(close)
                    // A Throwable with suppression disabled silently discards close.
                    if (read is Exception && !readRejected && read.suppressed.none { it === close }) {
                        if (close !is Exception ||
                            failures.decision(close, interruptedBeforeClose).disposition == FailureDisposition.REJECTED
                        ) {
                            throw close
                        }
                    }
                }
            } finally {
                if (interruptedBeforeClose) Thread.currentThread().interrupt()
            }
        }
    }

    private fun validate(
        schema: SnapshotSchema,
        json: String
    ): SchemaLoadResult = try {

        var schemaId: String? = null

        var schemaDraft: String? = null

        ProtocolJsonFactory
            .createParser(json)
            .use { parser ->

                val reader =
                    ProtocolJsonReader(parser, json)

                if (
                    reader.nextToken() !=
                    JsonToken.START_OBJECT
                ) {
                    throw InvalidProtocolJson()
                }

                reader.readObject { fieldName ->

                    ensureNotInterrupted()

                    when (fieldName) {

                        "\$id" ->
                            schemaId = reader.readString()

                        "\$schema" ->
                            schemaDraft = reader.readString()

                        else ->
                            reader.readValue()
                    }
                }

                if (reader.nextToken() != null) {
                    throw InvalidProtocolJson()
                }
            }

        ensureNotInterrupted()

        val expectedId =
            "urn:${schema.id}:${schema.version}"

        when {

            schemaId != expectedId ->
                failure(
                    SchemaLoadError.SCHEMA_ID_MISMATCH
                )

            schemaDraft != SUPPORTED_DRAFT ->
                failure(
                    SchemaLoadError.UNSUPPORTED_SCHEMA_DRAFT
                )

            else ->
                SchemaLoadResult.Success(json)
        }

    } catch (exception: InvalidProtocolJson) {
        failures.requireRecoveryAllowed(exception)

        failure(
            SchemaLoadError.INVALID_SCHEMA_JSON
        )

    } catch (exception: StreamConstraintsException) {
        failures.requireRecoveryAllowed(exception)

        failure(
            SchemaLoadError.INVALID_SCHEMA_JSON
        )

    } catch (exception: StreamReadException) {
        failures.requireRecoveryAllowed(exception)

        failure(
            SchemaLoadError.INVALID_SCHEMA_JSON
        )

    } catch (exception: InterruptedException) {

        Thread.currentThread().interrupt()

        throw exception
    }

    private fun mapReadError(
        error: InputReadError
    ): SchemaLoadError = when (error) {

        InputReadError.EMPTY_REQUEST ->
            SchemaLoadError.INVALID_SCHEMA_JSON

        InputReadError.INVALID_UTF8,
        InputReadError.UNEXPECTED_BOM ->
            SchemaLoadError.INVALID_RESOURCE_ENCODING

        InputReadError.REQUEST_TOO_LARGE ->
            SchemaLoadError.RESOURCE_TOO_LARGE

        InputReadError.INPUT_READ_FAILED ->
            SchemaLoadError.RESOURCE_READ_FAILED
    }

    private fun failure(
        error: SchemaLoadError
    ): SchemaLoadResult.Failure =
        SchemaLoadResult.Failure(error)

    private fun ensureNotInterrupted() {

        if (Thread.currentThread().isInterrupted) {

            throw InterruptedException(
                "Schema resource loading was interrupted"
            )
        }
    }
}