package ditto.ide.module

import ditto.ide.CodeDocuments
import ditto.ide.ProjectFindContent
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import kotlinx.coroutines.runBlocking
import ditto.ide.code.CodeActions
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.FindQuery
import ditto.ide.code.Language
import ditto.ide.code.Place
import ditto.ide.code.ProjectFind
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import toolkit.files.filePath
import toolkit.files.path

/** Find in Files: every text file of a project searched, as IntelliJ's Ctrl+Shift+F searches it. */
@OptIn(InternalComposeUiApi::class)
class ProjectFindScreenTest {
    private val scratch = Files.createTempDirectory("ditto-project-find")
    private val host = DirectoryHost(scratch)

    @AfterTest
    fun cleanUp() {
        host.close()
        scratch.toFile().deleteRecursively()
    }

    private fun write(path: String, text: String) = scratch.resolve(path).also { it.parent.createDirectories() }.writeText(text)

    @Test
    fun everyTextFileIsSearchedButNotWhatToolsKeep() = runBlocking<Unit> {
        write("src/Game.kt", "fun tick() {\n    score += 1\n}\n")
        write("src/Score.kt", "val score = 0 // score\n")
        write("assets/notes.md", "The score shows top left.\n")
        write("build/out/Game.kt", "score\n")
        write(".git/info", "score\n")
        write(".dittocode/cache.txt", "score\n")
        scratch.resolve("assets/image.bin").writeBytes(byteArrayOf(0, 1, 2, 's'.code.toByte()))
        val result = ProjectFind.search(scratch.filePath, FindQuery("score"), "", emptyMap()) { CodeDocuments.decode(it)?.text }
        val where = result.hits.map { "${scratch.relativize(it.file.path).joinToString("/")}:${it.line + 1}:${it.column}" }
        assertEquals(listOf("assets/notes.md:1:4", "src/Game.kt:2:4", "src/Score.kt:1:4", "src/Score.kt:1:17"), where)
        assertEquals(3, result.files)
        assertEquals("    score += 1", result.hits[1].lineText)
        // A mask keeps to the files it names, or leaves out the ones it names with !.
        assertEquals(3, ProjectFind.search(scratch.filePath, FindQuery("score"), "*.kt", emptyMap()) { CodeDocuments.decode(it)?.text }.hits.size)
        assertEquals(1, ProjectFind.search(scratch.filePath, FindQuery("score"), "!*.kt", emptyMap()) { CodeDocuments.decode(it)?.text }.hits.size)
    }

    @Test
    fun anOpenFileIsSearchedAsItStandsAndEnterOpensTheMatch() = runBlocking<Unit> {
        write("src/Game.kt", "fun tick() = 1\n")
        val document = host.code.documents.openFile(scratch.resolve("src/Game.kt").filePath)!!
        document.editor.selectOne(Place(1, 0))
        CodeActions.type(document.editor, "val lives = 3\n")
        val find = host.code.projectFind
        val editor = CodeEditor("lives", Language.forFile("x.kt"))
        editor.selectOne(Place(0, 0), Place(0, 5))
        assertTrue(find.editorKey(KeyEvent(Key.F, KeyEventType.KeyDown, isCtrlPressed = true, isShiftPressed = true), editor))
        assertEquals("lives", find.query.text, "what was selected")
        find.search()
        assertEquals(1, find.result.hits.size, "the unsaved line is found")
        assertTrue(find.key(KeyEvent(Key.Enter, KeyEventType.KeyDown)))
        assertTrue(!find.visible)
        assertEquals("lives", document.editor.selected(document.editor.primary), "the match is selected in its file")
    }

    @Test
    fun theWindowShowsTheMatchesAndTheChosenOneInItsFile() {
        write("src/Game.kt", "fun tick() {\n    score += 1\n    if (score > best) best = score\n}\n")
        write("src/Score.kt", "var score = 0\nvar best = 0\n")
        val find = host.code.projectFind
        find.open("score")
        runBlocking { find.search() }
        find.chosen = 2
        CodeScene(CodeEditor("", Language.forFile("x.kt")), width = 900, height = 640, content = { ProjectFindContent(find) }).use { scene ->
            var image = scene.render()
            repeat(5) { image = scene.render() }
            CodeScene.captures?.let { scene.save(image, it.resolve("find-in-files.png")) }
        }
        assertEquals(4, find.result.hits.size)
    }
}
