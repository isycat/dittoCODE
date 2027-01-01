package ditto.ide.code

import ditto.ide.code.kotlin.KotlinFormat
import java.nio.file.Files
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
            KotlinFormat.format(text, null).getOrNull(),
        )
    }

    @Test
    fun readsTheEditorConfigBesideTheFile() {
        val directory = Files.createTempDirectory("ktlint")
        try {
            Files.writeString(directory.resolve(".editorconfig"), "root = true\n[*.kt]\nindent_size = 2\n")
            assertEquals("fun main() {\n  val x = 1\n}\n", KotlinFormat.format("fun main() {\nval x = 1\n}\n", directory.resolve("Main.kt")).getOrNull())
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
                return kotlinx.coroutines.runBlocking { KotlinFormat.formatted("fun main() {\nval x = 1\n}\n", directory.resolve("Main.kt")) }.getOrNull()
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
            assertEquals("fun main() {\n    val x = 1\n}\n", KotlinFormat.format("fun main() {\nval x = 1\n}\n", directory.resolve("Main.kt")).getOrNull())
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun timesKtlintOnDittocodesOwnCode() {
        val text = java.nio.file.Path.of(System.getProperty("user.dir")).resolveSibling("ditto-ide/src/jvmTest/resources/conformance/CodeActions.kt").toFile().readText().replace("\r\n", "\n")
        val formatted = KotlinFormat.format(text, null).getOrThrow()
        fun median(of: String) = (1..5).map {
            val started = System.nanoTime()
            KotlinFormat.format(of, null).getOrThrow()
            (System.nanoTime() - started) / 1_000_000
        }.sorted()[2]
        println("ktlint on CodeActions.kt (${text.lines().size} lines), median of 5 warm: ${median(text)} ms as written, ${median(formatted)} ms once formatted")
    }

    @Test
    fun leavesTextThatDoesNotParse() {
        assertTrue(KotlinFormat.format("fun main( {\n", null).exceptionOrNull() is KotlinFormat.DoesNotParse)
    }
}
