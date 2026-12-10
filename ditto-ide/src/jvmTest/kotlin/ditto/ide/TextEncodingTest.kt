package ditto.ide

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** The code editor's own character sets read and write text as Java's do, which they replace in common code. */
class TextEncodingTest {
    private val jdk = mapOf(
        TextCharset.UTF_8 to Charsets.UTF_8,
        TextCharset.UTF_16LE to Charsets.UTF_16LE,
        TextCharset.UTF_16BE to Charsets.UTF_16BE,
        TextCharset.ISO_8859_1 to Charsets.ISO_8859_1,
    )

    /** Text with every kind of character the encoders treat apart: ASCII, two and three bytes, pairs, lone surrogates. */
    private fun text(random: Random): String = buildString {
        repeat(random.nextInt(0, 40)) {
            when (random.nextInt(7)) {
                0 -> append('a' + random.nextInt(26))
                1 -> append((0x80 + random.nextInt(0x780)).toChar())
                2 -> append((0x800 + random.nextInt(0xD000)).toChar())
                3 -> append("😀")
                4 -> append((0xD800 + random.nextInt(0x400)).toChar())
                5 -> append((0xDC00 + random.nextInt(0x400)).toChar())
                else -> append('\n')
            }
        }
    }

    @Test
    fun encodesAsJava() {
        val random = Random(7)
        repeat(20_000) {
            val text = text(random)
            for ((ours, theirs) in jdk) {
                assertContentEquals(text.toByteArray(theirs), ours.encode(text), "$ours of ${text.map { it.code.toString(16) }}")
                assertEquals(theirs.newEncoder().canEncode(text), ours.canEncode(text), "$ours can encode ${text.map { it.code.toString(16) }}")
            }
            assertContentEquals(text.toByteArray(Charsets.UTF_8), utf8ByHand(text), "by hand, ${text.map { it.code.toString(16) }}")
        }
    }

    @Test
    fun decodesAsJava() {
        val random = Random(11)
        repeat(20_000) {
            val bytes = random.nextBytes(random.nextInt(0, 24))
            // Surrogates' bytes often, so pairs, lone ones and a high one before another unit all come up.
            for (i in bytes.indices) if (random.nextInt(3) == 0) bytes[i] = (0xD8 + random.nextInt(8)).toByte()
            for (ours in listOf(TextCharset.UTF_16LE, TextCharset.UTF_16BE, TextCharset.ISO_8859_1)) {
                assertEquals(String(bytes, jdk.getValue(ours)), ours.decode(bytes), "$ours of ${bytes.toList()}")
            }
        }
    }

    @Test
    fun writesLinesAsAWriterWould() {
        val lines = listOf("a", "😀é", "", "\uD800")
        for (charset in TextCharset.entries) for (bom in listOf(false, true)) {
            val encoding = TextEncoding(charset, bom)
            val out = java.io.ByteArrayOutputStream()
            encoding.write({ out.write(it) }, lines, "\r\n")
            assertContentEquals(encoding.encode(lines.joinToString("\r\n")), out.toByteArray(), "$encoding")
        }
    }
}
