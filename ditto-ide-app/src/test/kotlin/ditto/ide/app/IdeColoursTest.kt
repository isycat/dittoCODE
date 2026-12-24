package ditto.ide.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import ditto.ide.code.Place
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import toolkit.ui.EditorColors
import toolkit.ui.EditorTheme
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * dittoCODE's own colours ([DittoCodeBrand.colors]) hold on every surface of its window: no colour of the host's base
 * that dittoCODE sets its own for shows anywhere, in the start page, the window with code, its menu, quick search, Find
 * in Files, the save prompt and every Preferences page. The same surfaces drawn in the host's base do show those
 * colours, so surfaces that drew none of them could not pass it.
 */
class IdeColoursTest {
    private val directory = Files.createTempDirectory("ditto-ide-colours")

    @AfterTest
    fun cleanUp() {
        directory.toFile().deleteRecursively()
    }

    @Test
    fun noHostDefaultColourShowsWhereDittoCodeSetsItsOwn() {
        val base = EditorColors()
        val own = DittoCodeBrand.colors
        // The host's colours dittoCODE replaces with its own: each must differ, or the test would ask nothing of it.
        val replaced = REPLACED.associateWith { it(base) }.filter { (field, colour) -> field(own) != colour }
        assertTrue(replaced.size == REPLACED.size, "dittoCODE sets its own for every colour of its interface")
        val hostColours = replaced.values.map { it.toArgb() }.toSet()
        val ownColours = replaced.keys.map { it(own).toArgb() }.toSet()

        val inOwn = surfaces(own)
        val leftovers = inOwn.mapNotNull { (name, pixels) ->
            pixels.filter { (colour, count) -> colour in hostColours && count >= DRAWN }.takeIf { it.isNotEmpty() }?.let { "$name: " + it.entries.joinToString { (c, n) -> "#%06X ×%d".format(c and 0xFFFFFF, n) } }
        }
        if (leftovers.isNotEmpty()) fail("the host's own colours show where dittoCODE sets its own:\n" + leftovers.joinToString("\n"))
        assertTrue(inOwn.any { (_, pixels) -> pixels.keys.any { it in ownColours } }, "dittoCODE's own colours show somewhere")

        // The control: drawn in the host's base, the same surfaces show its colours.
        val inBase = surfaces(base)
        assertTrue(inBase.any { (_, pixels) -> pixels.keys.any { it in hostColours } }, "the surfaces draw these colours at all")
    }

    /** Every surface drawn in [colors], each as how many pixels it drew in each colour. */
    private fun surfaces(colors: EditorColors): List<Pair<String, Map<Int, Int>>> {
        val drawn = ArrayList<Pair<String, Map<Int, Int>>>()
        fun take(name: String, scene: CodeScene) {
            scene.frames(5)
            val image = scene.render()
            CodeScene.captures?.let { scene.save(image, it.resolve("ide-colours-${if (colors === DittoCodeBrand.colors) "own" else "base"}-$name.png")) }
            drawn += name to counts(image)
            image.close()
        }

        // The start page, with no directory open.
        IdeTestWindow().also { it.colors = colors }.use { start ->
            CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { start.Content() }).use { scene -> take("start", scene) }
        }

        val file = directory.resolve("src/Game.kt").also { it.parent.createDirectories() }
        file.writeText("fun main() {\n    val speed = 1\n    println(speed)\n}\n")
        IdeTestWindow(directory).also { it.colors = colors }.use { window ->
            window.open(file)
            CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { window.Content() }).use { scene ->
                scene.renderUntil("the directory's files read") { window.documents.directoryFiles.isNotEmpty() }
                // The code with a word chosen in it, the file chosen in the file pane.
                scene.click(700f, 300f)
                checkNotNull(window.front).editor.selectOne(Place(1, 8), Place(1, 13))
                take("code", scene)
                // The window's menu, from its bar's left end.
                scene.click(MENU_X, MENU_Y)
                take("menu", scene)
                scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
                // Quick search.
                window.searching = true
                take("quick-search", scene)
                window.searching = false
                // Find in Files.
                window.code.projectFind.open(null)
                take("find-in-files", scene)
                window.code.projectFind.close()
            }
        }

        // The save prompt, as its dialog (a layer, natively) holds it.
        CodeScene(CodeEditor("", Language.PLAIN), width = 420, height = 150, content = {
            CompositionLocalProvider(toolkit.ui.LocalColors provides colors) {
                EditorTheme { toolkit.appshell.SavePromptBody(listOf("Game.kt"), {}, {}, {}, Modifier.fillMaxSize()) }
            }
        }).use { scene -> take("save-prompt", scene) }

        // Every Preferences page.
        IdeTestWindow().use { window ->
            val pages = com.isycat.editormodule.frame.hostPreferencesPages(window.documents, window.program)
            for (page in pages) {
                CodeScene(CodeEditor("", Language.PLAIN), width = 600, height = 530, content = {
                    CompositionLocalProvider(toolkit.ui.LocalColors provides colors) {
                        // The theme within the colours, as each window of the host has it: its scrollbars take them.
                        EditorTheme { toolkit.appshell.PreferencesContent(pages, page, Modifier.fillMaxSize()) {} }
                    }
                }).use { scene -> take("preferences-${page.id}", scene) }
            }
        }
        return drawn
    }

    private fun counts(image: Image): Map<Int, Int> {
        val bitmap = Bitmap.makeFromImage(image)
        val counts = HashMap<Int, Int>()
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
            val pixel = bitmap.getColor(x, y) or 0xFF000000.toInt()
            counts[pixel] = (counts[pixel] ?: 0) + 1
        }
        bitmap.close()
        return counts
    }

    private companion object {
        /** The base's grounds, lines, text and accents, which dittoCODE replaces with its own ([DittoCodeBrand.colors]). */
        val REPLACED: List<(EditorColors) -> Color> = listOf(
            { it.window }, { it.panel }, { it.panelRaised }, { it.header }, { it.field }, { it.fieldHover }, { it.border }, { it.borderStrong },
            { it.hover }, { it.pressed }, { it.text }, { it.textSecondary }, { it.textMuted }, { it.textDisabled },
            { it.accent }, { it.accentStrong }, { it.selection }, { it.selectionInactive }, { it.focus },
        )

        /** Pixels of one colour from which it was drawn, not met by chance where a letter's edge blends into its ground. */
        const val DRAWN = 10

        /** Where the window's menu opens from: its bar's left end. */
        const val MENU_X = 16f
        const val MENU_Y = 16f
    }
}
