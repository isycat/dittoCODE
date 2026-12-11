package ditto.ide.code.kotlin

import ditto.ide.ParameterInfo
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Parameter Info in Kotlin, as IntelliJ's: the parameters as declared, the one the caret's argument goes to marked, every overload listed. */
class KotlinParameterInfoTest {
    private val sources: Path = Files.createTempDirectory("ditto-parameter-info")

    @AfterEach
    fun cleanUp() {
        sources.toFile().deleteRecursively()
    }

    private fun infoAt(text: String): ParameterInfo? = runBlocking {
        val file = sources.resolve("Use.kt")
        Files.writeString(file, text.replace("|", ""))
        KotlinColouring.parameterInfo(file, text.replace("|", ""), text.indexOf("|"), sources, emptyMap())
    }

    private fun ParameterInfo.Signature.activeText() = parameters.getOrNull(active)?.let { text.substring(it.first, it.last + 1) }

    @Test
    fun theCaretAfterTheFirstCommaMarksTheSecondParameter() {
        val info = assertNotNull(infoAt("package game\n\nfun area(width: Int, height: Int = 1): Int = width * height\n\nfun use() = area(2, |3)\n"))
        val signature = info.signatures[info.chosen]
        assertEquals("width: Int, height: Int = 1", signature.text)
        assertEquals("height: Int = 1", signature.activeText())
    }

    @Test
    fun aNamedArgumentMarksItsParameterAndOverloadsAreListed() {
        val text = "package game\n\nfun box(side: Int): Int = side\nfun box(width: Int, height: Int): Int = width * height\n\nfun use() = box(height = |2, width = 1)\n"
        val info = assertNotNull(infoAt(text))
        assertEquals(setOf("side: Int", "width: Int, height: Int"), info.signatures.map { it.text }.toSet())
        assertEquals("width: Int, height: Int", info.signatures[info.chosen].text)
        assertEquals("height: Int", info.signatures[info.chosen].activeText())
    }

    @Test
    fun anUnfinishedCallStillShowsItsParametersAndOutsideACallNothing() {
        val info = assertNotNull(infoAt("package game\n\nfun area(width: Int, height: Int): Int = width * height\n\nfun use() {\n    area(|\n}\n"))
        assertEquals("width: Int", info.signatures[info.chosen].activeText())
        assertNull(infoAt("package game\n\nfun use() {\n    val x| = 1\n}\n"))
    }
}
