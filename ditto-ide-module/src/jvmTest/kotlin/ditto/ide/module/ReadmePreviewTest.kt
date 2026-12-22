package ditto.ide.module

import toolkit.files.path
import toolkit.files.FilePath
import toolkit.files.filePath
import com.isycat.editormodule.extension.DocumentContext
import ditto.ide.code.CodeActions
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.reflect.KClass
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A directory opens with the README.md at its root in a preview tab, which the next file opened takes (IDE-14, ux-standards W13). */
class ReadmePreviewTest {
    private val directory = Files.createTempDirectory("ditto-ide-readme")
    private var host: DirectoryHost? = null

    @AfterTest
    fun cleanUp() {
        host?.close()
        directory.toFile().deleteRecursively()
    }

    private fun write(path: String, text: String): Path = directory.resolve(path).also { it.parent.createDirectories() }.also { it.writeText(text) }

    /** The directory opened in a host, its files panel shown, which previews the README. */
    private fun opened(): DirectoryHost {
        host?.close()
        return DirectoryHost(directory).also { host = it; kotlinx.coroutines.runBlocking { it.files.previewReadme() } }
    }

    @Test
    fun theReadmeOpensAsAPreviewInFront() {
        write("README.md", "# A game\n")
        val workspace = opened()
        val readme = workspace.tabs.single()
        assertEquals("README.md", readme.name)
        assertTrue(workspace.previews(readme), "a preview tab, its name in italics")
        assertEquals(readme, workspace.front)
        assertTrue(!readme.takesKeys, "the keyboard stays where it was, as a click in the file pane leaves it")
        val modes = assertNotNull(readme.modes)
        assertEquals(com.isycat.editormodule.ui.DocumentMode.View(assertNotNull(modes.preview)), modes.mode, "rendered whole, to be read")
    }

    @Test
    fun aReadmeOpenedByThePersonShowsAsAnyMarkdownDoes() {
        write("README.md", "# A game\n")
        val workspace = DirectoryHost(directory).also { host = it }
        workspace.files.preview(directory.resolve("README.md").filePath)
        val modes = assertNotNull(workspace.tabs.single().modes)
        assertTrue(modes.mode != com.isycat.editormodule.ui.DocumentMode.View(assertNotNull(modes.preview)), "a click opens it as Markdown opens")
    }

    @Test
    fun aFileStillOpeningKeepsTheReadmeAway() {
        write("README.md", "# A game\n")
        val game = write("src/Game.kt", "val a = 1\n")
        val workspace = DirectoryHost(directory).also { host = it }
        // The files panel shows while the program's file is still being read, off the interface's thread.
        lateinit var files: IdeDirectory
        val meanwhile = object : IdeCodeHost {
            override fun opening(file: FilePath) = kotlinx.coroutines.runBlocking { files.previewReadme() }
        }
        val context = object : DocumentContext by workspace.documents.documentContext {
            private var made: Any? = null

            @Suppress("UNCHECKED_CAST")
            override fun <T : Any> shared(type: KClass<T>, make: () -> T): T = (made ?: make().also { made = it }) as T

            @Suppress("UNCHECKED_CAST")
            override fun <T : Any> service(type: KClass<T>): T? = if (type == IdeCodeHost::class) meanwhile as T else null
        }
        IdeCode.of(context).use { code ->
            files = IdeDirectory(context, code) { false }
            assertNotNull(code.open(game.filePath))
            assertEquals(listOf("Game.kt"), workspace.tabs.map { it.name }, "the README is not opened over the file opening")
        }
    }

    @Test
    fun theNextFileOpenedTakesItsTab() {
        write("README.md", "# A game\n")
        val game = write("src/Game.kt", "val a = 1\n")
        val workspace = opened()
        workspace.open(game)
        assertEquals(listOf("Game.kt"), workspace.tabs.map { it.name })
        // Once gone, it stays gone: a second file opens beside the first.
        workspace.open(write("src/More.kt", "val b = 2\n"))
        assertEquals(listOf("Game.kt", "More.kt"), workspace.tabs.map { it.name })
    }

    @Test
    fun aClickInTheFilePaneTakesItsTabAsAnyPreviewsIs() {
        write("README.md", "# A game\n")
        val game = write("src/Game.kt", "val a = 1\n")
        val workspace = opened()
        workspace.files.preview(game.filePath)
        val only = workspace.tabs.single()
        assertEquals("Game.kt", only.name)
        assertTrue(workspace.previews(only))
    }

    @Test
    fun aKeptOrEditedReadmeStays() {
        write("README.md", "# A game\n")
        val workspace = opened()
        workspace.files.keep(workspace.tabs.single().file)
        workspace.open(write("src/Game.kt", "val a = 1\n"))
        assertEquals(listOf("README.md", "Game.kt"), workspace.tabs.map { it.name }, "kept, as a click in it or a double click keeps it")

        val again = opened()
        CodeActions.type(again.tabs.single().editor, "Notes. ")
        again.open(directory.resolve("src/Game.kt"))
        assertEquals(listOf("README.md", "Game.kt"), again.tabs.map { it.name }, "edited, so not closed with its changes")
    }

    @Test
    fun aReadmeInAnotherCaseOpensAndOneDeeperDoesNot() {
        write("docs/README.md", "# Docs\n")
        assertTrue(opened().tabs.isEmpty(), "only the directory's own README opens")
        write("Readme.md", "# A game\n")
        assertEquals("Readme.md", opened().tabs.single().name)
    }

    @Test
    fun aFileGivenAtStartOpensAlone() {
        write("README.md", "# A game\n")
        val game = write("src/Game.kt", "val a = 1\n")
        val workspace = DirectoryHost(directory).also { host = it }
        workspace.open(game)
        kotlinx.coroutines.runBlocking { workspace.files.previewReadme() }
        assertEquals(listOf("Game.kt"), workspace.tabs.map { it.name })
    }
}
