package ditto.ide.textmate

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class NativeOnigurumaTest {
    private fun find(pattern: String, text: String, start: Int = 0): IntArray? =
        NativeOniguruma.search(assertNotNull(NativeOniguruma.compile(pattern), pattern), text.encodeToByteArray(), start)

    // Offsets are UTF-8 bytes: the e with an acute accent is two.
    @Test
    fun capturesAsByteOffsets() = assertContentEquals(intArrayOf(2, 9, 2, 6, 7, 9), find("(\\w+)-(\\w+)", "  abé-cd!"))

    @Test
    fun searchesFromTheStartGiven() = assertContentEquals(intArrayOf(4, 5), find("a", "a  ba", 1))

    // What joni, the JVM's own port, cannot read: lookbehinds of varying length, intervals high to low, code point lists.
    @Test
    fun readsWhatJoniCannot() {
        assertContentEquals(intArrayOf(6, 7), find("(?<=(?>[\"']|^)[\\t ]*+):", "  \"a\" : 1"))
        assertNotNull(NativeOniguruma.compile("a{2,0}"))
        assertContentEquals(intArrayOf(0, 6), find("\\x{FEFF FFFE}", "﻿￾"))
    }

    @Test
    fun noMatchIsNull() = assertNull(find("z", "abc"))

    @Test
    fun anUnreadableExpressionIsNull() = assertNull(NativeOniguruma.compile("(unclosed"))
}
