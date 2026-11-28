package com.thermora.cli.protocol.response

/**
 * Status of a CLI protocol response.
 */
internal enum class ResponseStatus(
    val wireValue: String
) {

    SUCCESS("success"),

    FAILURE("failure")
}