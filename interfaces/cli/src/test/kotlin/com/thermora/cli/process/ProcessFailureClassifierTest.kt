package com.thermora.cli.process

import com.thermora.cli.execution.error.ErrorMapper
import java.io.IOException
import java.io.InterruptedIOException
import java.io.UncheckedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ProcessFailureClassifierTest {

    @Test
    fun `classifier should classify ordinary runtime exceptions as recoverable`() {

        val exceptions = listOf(
            RuntimeException(SECRET),
            IllegalArgumentException(SECRET),
            IllegalStateException(SECRET),
            NullPointerException(SECRET),
            SecurityException(SECRET),
            ArithmeticException(SECRET),
            UnsupportedOperationException(SECRET)
        )

        exceptions.forEach(::assertRecoverable)
    }

    @Test
    fun `classifier should classify checked exceptions as recoverable`() {

        assertRecoverable(Exception(SECRET))
    }

    @Test
    fun `classifier should classify IOException as recoverable`() {

        assertRecoverable(IOException(SECRET))
    }

    @Test
    fun `classifier should classify UncheckedIOException as recoverable`() {

        assertRecoverable(
            UncheckedIOException(
                IOException(SECRET)
            )
        )
    }

    @Test
    fun `classifier should classify InterruptedException as interruption`() {

        val result = classify(
            InterruptedException(SECRET)
        )

        assertSame(
            ProcessFailure.Interrupted,
            result
        )
    }

    @Test
    fun `classifier should classify CancellationException as cancellation`() {

        val result = classify(
            CancellationException(SECRET)
        )

        assertSame(
            ProcessFailure.Cancelled,
            result
        )
    }

    @Test
    fun `classifier should classify InterruptedIOException as interruption`() {

        val result = classify(
            InterruptedIOException(SECRET)
        )

        assertSame(
            ProcessFailure.Interrupted,
            result
        )
    }

    @Test
    fun `classifier should classify socket timeout as recoverable`() {

        assertRecoverable(
            SocketTimeoutException(SECRET)
        )
    }

    @Test
    fun `classifier should classify wrapped InterruptedIOException as interruption`() {

        val result = classify(
            UncheckedIOException(
                InterruptedIOException(SECRET)
            )
        )

        assertSame(
            ProcessFailure.Interrupted,
            result
        )
    }

    @Test
    fun `classifier should classify wrapped socket timeout as recoverable`() {

        assertRecoverable(
            UncheckedIOException(
                SocketTimeoutException(SECRET)
            )
        )
    }

    @Test
    fun `classifier should prioritize existing interruption state`() {

        val exceptions = listOf(
            IllegalStateException(SECRET),
            IOException(SECRET),
            SocketTimeoutException(SECRET),
            CancellationException(SECRET),
            UncheckedIOException(IOException(SECRET))
        )

        exceptions.forEach { exception ->

            val result = classify(
                exception = exception,
                interrupted = true
            )

            assertSame(
                ProcessFailure.Interrupted,
                result
            )
        }
    }

    @Test
    fun `classifier should not infer interruption from arbitrary wrapped exception`() {

        assertRecoverable(
            IllegalStateException(
                SECRET,
                InterruptedException(SECRET)
            )
        )
    }

    @Test
    fun `classifier should not infer cancellation from arbitrary wrapped exception`() {

        assertRecoverable(
            IllegalStateException(
                SECRET,
                CancellationException(SECRET)
            )
        )
    }

    @Suppress("DEPRECATION")
    @Test
    fun `classifier should propagate exception containing fatal cause`() {

        val errors = listOf(
            LinkageError(SECRET),
            OutOfMemoryError(SECRET),
            StackOverflowError(SECRET),
            ThreadDeath(),
            AssertionError(SECRET),
            ExceptionInInitializerError(SECRET)
        )

        errors.forEach { error ->

            val original = IllegalStateException(
                SECRET,
                error
            )

            val thrown =
                assertFailsWith<IllegalStateException> {

                    classify(original)
                }

            assertSame(original, thrown)
            assertSame(error, thrown.cause)
        }
    }

    @Test
    fun `classifier should propagate exception containing suppressed Error`() {

        val original = IllegalStateException(SECRET)

        val suppressed = LinkageError(SECRET)

        original.addSuppressed(suppressed)

        val thrown =
            assertFailsWith<IllegalStateException> {

                classify(original)
            }

        assertSame(original, thrown)

        assertSame(
            suppressed,
            thrown.suppressed.single()
        )
    }

    @Test
    fun `classifier should detect deeply nested Error`() {

        val nested = IOException(SECRET)

        nested.addSuppressed(
            LinkageError(SECRET)
        )

        val original = IllegalStateException(
            SECRET,
            RuntimeException(SECRET, nested)
        )

        val thrown =
            assertFailsWith<IllegalStateException> {

                classify(original)
            }

        assertSame(original, thrown)
    }

    @Test
    fun `classifier should prioritize fatal graph over interruption`() {

        val original = InterruptedException(SECRET)

        original.addSuppressed(
            LinkageError(SECRET)
        )

        val thrown =
            assertFailsWith<InterruptedException> {

                classify(
                    exception = original,
                    interrupted = true
                )
            }

        assertSame(original, thrown)
    }

    @Test
    fun `classifier should prioritize fatal graph over cancellation`() {

        val original = CancellationException(SECRET)

        original.addSuppressed(
            LinkageError(SECRET)
        )

        for (interrupted in listOf(false, true)) {
            val thrown = assertFailsWith<CancellationException> {
                classify(original, interrupted)
            }
            assertSame(original, thrown)
        }
    }

    @Test
    fun `classifier should handle cyclic cause references`() {

        val first = IllegalStateException(SECRET)

        val second = IllegalStateException(SECRET)

        first.initCause(second)

        second.initCause(first)

        assertRecoverable(first)
    }

    @Test
    fun `classifier should handle cyclic suppressed references`() {

        val first = IllegalStateException(SECRET)

        val second = IllegalStateException(SECRET)

        first.addSuppressed(second)

        second.addSuppressed(first)

        assertRecoverable(first)
    }

    @Test
    fun `classifier should detect Error inside cyclic graph`() {

        val first = IllegalStateException(SECRET)

        val second = IllegalStateException(SECRET)

        first.addSuppressed(second)

        second.addSuppressed(first)

        second.addSuppressed(
            LinkageError(SECRET)
        )

        val thrown =
            assertFailsWith<IllegalStateException> {

                classify(first)
            }

        assertSame(first, thrown)
    }

    @Test
    fun `classifier should accept throwable graph at traversal limit`() {

        val original = createExceptionChain(256)

        assertRecoverable(original)
    }

    @Test
    fun `classifier should reject throwable graph exceeding traversal limit`() {

        val original = createExceptionChain(257)

        val thrown =
            assertFailsWith<IllegalStateException> {

                classify(original)
            }

        assertSame(original, thrown)
    }

    @Test
    fun `classifier should count shared throwable references only once`() {

        val shared = IOException(SECRET)

        val original = IllegalStateException(
            SECRET,
            shared
        )

        repeat(300) {

            original.addSuppressed(shared)
        }

        assertRecoverable(original)
    }

    @Test
    fun `classifier should bound references independently of unique nodes`() {
        val shared = IOException(SECRET)
        val original = IllegalStateException(SECRET, shared)
        repeat(4095) { original.addSuppressed(shared) }
        assertRecoverable(original)

        original.addSuppressed(shared)
        assertSame(original, assertFailsWith<IllegalStateException> {
            classify(original)
        })
    }

    @Test
    fun `classifier should classify unchecked IO using the cause read by the graph walk`() {
        var rootReads = 0
        var sharedReads = 0
        val shared = object : IOException(SECRET) {
            override val cause: Throwable?
                get() {
                    sharedReads++
                    return null
                }
        }
        val original = object : UncheckedIOException(shared) {
            override val cause: IOException
                get() = if (rootReads++ == 0) shared else InterruptedIOException(SECRET)
        }
        repeat(3) { original.addSuppressed(shared) }

        assertRecoverable(original)
        assertEquals(1, rootReads)
        assertEquals(1, sharedReads)
    }

    @Test
    fun `classifier should preserve original wrapper when a cause accessor throws an exception`() {
        val original = object : IllegalStateException(SECRET) {
            override val cause: Throwable?
                get() = throw IllegalArgumentException(SECRET)
        }
        assertSame(original, assertFailsWith<IllegalStateException> {
            classify(original)
        })
    }

    @Test
    fun `classifier should propagate a fatal accessor error unchanged`() {
        val fatal = LinkageError(SECRET)
        val original = object : IllegalStateException(SECRET) {
            override val cause: Throwable?
                get() = throw fatal
        }
        assertSame(fatal, assertFailsWith<LinkageError> { classify(original) })
    }

    @Test
    fun `classifier should not expose exception message`() {

        val result = assertIs<ProcessFailure.Recoverable>(
            classify(
                IllegalStateException(SECRET)
            )
        )

        assertEquals(
            ErrorMapper.internalError(),
            result.error
        )

        assertFalse(
            result.toString().contains(SECRET)
        )
    }

    @Test
    fun `classifier should not expose cause or suppressed messages`() {

        val original = IllegalStateException(
            SECRET,
            IOException(CAUSE_SECRET)
        )

        original.addSuppressed(
            IOException(SUPPRESSED_SECRET)
        )

        val result = assertIs<ProcessFailure.Recoverable>(
            classify(original)
        )

        val representation = result.toString()

        assertFalse(representation.contains(SECRET))
        assertFalse(representation.contains(CAUSE_SECRET))
        assertFalse(representation.contains(SUPPRESSED_SECRET))
    }

    @Test
    fun `classifier should not set thread interruption flag`() {

        withInterruptState(false) {

            val result = classify(
                InterruptedException(SECRET)
            )

            assertSame(
                ProcessFailure.Interrupted,
                result
            )

            assertFalse(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Test
    fun `classifier should not clear thread interruption flag`() {

        withInterruptState(true) {

            val result = classify(
                exception = IOException(SECRET),
                interrupted = true
            )

            assertSame(
                ProcessFailure.Interrupted,
                result
            )

            assertTrue(
                Thread.currentThread().isInterrupted
            )
        }
    }

    @Test
    fun `classifier should preserve interrupt flag when propagating exception`() {

        withInterruptState(true) {

            val original = IllegalStateException(
                SECRET,
                LinkageError(SECRET)
            )

            val thrown =
                assertFailsWith<IllegalStateException> {

                    classify(
                        exception = original,
                        interrupted = true
                    )
                }

            assertSame(original, thrown)

            assertTrue(
                Thread.currentThread().isInterrupted
            )
        }
    }

    private fun classify(
        exception: Exception,
        interrupted: Boolean = false
    ): ProcessFailure {

        return ProcessFailureClassifier.classify(
            exception = exception,
            interrupted = interrupted
        )
    }

    private fun assertRecoverable(
        exception: Exception
    ) {

        val result = assertIs<ProcessFailure.Recoverable>(
            classify(exception)
        )

        assertEquals(
            ErrorMapper.internalError(),
            result.error
        )
    }

    private fun createExceptionChain(
        size: Int
    ): IllegalStateException {

        require(size > 0)

        var current = IllegalStateException(SECRET)

        repeat(size - 1) {

            current = IllegalStateException(
                SECRET,
                current
            )
        }

        return current
    }

    private fun withInterruptState(
        interrupted: Boolean,
        action: () -> Unit
    ) {

        val previous = Thread.interrupted()

        try {

            if (interrupted) {
                Thread.currentThread().interrupt()
            }

            action()

        } finally {

            Thread.interrupted()

            if (previous) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private companion object {

        const val SECRET =
            "PRIVATE_EXCEPTION_MESSAGE_001"

        const val CAUSE_SECRET =
            "PRIVATE_CAUSE_MESSAGE_002"

        const val SUPPRESSED_SECRET =
            "PRIVATE_SUPPRESSED_MESSAGE_003"
    }
}
