package ditto.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import ditto.ide.code.Place
import ditto.ide.code.onUi
import org.jetbrains.skia.Bitmap
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import toolkit.files.FilePath
import toolkit.files.filePath
import toolkit.ui.Theme
import java.awt.event.KeyEvent
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A program that embeds the editors says what the status pill says in its window's own status line, with no pill. */
class DocumentStatusTest {
    private val directory = Files.createTempDirectory("document-status")
    private val documents = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = directory.filePath
        override val sourceDirectory: FilePath? get() = directory.filePath
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) = Unit
            override fun warning(message: String) = Unit
            override fun error(message: String, failure: Throwable?) = Unit
        }
        override fun show(document: CodeDocument) = Unit
        override val projectFind: ProjectFindState = ProjectFindState({ directory.filePath }, { emptyMap() }, { null })
    })
    private var status = Rect.Zero
    private var pressed = 0

    @AfterEach
    fun cleanUp() {
        documents.close()
        directory.toFile().deleteRecursively()
    }

    private fun open(name: String, text: String): CodeDocument {
        installTestLanguages()
        Files.writeString(directory.resolve(name), text)
        return assertNotNull(documents.openFile(directory.resolve(name).filePath))
    }

    /** [document] in a window with a status line 24 high along its foot. */
    private fun window(document: CodeDocument, width: Int = 900, pill: Boolean = false, test: (CodeScene) -> Unit) =
        CodeScene(document.editor, width = width, height = HEIGHT) {
            Column {
                CompositionLocalProvider(LocalStatusPill provides pill) { Box(Modifier.weight(1f)) { CodeDocumentPanel(documents, document) } }
                Row(Modifier.fillMaxWidth().height(24.dp).background(Theme.colors.header).padding(horizontal = 7.dp), Arrangement.End, Alignment.CenterVertically) {
                    DocumentStatus(document, Modifier.onGloballyPositioned { status = it.boundsInRoot() }) { pressed++ }
                }
            }
        }.use { scene ->
            scene.frames(10)
            test(scene)
        }

    private fun CodeScene.picture(name: String): Bitmap = render().let { image ->
        CodeScene.captures?.let { save(image, it.resolve("document-status-$name.png")) }
        Bitmap.makeFromImage(image)
    }

    private fun Bitmap.colours(xs: IntRange, ys: IntRange) = xs.flatMap { x -> ys.map { y -> getColor(x, y) } }.toSet()

    @Test
    fun theWindowsStatusLineSaysItAndNoPillFloatsOverTheText() {
        val document = open("notes.txt", "one\ntwo\n")
        val corner = 600..870 to HEIGHT - 24 - 50..HEIGHT - 24 - 5
        window(document) { scene ->
            val shown = scene.picture("line")
            assertEquals(1, shown.colours(corner.first, corner.second).size, "nothing over the text")
            assertEquals(893f, status.right)
            assertTrue(status.top >= HEIGHT - 24 && status.width > 100f, "$status")
            assertTrue(shown.colours(status.left.toInt()..892, HEIGHT - 20..HEIGHT - 4).size > 2, "the line says it")
            // The caret's place follows the caret.
            onUi { document.editor.selectOne(Place(1, 2)) }
            scene.frames(3)
            val moved = scene.picture("moved")
            assertNotEquals(shown.readPixels()!!.takeLast(900 * 4 * 22), moved.readPixels()!!.takeLast(900 * 4 * 22))
        }
        window(document, pill = true) { scene -> assertTrue(scene.picture("pill").colours(corner.first, corner.second).size > 2, "the pill by default") }
    }

    @Test
    fun theLanguageIsChosenThereAndTypingGoesOnInTheText() {
        val document = open("settings.conf", "name: ditto\n")
        window(document) { scene ->
            scene.click(status.right - 12f, status.center.y)
            assertEquals(1, pressed, "the program hears that the document has the keys")
            scene.frames(5)
            scene.picture("language")
            scene.type("yml")
            scene.frames(5)
            scene.key(KeyEvent.VK_ENTER, char = '\n')
            scene.frames(5)
            assertEquals(ditto.ide.code.languages.YamlLanguage, document.editor.language)
            scene.type("x")
            assertEquals("xname: ditto\n", document.text)
            // Put away with nothing chosen, too.
            scene.click(status.right - 12f, status.center.y)
            scene.frames(5)
            scene.key(KeyEvent.VK_ESCAPE)
            scene.frames(5)
            scene.type("y")
            assertEquals("xyname: ditto\n", document.text)
        }
    }

    @Test
    fun aTablesRowsAndSeparatorStandThereToo() {
        val document = open("trees.csv", "tree,height\nOak,21\nAsh,18\n")
        window(document) { scene ->
            val table = scene.picture("table").colours(0..600, 60..200).size
            assertTrue(table > 2, "the table shows")
            assertTrue(status.width > 150f, "$status")
            // Its separator's menu, second from the left, opens over the line.
            val over = status.left.toInt() + 50..status.left.toInt() + 80 to HEIGHT - 60..HEIGHT - 40
            assertEquals(1, scene.picture("table").colours(over.first, over.second).size)
            scene.click(status.left + 65f, status.center.y)
            scene.frames(20)
            assertTrue(scene.picture("separators").colours(over.first, over.second).size > 1, "the menu shows")
        }
    }

    @Test
    fun whatARenameAsksIsCutBeforeTheRest() {
        val document = open("A.kt", "class Point(val x: Int)\n\nfun make() = Point(1)\n")
        window(document, width = 420) { scene ->
            val before = status
            onUi { document.editor.selectOne(Place(0, 7)) }
            scene.key(KeyEvent.VK_F6, modifiers = KeyEvent.SHIFT_DOWN_MASK)
            scene.renderUntil("the rename's words") { status.left < before.left - 20f }
            scene.picture("rename")
            assertEquals(before.right, status.right)
            assertEquals(before.height, status.height)
            assertTrue(status.left >= 0f, "$status")
        }
    }

    private companion object {
        const val HEIGHT = 500
    }
}
