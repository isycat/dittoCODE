package ditto.ide

import ditto.ide.code.TextBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A file read in pieces opens as the same text, in the same encoding, as one read whole. */
class DecodedStreamTest {
    @Test
    fun decodeStreamMatchesDecodeAcrossEveryChunkSizeAndEncoding() {
        val cases = listOf(
            "empty" to ByteArray(0),
            "utf8-ascii-crlf" to "one\r\ntwo\r\nthree\r\n".encodeToByteArray(),
            "utf8-mixed-breaks" to "a\rb\r\nc\nd\r".encodeToByteArray(),
            "utf8-multibyte" to "café € 😀\nline2 😀é€\r\nend".encodeToByteArray(),
            "utf8-bom" to (byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "héllo 😀\nworld".encodeToByteArray()),
            "utf16le-bom-pairs" to TextEncoding(TextCharset.UTF_16LE, bom = true).encode("a😀é\r\nb\uD83D\uDE00c\n"),
            "utf16be-bom-pairs" to TextEncoding(TextCharset.UTF_16BE, bom = true).encode("a😀é\r\nb\uD83D\uDE00c\n"),
            // Lone high surrogate, high+high+low, lone low surrogate, and trailing odd byte in UTF-16LE/BE.
            "utf16le-broken-surrogates" to byteArrayOf(
                0xFF.toByte(), 0xFE.toByte(),
                0x00, 0xD8.toByte(), 0x01, 0xD8.toByte(), 0x00, 0xDC.toByte(),
                0x41, 0x00, 0x00, 0xD8.toByte(), 0x42,
            ),
            "utf16be-broken-surrogates" to byteArrayOf(
                0xFE.toByte(), 0xFF.toByte(),
                0xD8.toByte(), 0x00, 0xD8.toByte(), 0x01, 0xDC.toByte(), 0x00,
                0x00, 0x41, 0xD8.toByte(), 0x00, 0x42,
            ),
            "latin1-in-head" to byteArrayOf('a'.code.toByte(), 0xE9.toByte(), '\n'.code.toByte(), 0xFF.toByte()),
            "latin1-after-8k" to ("x".repeat(9000).encodeToByteArray() + byteArrayOf(0xC3.toByte(), 0x28.toByte(), '\n'.code.toByte())),
            "latin1-truncated-utf8-eof" to ("hello ".encodeToByteArray() + byteArrayOf(0xF0.toByte(), 0x9F.toByte())),
            "latin1-with-utf8-bom" to (byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), 'a'.code.toByte(), 0x80.toByte())),
            "binary-nul" to byteArrayOf('a'.code.toByte(), 0, 'b'.code.toByte()),
        )
        for ((name, bytes) in cases) {
            val expected = CodeDocuments.decode(bytes)
            for (chunkSize in listOf(1, 2, 3, 4, 7, 13, 64, 4096, 8192, 65536)) {
                val got = CodeDocuments.decodeStream { onChunk ->
                    val buf = ByteArray(chunkSize)
                    var off = 0
                    while (off < bytes.size) {
                        val n = minOf(chunkSize, bytes.size - off)
                        bytes.copyInto(buf, 0, off, off + n)
                        if (!onChunk(buf, n)) break
                        off += n
                    }
                    true
                }
                if (expected == null) {
                    assertNull(got, "$name chunk=$chunkSize should reject binary")
                } else {
                    assertTrue(got != null, "$name chunk=$chunkSize should decode")
                    val expectedBuffer = TextBuffer(expected.text)
                    assertEquals(expected.encoding, got.encoding, "$name chunk=$chunkSize encoding")
                    assertEquals(expectedBuffer.lineSeparator, got.buffer.lineSeparator, "$name chunk=$chunkSize separator")
                    assertEquals(expectedBuffer.lineCount, got.buffer.lineCount, "$name chunk=$chunkSize lineCount")
                    assertEquals(expectedBuffer.length, got.buffer.length, "$name chunk=$chunkSize length")
                    assertEquals(expectedBuffer.text, got.buffer.text, "$name chunk=$chunkSize text")
                }
            }
        }
    }

    @Test
    fun textBufferBuilderMatchesAcrossMultipleBlocks() {
        val raw = (1..2500).joinToString("\r\n") { "line-$it-€-😀" } + "\r\n"
        val expected = TextBuffer(raw)
        for (step in listOf(1, 5, 64, 1024, 4096)) {
            val builder = TextBuffer.Builder()
            var i = 0
            while (i < raw.length) {
                val end = minOf(raw.length, i + step)
                builder.append(raw.substring(i, end))
                i = end
            }
            val got = builder.build()
            assertEquals(expected.lineSeparator, got.lineSeparator, "step=$step separator")
            assertEquals(expected.lineCount, got.lineCount, "step=$step lineCount")
            assertEquals(expected.length, got.length, "step=$step length")
            for (line in listOf(0, 1, 1023, 1024, 1025, 2047, 2048, expected.lineCount - 1)) {
                assertEquals(expected.line(line), got.line(line), "step=$step line=$line")
            }
            assertEquals(expected.text, got.text, "step=$step full text")
        }
    }
}
