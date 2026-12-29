package ditto.ide.mermaid

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import ditto.ide.LanguageModule
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.LineTokens
import ditto.ide.code.Themes
import org.jetbrains.skia.Bitmap
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Mermaid's own files: found by extension, coloured, and their diagram beside them as they change. */
class MermaidFileTest {
    private val theme = Themes.DITTO_DARK

    @Test
    fun aFileIsFoundByItsExtension() {
        assertSame(MermaidModule, LanguageModule.of(MermaidLanguage), "found on the class path, as a JVM finds modules")
        for (name in listOf("flow.mmd", "a/b.mermaid")) assertSame(MermaidLanguage, Language.forFile(name), name)
    }

    @Test
    fun itIsColouredAsVsCodesMermaidExtensionColoursIt() {
        val lexer = MermaidLanguage.lexer()
        var state = lexer.start
        val kinds = HashMap<String, String>()
        for (line in "%% A remark\nsequenceDiagram\n    %% Another\n    participant Alice\n    Alice->>John: Hello\n".lines()) {
            val out = LineTokens()
            state = lexer.line(line, state, out)
            val data = out.toArray()
            for (i in data.indices step 3) kinds[line.substring(data[i], data[i + 1]).trim()] = HighlightKey.byId(data[i + 2]).name
        }
        for (remark in listOf("%% A remark", "%% Another")) assertTrue("COMMENT" in kinds.getValue(remark), "$kinds")
        assertTrue("KEYWORD" in kinds.getValue("sequenceDiagram"), "$kinds")
        assertTrue("KEYWORD" in kinds.getValue("participant"), "$kinds")
    }

    private fun pixels(scene: CodeScene): List<Int> {
        val bitmap = Bitmap.makeFromImage(scene.render())
        return List(bitmap.width * bitmap.height) { bitmap.getColor(it % bitmap.width, it / bitmap.width) }
    }

    @Test
    fun theDiagramFollowsTheTextAndKeepsTheLastWhereItIsWrong() {
        val good = "flowchart LR\nA[One] --> B[Two]\n"
        val better = "flowchart LR\nA[One] --> B[Two] --> C[Three]\n"
        val wrong = "flowchart LR\nA[One] --> B[Two] --> \n"
        for (text in listOf(good, better, wrong)) Diagrams.ahead(listOf(text), DiagramLook.of(theme), 5000)
        val text = androidx.compose.runtime.mutableStateOf(good)
        CodeScene(CodeEditor(good, MermaidLanguage), theme, 800, 400, content = { DiagramFile(text.value, theme, {}, Modifier) }).use { scene ->
            fun shown(name: String): List<Int> {
                var last = pixels(scene)
                scene.renderUntil(name, limitSeconds = 20) { pixels(scene).let { now -> (now == last).also { last = now } } }
                System.getProperty("ditto.ide.captures")?.let { scene.save(scene.render(), Path.of(it).createDirectories().resolve("file-$name.png")) }
                return last
            }
            fun set(next: String) = ditto.ide.code.onUi { text.value = next }
            val first = shown("first")
            set(better)
            scene.frames(5)
            val second = shown("second")
            assertTrue(first != second)
            set(wrong)
            scene.frames(5)
            val third = shown("wrong")
            assertTrue(third != second, "what is wrong shows")
            assertEquals(second.takeLast(800 * 200), third.takeLast(800 * 200), "over the diagram as it last was")
            set(better)
            scene.frames(5)
            assertEquals(second, shown("again"))
            // The wheel zooms where the pointer is; a drag moves it.
            scene.wheel(-3f, 400f, 200f)
            scene.frames(2)
            val zoomed = shown("zoomed")
            assertTrue(zoomed != second)
            scene.drag(Offset(200f, 60f), listOf(Offset(230f, 80f), Offset(260f, 110f)))
            scene.frames(2)
            val moved = shown("moved")
            assertTrue(moved != zoomed)
            // So does a drag with the middle button.
            scene.drag(Offset(200f, 60f), listOf(Offset(150f, 40f), Offset(120f, 30f)), middle = true)
            scene.frames(2)
            assertTrue(shown("moved-middle") != moved)
        }
    }
}
