package com.thermora.cli

import com.thermora.cli.process.CliProcess
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.OutputStream
import kotlin.system.exitProcess

/**
 * JVM entry point of Thermora CLI.
 *
 * Delegates the complete command execution lifecycle
 * to CliProcess and terminates the JVM with the
 * resulting protocol exit code.
 */
fun main(args: Array<String>) {

    val exitCode = CliProcess(
        output = BorrowedOutputStream { FileOutputStream(FileDescriptor.out) },
        errorOutput = BorrowedOutputStream { FileOutputStream(FileDescriptor.err) }
    ).execute(args)

    exitProcess(exitCode.code)
}

/**
 * Writes through to a borrowed stream without buffering or closing it.
 * The delegate is opened on the first write by the process using this stream.
 */
internal class BorrowedOutputStream(open: () -> OutputStream) : OutputStream() {
    private val delegate = lazy(LazyThreadSafetyMode.NONE, open)

    override fun write(value: Int) = delegate.value.write(value)

    override fun write(bytes: ByteArray, offset: Int, length: Int) =
        delegate.value.write(bytes, offset, length)

    override fun flush() {
        if (delegate.isInitialized()) {
            delegate.value.flush()
        }
    }

    override fun close() = Unit
}
