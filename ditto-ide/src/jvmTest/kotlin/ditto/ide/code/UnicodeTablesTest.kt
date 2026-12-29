package ditto.ide.code

import java.io.File
import java.text.Normalizer
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

/**
 * [UnicodeTables] and the tables beside it are the JDK's: made here from the JDK the tests run on, and checked to be what
 * the file holds. `-Pditto.ide.unicode.write` writes them anew (a new JDK, a new Unicode).
 */
class UnicodeTablesTest {
    private val file = File("src/commonMain/kotlin/ditto/ide/code/UnicodeTables.kt")

    @Test
    fun tablesAreTheJdks() {
        val made = source()
        if (System.getProperty("ditto.ide.unicode.write") != null) {
            file.writeText(made)
            return
        }
        assertEquals(made, file.readText(), "UnicodeTables.kt is not the JDK's: write it anew with -Pditto.ide.unicode.write")
    }

    /** Every code point is what Java's Character says it is. */
    @Test
    fun everyCodePointIsWhatJavaSays() {
        for (cp in 0..0x10FFFF) {
            val type = Character.getType(cp)
            val mark = type == Character.NON_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt()
            if (Unicode.isMark(cp) != mark) assertEquals(mark, Unicode.isMark(cp), "U+%04X a mark".format(cp))
            val space = Character.isWhitespace(cp) || Character.isISOControl(cp)
            if (Unicode.isSpaceOrControl(cp) != space) assertEquals(space, Unicode.isSpaceOrControl(cp), "U+%04X white space".format(cp))
            val format = type == Character.FORMAT.toInt()
            if (Unicode.isFormat(cp) != format) assertEquals(format, Unicode.isFormat(cp), "U+%04X a format character".format(cp))
            val script = Character.UnicodeScript.of(cp)
            val expectedScript = script.name.takeIf { script != Character.UnicodeScript.COMMON && script != Character.UnicodeScript.INHERITED }
            if (Unicode.script(cp) != expectedScript) assertEquals(expectedScript, Unicode.script(cp), "U+%04X's script".format(cp))
            if (cp <= 0xFFFF) {
                val ident = Character.isJavaIdentifierPart(cp)
                if (isIdentifierPart(cp.toChar()) != ident) assertEquals(ident, isIdentifierPart(cp.toChar()), "U+%04X in a name".format(cp))
            }
        }
    }

    /** Which way text runs is what Java's Bidi says: words of both ways, digits, brackets, embeddings and isolates mixed. */
    @Test
    fun textRunsAsJavaSays() {
        val parts = listOf("a", "val x", " ", "1", "23", "(", ")", ".", ", ", "\"", "א", "שלום", "ا", "مرحبا", "٣", "\u202B", "\u202C", "\u2067", "\u2069", "\u200F", "é", "尺", "😀", "𐤀")
        val random = kotlin.random.Random(7)
        repeat(20_000) {
            val text = buildString { repeat(random.nextInt(1, 9)) { append(parts.random(random)) } }
            val bidi = java.text.Bidi(text, java.text.Bidi.DIRECTION_LEFT_TO_RIGHT)
            val java = List(text.length) { bidi.getLevelAt(it) }.takeIf { levels -> levels.any { it != 0 } }
            val got = Unicode.bidiLevels(text)?.map { it.toInt() }
            if (got != java) assertEquals(java, got, text.codePoints().toArray().joinToString { "U+%04X".format(it) })
        }
    }

    @Test
    fun everyCodePointNormalizesAsJavaDoes() {
        for (cp in 0..0x10FFFF) {
            if (cp in 0xD800..0xDFFF) continue
            val text = String(Character.toChars(cp))
            val nfc = Normalizer.normalize(text, Normalizer.Form.NFC)
            val got = Nfc.normalize(text)
            if (got != nfc) assertEquals(nfc, got, "U+%04X".format(cp))
            val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
            val nfcDecomposed = Normalizer.normalize(decomposed, Normalizer.Form.NFC)
            val gotDecomposed = Nfc.normalize(decomposed)
            if (gotDecomposed != nfcDecomposed) assertEquals(nfcDecomposed, gotDecomposed, "U+%04X decomposed".format(cp))
        }
    }

    @Test
    fun marksReorderAndComposeAsJavaDoes() {
        val marks = (0x300..0x36F).map { String(Character.toChars(it)) } + listOf("ͅ", "ְ", "़", "゙", "゚", "ᅡ", "ᆨ")
        val bases = listOf("a", "e", "o", "u", "A", "α", "ω", "क", "か", "ᄀ", "가", "ا", "", "́")
        for (base in bases) for (first in marks) for (second in marks) {
            val text = base + first + second
            val expected = Normalizer.normalize(text, Normalizer.Form.NFC)
            val got = Nfc.normalize(text)
            if (got != expected) assertEquals(expected, got, text.codePoints().toArray().joinToString { "U+%04X".format(it) })
        }
        val prose = "Ça va? Ἀθῆναι, 한국어, क़, ẹ́, 𝐀́, plain"
        assertEquals(Normalizer.normalize(prose, Normalizer.Form.NFC), Nfc.normalize(prose))
    }

    private fun source(): String = buildString {
        append("package ditto.ide.code\n\n")
        append("// Made by UnicodeTablesTest from the JDK the tests run on (Java ${Runtime.version().feature()}); write anew with -Pditto.ide.unicode.write.\n\n")
        append("/**\n")
        append(" * Unicode's properties the code view's shaping reads, as Java's Character has them: which code points are marks and\n")
        append(" * every code point's script. The JVM reads Java's own; a native program reads these, so both shape alike.\n")
        append(" */\n")
        append("internal object UnicodeTables {\n")
        table("The code points that are marks (Mn, Me, Mc): first and last of each range, in order.", "MARKS", hex(ranges { isMark(it) }))
        append("\n    /** Java's Character.UnicodeScript names, in its order. */\n    val SCRIPT_NAMES = arrayOf(\n")
        wrap(Character.UnicodeScript.entries.map { "\"${it.name}\"" })
        append("    )\n")
        val scripts = ArrayList<String>()
        var current: Character.UnicodeScript? = null
        for (cp in 0..0x10FFFF) {
            val script = Character.UnicodeScript.of(cp)
            if (script != current) {
                scripts += "0x%X".format(cp)
                scripts += script.ordinal.toString()
                current = script
            }
        }
        table("Where each script's range of code points starts and its index in [SCRIPT_NAMES], in order of the code points.", "SCRIPTS", scripts, "intArrayOf")
        append("}\n\n")

        // Unicode's canonical composition (NFC), as java.text.Normalizer makes it: each table an object of its own, as a
        // JVM class's initializer holds at most 64 KB.
        append("/** Each code point's canonical combining class where it is not 0: first, last and class of each range, in order. */\n")
        append("internal object CombiningClasses {\n")
        val classes = ArrayList<String>()
        var start = -1
        var running = 0
        for (cp in 0..0x110000) {
            val cc = if (cp <= 0x10FFFF) combiningClass(cp) else 0
            if (cc != running) {
                if (running != 0) classes += listOf("0x%X".format(start), "0x%X".format(cp - 1), running.toString())
                start = cp
                running = cc
            }
        }
        table(null, "RANGES", classes, "intArrayOf")
        append("}\n\n")

        val decomposed = ArrayList<Int>()
        val ends = ArrayList<String>()
        val text = StringBuilder()
        for (cp in 0..0x10FFFF) {
            if (cp in 0xD800..0xDFFF || cp in HANGUL) continue
            val one = String(Character.toChars(cp))
            val full = Normalizer.normalize(one, Normalizer.Form.NFD)
            if (full == one) continue
            decomposed += cp
            text.append(full)
            ends += text.length.toString()
        }
        append("/** The code points whose canonical decomposition (NFD) is not themselves, Hangul's syllables but for, in order. */\n")
        append("internal object Decompositions {\n")
        table(null, "CODE_POINTS", decomposed.map { "0x%X".format(it) }, "intArrayOf")
        table("Where each one's decomposition ends in [DecomposedText.TEXT].", "ENDS", ends, "intArrayOf")
        append("}\n\n")
        append("/** The canonical decompositions of [Decompositions.CODE_POINTS], one after another. */\n")
        append("internal object DecomposedText {\n    val TEXT: String =\n")
        val escaped = text.map { "\\u%04X".format(it.code) }
        for (line in escaped.chunked(18)) append("        \"").append(line.joinToString("")).append("\" +\n")
        setLength(length - 3)
        append("\n}\n\n")

        // A primary composite: one that NFC makes, from a first code point (itself perhaps composed) and a second.
        val pairs = ArrayList<Triple<Int, Int, Int>>()
        for (cp in decomposed) {
            val one = String(Character.toChars(cp))
            val full = Normalizer.normalize(one, Normalizer.Form.NFD)
            if (Normalizer.normalize(full, Normalizer.Form.NFC) != one) continue
            val last = full.codePointBefore(full.length)
            val first = Normalizer.normalize(full.substring(0, full.length - Character.charCount(last)), Normalizer.Form.NFC)
            check(first.codePointCount(0, first.length) == 1) { "U+%04X composes from more than two".format(cp) }
            pairs += Triple(first.codePointAt(0), last, cp)
        }
        pairs.sortWith(compareBy({ it.first }, { it.second }))
        append("/** The pairs NFC composes ([PAIRS], first shl 21 or second, in order) and what each composes to ([COMPOSED]). */\n")
        append("internal object Compositions {\n")
        table(null, "PAIRS", pairs.map { "0x%XL".format((it.first.toLong() shl 21) or it.second.toLong()) }, "longArrayOf")
        table(null, "COMPOSED", pairs.map { "0x%X".format(it.third) }, "intArrayOf")
        append("}\n")
    }

    private fun StringBuilder.table(doc: String?, name: String, values: List<String>, kind: String = "intArrayOf") {
        if (doc != null) append("    /** ").append(doc).append(" */\n")
        append("    val ").append(name).append(" = ").append(kind).append("(\n")
        wrap(values)
        append("    )\n")
    }

    private fun StringBuilder.wrap(values: List<String>) {
        var line = StringBuilder("       ")
        for (value in values) {
            if (line.length + value.length + 2 > 120) {
                append(line.trimEnd()).append('\n')
                line = StringBuilder("       ")
            }
            line.append(' ').append(value).append(',')
        }
        if (line.isNotBlank()) append(line.trimEnd()).append('\n')
    }

    private fun ranges(take: (Int) -> Boolean): List<Int> {
        val out = ArrayList<Int>()
        var start = -1
        for (cp in 0..0x110000) {
            val inside = cp <= 0x10FFFF && take(cp)
            if (inside && start < 0) start = cp
            if (!inside && start >= 0) {
                out += start
                out += cp - 1
                start = -1
            }
        }
        return out
    }

    private fun hex(values: List<Int>) = values.map { "0x%X".format(it) }

    private fun isMark(cp: Int): Boolean = when (Character.getType(cp).toByte()) {
        Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK -> true
        else -> false
    }

    // Java's own canonical combining classes, which it keeps to itself (the test runs with the package exported).
    private val classOf = Class.forName("jdk.internal.icu.lang.UCharacter").getMethod("getCombiningClass", Int::class.javaPrimitiveType)

    private fun combiningClass(cp: Int): Int = classOf.invoke(null, cp) as Int

    private companion object {
        val HANGUL = 0xAC00..0xD7A3
    }
}
