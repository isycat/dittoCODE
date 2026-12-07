package ditto.ide.code

import org.jetbrains.skia.Bitmap
import org.junit.jupiter.api.Assumptions
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/**
 * isycat and isycat VS Code, as moonshine carries them for everyone, draw code exactly as their originals do: the
 * JetBrains scheme in its IntelliJ IDEA's editor font, and the VS Code settings, read where they are kept (on one
 * machine only).
 */
class IsycatThemesTest {
    private val text = Path.of(System.getProperty("user.dir")).resolve("src/test/resources/conformance/CodeActions.kt").readText().replace("\r\n", "\n")

    private fun carried(id: String): CodeTheme = CodeThemes.choices().first { it.id == id }.load()

    @Test
    fun isycatIsHerJetBrainsScheme() {
        val ide = System.getenv("APPDATA")?.let { Path.of(it, "JetBrains/IntelliJIdea2025.3") }
        val own = ide?.resolve("colors/isycat.icls")
        Assumptions.assumeTrue(own != null && own.exists(), "needs her IntelliJ IDEA's isycat")
        assertSameDrawing(JetBrainsSchemes.load(own!!, JetBrainsSchemes.editorFont(ide.resolve("options/editor-font.xml"))), carried("moonshine:isycat"))
    }

    @Test
    fun isycatVsCodeIsHerVsCode() {
        val settings = System.getenv("APPDATA")?.let { Path.of(it, "Code/User/settings.json") }
        Assumptions.assumeTrue(settings != null && settings.exists(), "needs her VS Code settings")
        assertSameDrawing(VsCodeThemes.fromSettings(settings!!.readText(), "isycat VS Code", "VS Code settings"), carried("moonshine:isycat-vscode"))
    }

    @Test
    fun theyAreListedByTheirNamesAlone() {
        val listed = CodeThemes.choices().filter { it.id == "moonshine:isycat" || it.id == "moonshine:isycat-vscode" }
        assertEquals(listOf("isycat" to "", "isycat VS Code" to ""), listed.map { it.label to it.detail })
        // Her installed isycat is the one moonshine carries, so it is not listed twice.
        assertEquals(1, CodeThemes.choices().count { it.label == "isycat" })
    }

    private fun assertSameDrawing(expected: CodeTheme, actual: CodeTheme) {
        assertEquals(expected.font, actual.font)
        val (a, b) = listOf(expected, actual).map { draw(it) }
        assertEquals(a.width to a.height, b.width to b.height)
        var differ = 0
        for (y in 0 until a.height) for (x in 0 until a.width) if (a.getColor(x, y) != b.getColor(x, y)) differ++
        assertEquals(0, differ, "pixels that differ")
    }

    private fun draw(theme: CodeTheme): Bitmap {
        val editor = CodeEditor(text, Language.forFile("x.kt"))
        return CodeScene(editor, theme, width = 900, height = 420).use { scene ->
            editor.selectOne(Place(20, 4))
            var image = scene.render()
            ditto.ide.textmate.TextMateWarmup.settle()
            repeat(60) { if (editor.standingIn || !editor.highlighter.caughtUp) image = scene.render() }
            Bitmap.makeFromImage(image)
        }
    }
}
