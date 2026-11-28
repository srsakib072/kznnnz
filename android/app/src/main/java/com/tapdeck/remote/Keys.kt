package com.tapdeck.remote

/** USB HID keyboard usage codes and modifier bits. */
object Keys {
    const val CTRL = 0x01
    const val SHIFT = 0x02
    const val ALT = 0x04
    const val WIN = 0x08

    val named: Map<String, Int> = mapOf(
        "enter" to 0x28, "esc" to 0x29, "backspace" to 0x2A, "tab" to 0x2B, "space" to 0x2C,
        "caps" to 0x39, "home" to 0x4A, "pgup" to 0x4B, "delete" to 0x4C, "end" to 0x4D,
        "pgdn" to 0x4E, "right" to 0x4F, "left" to 0x50, "down" to 0x51, "up" to 0x52
    ) + (1..12).associate { "f$it" to (0x39 + it) }

    fun forChar(c: Char): Int = when (c) {
        in 'a'..'z' -> 0x04 + (c - 'a')
        in '1'..'9' -> 0x1E + (c - '1')
        '0' -> 0x27
        '-' -> 0x2D
        '=' -> 0x2E
        '[' -> 0x2F
        ']' -> 0x30
        '\\' -> 0x31
        ';' -> 0x33
        '\'' -> 0x34
        '`' -> 0x35
        ',' -> 0x36
        '.' -> 0x37
        '/' -> 0x38
        else -> 0
    }
}
