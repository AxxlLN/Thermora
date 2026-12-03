package com.thermora.cli.transport

import com.thermora.cli.execution.failure.FailureScope
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.SocketTimeoutException

/**
 * Reads a complete CLI request from an input stream.
 *
 * The request size is limited in bytes before UTF-8
 * decoding takes place.
 *
 * The caller retains ownership of the input stream.
 */
internal class BoundedInputReader(
    private val maxRequestBytes: Int =
        TransportLimits.MAX_REQUEST_BYTES,
    private val failures: FailureScope = FailureScope()
) {

    init {
        require(
            maxRequestBytes in
                    1..TransportLimits.MAX_REQUEST_BYTES
        ) {
            "Request byte limit is outside the supported range"
        }
    }

    fun read(input: InputStream): InputReadResult {
        val bytes = try {
            readBytes(input)
        } catch (exception: InterruptedException) {
            Thread.currentThread().interrupt()
            throw exception
        } catch (exception: SocketTimeoutException) {
            return readFailure(exception)
        } catch (exception: InterruptedIOException) {
            throw exception
        } catch (exception: IOException) {
            return readFailure(exception)
        }

        return decode(bytes)
    }

    /** Reads without mapping stream exceptions. A null result denotes a size limit. */
    fun readBytes(input: InputStream): ByteArray? {
        val buffer = ByteArray(minOf(TransportLimits.READ_BUFFER_BYTES, maxRequestBytes))
        val output = ByteArrayOutputStream(buffer.size)

        while (true) {

            ensureNotInterrupted()

            val remaining = maxRequestBytes - output.size()

            if (remaining == 0) {

                val extraByte = input.read()

                ensureNotInterrupted()

                if (extraByte != -1) {
                    return null
                }

                break
            }

            val count = input.read(
                buffer,
                0,
                minOf(buffer.size, remaining)
            )

            ensureNotInterrupted()

            when {
                count == -1 -> break

                count == 0 -> {

                    val nextByte = input.read()

                    ensureNotInterrupted()

                    if (nextByte == -1) {
                        break
                    }

                    output.write(nextByte)
                }

                else -> output.write(buffer, 0, count)
            }
        }

        ensureNotInterrupted()
        return output.toByteArray()
    }

    fun decode(bytes: ByteArray?): InputReadResult =
        if (bytes == null) requestTooLarge() else StrictUtf8Decoder.decode(bytes, failures)

    private fun readFailure(exception: IOException): InputReadResult.Failure {
        failures.requireRecoveryAllowed(exception)
        ensureNotInterrupted()
        return inputReadFailed()
    }

    private fun inputReadFailed(): InputReadResult.Failure =
        InputReadResult.Failure(
            error = InputReadError.INPUT_READ_FAILED,
            message = "Failed to read request from input stream"
        )

    private fun requestTooLarge(): InputReadResult.Failure =
        InputReadResult.Failure(
            error = InputReadError.REQUEST_TOO_LARGE,
            message = "Request exceeds $maxRequestBytes bytes"
        )

    private fun ensureNotInterrupted() {
        if (Thread.currentThread().isInterrupted) {
            throw InterruptedException(
                "CLI request reading was interrupted"
            )
        }
    }
}