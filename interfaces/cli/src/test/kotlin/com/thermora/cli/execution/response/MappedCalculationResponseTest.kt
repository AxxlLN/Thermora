package com.thermora.cli.execution.response

import com.thermora.cli.execution.CliExitCode
import com.thermora.cli.protocol.error.ProtocolError
import com.thermora.cli.protocol.error.ProtocolErrorCode
import com.thermora.cli.protocol.error.ProtocolErrorStage
import com.thermora.cli.protocol.response.ResponseEnvelope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class MappedCalculationResponseTest {

    @Test
    fun `should accept successful response with success exit code`() {

        val response = successResponse()

        val mapped = MappedCalculationResponse(
            response = response,
            intendedExit = CliExitCode.SUCCESS
        )

        assertSame(response, mapped.response)
        assertEquals(
            CliExitCode.SUCCESS,
            mapped.intendedExit
        )
    }

    @Test
    fun `should reject successful response with invalid request exit code`() {

        assertFailsWith<IllegalArgumentException> {

            MappedCalculationResponse(
                response = successResponse(),
                intendedExit = CliExitCode.INVALID_REQUEST
            )
        }
    }

    @Test
    fun `should reject successful response with calculation failure exit code`() {

        assertFailsWith<IllegalArgumentException> {

            MappedCalculationResponse(
                response = successResponse(),
                intendedExit = CliExitCode.CALCULATION_FAILED
            )
        }
    }

    @Test
    fun `should reject successful response with internal error exit code`() {

        assertFailsWith<IllegalArgumentException> {

            MappedCalculationResponse(
                response = successResponse(),
                intendedExit = CliExitCode.INTERNAL_ERROR
            )
        }
    }

    @Test
    fun `should reject failed response with success exit code`() {

        assertFailsWith<IllegalArgumentException> {

            MappedCalculationResponse(
                response = failureResponse(),
                intendedExit = CliExitCode.SUCCESS
            )
        }
    }

    @Test
    fun `should accept failed response with invalid request exit code`() {

        val response = failureResponse()

        val mapped = MappedCalculationResponse(
            response = response,
            intendedExit = CliExitCode.INVALID_REQUEST
        )

        assertSame(response, mapped.response)
        assertEquals(
            CliExitCode.INVALID_REQUEST,
            mapped.intendedExit
        )
    }

    @Test
    fun `should accept failed response with calculation failure exit code`() {

        val response = failureResponse()

        val mapped = MappedCalculationResponse(
            response = response,
            intendedExit = CliExitCode.CALCULATION_FAILED
        )

        assertSame(response, mapped.response)
        assertEquals(
            CliExitCode.CALCULATION_FAILED,
            mapped.intendedExit
        )
    }

    @Test
    fun `should accept failed response with internal error exit code`() {

        val response = failureResponse()

        val mapped = MappedCalculationResponse(
            response = response,
            intendedExit = CliExitCode.INTERNAL_ERROR
        )

        assertSame(response, mapped.response)
        assertEquals(
            CliExitCode.INTERNAL_ERROR,
            mapped.intendedExit
        )
    }

    @Test
    fun `copy should preserve response invariants`() {

        val mapped = MappedCalculationResponse(
            response = successResponse(),
            intendedExit = CliExitCode.SUCCESS
        )

        assertFailsWith<IllegalArgumentException> {

            mapped.copy(
                intendedExit = CliExitCode.INTERNAL_ERROR
            )
        }
    }

    @Test
    fun `copy should reject incompatible response replacement`() {

        val mapped = MappedCalculationResponse(
            response = successResponse(),
            intendedExit = CliExitCode.SUCCESS
        )

        assertFailsWith<IllegalArgumentException> {

            mapped.copy(
                response = failureResponse()
            )
        }
    }

    @Test
    fun `copy should preserve valid combinations`() {

        val original = MappedCalculationResponse(
            response = successResponse(),
            intendedExit = CliExitCode.SUCCESS
        )

        val response = failureResponse()

        val copied = original.copy(
            response = response,
            intendedExit = CliExitCode.CALCULATION_FAILED
        )

        assertSame(response, copied.response)

        assertEquals(
            CliExitCode.CALCULATION_FAILED,
            copied.intendedExit
        )

        assertEquals(
            CliExitCode.SUCCESS,
            original.intendedExit
        )
    }

    private fun successResponse(): ResponseEnvelope.Success =
        ResponseEnvelope.Success(
            requestId = "request-001",
            data = "{}"
        )

    private fun failureResponse(): ResponseEnvelope.Failure =
        ResponseEnvelope.Failure(
            requestId = "request-001",
            error = ProtocolError(
                stage = ProtocolErrorStage.CALCULATION,
                code = ProtocolErrorCode.CALCULATION_FAILED,
                message = "Calculation could not be completed"
            )
        )
}
