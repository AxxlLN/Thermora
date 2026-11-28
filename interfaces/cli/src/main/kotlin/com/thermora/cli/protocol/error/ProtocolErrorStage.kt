package com.thermora.cli.protocol.error

/**
 * Processing stage at which a protocol error occurred.
 */
internal enum class ProtocolErrorStage(
    val wireValue: String
) {

    COMMAND("command"),

    TRANSPORT("transport"),

    PROTOCOL("protocol"),

    DISPATCH("dispatch"),

    INPUT("input"),

    VALIDATION("validation"),

    CALCULATION("calculation"),

    OUTPUT("output"),

    INTERNAL("internal")
}