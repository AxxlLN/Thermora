package com.thermora.cli.protocol.json

internal fun requireProtocolUnicode(text: String) {
    var index = 0
    while (index < text.length) {
        val char = text[index++]
        if (char.isHighSurrogate()) {
            if (index == text.length || !text[index].isLowSurrogate()) throw InvalidProtocolJson()
            index++
        } else if (char.isLowSurrogate()) {
            throw InvalidProtocolJson()
        }
    }
}
