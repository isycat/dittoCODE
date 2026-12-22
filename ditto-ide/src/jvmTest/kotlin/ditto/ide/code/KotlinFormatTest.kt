package ditto.ide.code

import toolkit.files.filePath
import ditto.ide.code.kotlin.KotlinFormat
import java.nio.file.Files
import kotlin.random.Random
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** ktlint as dittoCODE runs it: what it makes of Kotlin, and the edits and caret that bring the editor there. */
class KotlinFormatTest {
    @Test
    fun formatsAsKtlintDoes() {
        val text = "fun  main( ) {\nval x=1\n    if(x>0){println(x)}\n}\n"
        assertEquals(
            "fun main() {\n    val x = 1\n    if (x > 0) {\n        println(x)\n    }\n}\n",
            KotlinFormat.format(text, null, "    ").getOrNull(),
        )
    }

    @Test
    fun readsTheEditorConfigBesideTheFile() {
        val directory = Files.createTempDirectory("ktlint")
        try {
            Files.writeString(directory.resolve(".editorconfig"), "root = true\n[*.kt]\nindent_size = 2\n")
            assertEquals("fun main() {\n  val x = 1\n}\n", KotlinFormat.format("fun main() {\nval x = 1\n}\n", directory.resolve("Main.kt").filePath, "    ").getOrNull())
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    /** One changed in the editor is read again, though ktlint keeps what it read. */
    @Test
    fun readsAChangedEditorConfigAgain() {
        val directory = Files.createTempDirectory("ktlint").toRealPath()
        try {
            val config = directory.resolve(".editorconfig")
            fun formatted(indent: Int): String? {
                Files.writeString(config, "root = true\n[*.kt]\nindent_size = $indent\n")
                KotlinFormat.reloadEditorConfig(config)
                return kotlinx.coroutines.runBlocking { KotlinFormat.formatOffThread("fun main() {\nval x = 1\n}\n", directory.resolve("Main.kt").filePath, "    ") }.getOrNull()?.first
            }
            assertEquals("fun main() {\n  val x = 1\n}\n", formatted(2))
            assertEquals("fun main() {\n   val x = 1\n}\n", formatted(3))
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun keepsTheEditorsLineBreaksWhereTheEditorConfigAsksForOthers() {
        val directory = Files.createTempDirectory("ktlint")
        try {
            Files.writeString(directory.resolve(".editorconfig"), "root = true\n[*.kt]\nend_of_line = crlf\n")
            assertEquals("fun main() {\n    val x = 1\n}\n", KotlinFormat.format("fun main() {\nval x = 1\n}\n", directory.resolve("Main.kt").filePath, "    ").getOrNull())
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun aDiffTooLongToWorkOutReplacesTheLinesBetweenWhole() {
        val before = (0 until 6_000).joinToString("") { "line $it\n" }
        val after = (0 until 6_000).joinToString("") { if (it in 1..5_998) "other $it\n" else "line $it\n" }
        val edits = CodeFormat.edits(before, after)
        assertEquals(1, edits.size, "one edit, from the first line that differs to the last")
        val out = StringBuilder(before)
        for (edit in edits.sortedByDescending { it.start }) out.replace(edit.start, edit.end, edit.text)
        assertEquals(after, out.toString())
    }

    @Test
    fun timesKtlintOnDittocodesOwnCode() {
        val text = java.nio.file.Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance/CodeActions.kt").toFile().readText().replace("\r\n", "\n")
        val formatted = KotlinFormat.format(text, null, "    ").getOrThrow()
        fun median(of: String) = (1..5).map {
            val started = System.nanoTime()
            KotlinFormat.format(of, null, "    ").getOrThrow()
            (System.nanoTime() - started) / 1_000_000
        }.sorted()[2]
        println("ktlint on CodeActions.kt (${text.lines().size} lines), median of 5 warm: ${median(text)} ms as written, ${median(formatted)} ms once formatted")
    }

    @Test
    fun leavesTextThatDoesNotParse() {
        assertTrue(KotlinFormat.format("fun main( {\n", null, "    ").exceptionOrNull() is KotlinFormat.DoesNotParse)
    }

    @Test
    fun editsMakeTheFormattedText() {
        val random = Random(7)
        val words = listOf("val", "x", "=", "1", "{", "}", "fun", "f()", "  ", "\n", "\n\n", "    ")
        repeat(500) {
            fun text() = (0 until random.nextInt(0, 60)).joinToString("") { words.random(random) }
            val before = text()
            val after = text()
            val edits = CodeFormat.edits(before, after)
            val out = StringBuilder(before)
            for (edit in edits.sortedByDescending { it.start }) out.replace(edit.start, edit.end, edit.text)
            assertEquals(after, out.toString())
        }
    }

    @Test
    fun caretKeepsItsPlaceAmongTheCode() {
        val before = "fun  main( ) {\nval x=1\n}\n"
        val after = KotlinFormat.format(before, null, "    ").getOrThrow()
        val edits = CodeFormat.edits(before, after)
        // Before `1` on the second line, and at the start of the unchanged last line.
        assertEquals(after.indexOf("1"), CodeFormat.map(before, edits, after, before.indexOf("1")))
        assertEquals(after.lastIndexOf("}"), CodeFormat.map(before, edits, after, before.lastIndexOf("}")))
    }
}
