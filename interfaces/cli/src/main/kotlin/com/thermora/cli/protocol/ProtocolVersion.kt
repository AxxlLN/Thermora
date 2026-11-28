package com.thermora.cli.protocol

/**
 * Supported versions of the Thermora CLI protocol.
 *
 * Protocol versions are independent of CLI, Core
 * and calculation model versions.
 */
internal object ProtocolVersion {

    const val V1: Int = 1

    const val CURRENT: Int = V1

    val supported: List<Int>
        get() = listOf(V1)

    fun isSupported(version: Int): Boolean =
        version == V1
}