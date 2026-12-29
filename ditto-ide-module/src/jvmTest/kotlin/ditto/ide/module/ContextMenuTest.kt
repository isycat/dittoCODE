package ditto.ide.module

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.isycat.editormodule.ui.DocumentMode
import ditto.ide.CodeCommands
import ditto.ide.CodeDocument
import ditto.ide.CodeDocumentPanel
import ditto.ide.CodeDocuments
import ditto.ide.CodeHost
import ditto.ide.CodeLog
import ditto.ide.EditorMenu
import ditto.ide.EditorMenuState
import ditto.ide.ProjectFindState
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeThemes
import ditto.ide.code.CodeView
import ditto.ide.code.Language
import ditto.ide.code.Place
import ditto.ide.code.SpellMarks
import ditto.ide.slang.SlangLanguage
import toolkit.files.FilePath
import toolkit.files.filePath
import toolkit.ui.EditorTheme
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A right click in code opens the editor's menu, in every language alike (CODE-37). */
@OptIn(ExperimentalTestApi::class)
class ContextMenuTest {
    private val dir = Files.createTempDirectory("ditto-context-menu").toRealPath()
    private val documents = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = dir.filePath
        override val sourceDirectory: FilePath? get() = null
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) = Unit
            override fun warning(message: String) = Unit
            override fun error(message: String, failure: Throwable?) = Unit
        }
        override fun show(document: CodeDocument) = Unit
        override val projectFind: ProjectFindState = ProjectFindState({ dir.filePath }, { emptyMap() }, { null })
    })

    @AfterTest
    fun cleanUp() {
        documents.close()
        dir.toFile().deleteRecursively()
    }

    private fun ComposeUiTest.shown(row: String): Boolean = onAllNodesWithText(row).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.rightClickAt(at: Offset) {
        onAllNodes(isRoot()).onLast().performMouseInput { rightClick(at) }
        waitForIdle()
    }

    @Test
    fun everyLanguagesCodeHasTheMenu() = runComposeUiTest {
        val languages = Language.all.filter { it.extensions.isNotEmpty() }
        assertTrue(SlangLanguage in languages && languages.size > 15, "${languages.map { it.id }}")
        val opened = languages.map { language ->
            val file = dir.resolve("code.${language.extensions.first()}").also { it.writeText("one two three four five six\n".repeat(30)) }
            assertNotNull(documents.openFile(file.filePath)).also { it.modes?.choose(DocumentMode.Source) }
        }
        var front by mutableStateOf(opened.first())
        setContent { EditorTheme { key(front) { CodeDocumentPanel(documents, front, Modifier.size(700.dp, 400.dp)) } } }
        val without = opened.filter { document ->
            front = document
            waitForIdle()
            rightClickAt(Offset(200f, 200f))
            val whole = listOf("Cut", "Copy", "Paste", "Select all").all { shown(it) }
            if (shown("Select all")) onNodeWithText("Select all").performClick()
            waitForIdle()
            !whole
        }
        assertEquals(emptyList(), without.map { it.file.name }, "code with no menu")
    }

    @Test
    fun slangsMenuGoesToTheDefinitionUnderTheClick() = runComposeUiTest {
        val text = "float3 warm(float3 c) { return c; }\n" + "float3 f(float3 x) { return warm(warm(warm(warm(warm(warm(warm(warm(x)))))))); }\n".repeat(30)
        val document = assertNotNull(documents.openFile(dir.resolve("glow.slang").also { it.writeText(text) }.filePath))
        setContent { EditorTheme { CodeDocumentPanel(documents, document, Modifier.size(700.dp, 400.dp)) } }
        waitForIdle()
        rightClickAt(Offset(400f, 200f))
        assertTrue(document.editor.primary.caret.line > 0, "the click moved the caret")
        onNodeWithText("Go to definition").performClick()
        waitForIdle()
        assertEquals(Place(0, "float3 ".length), document.editor.primary.caret)
    }

    /** A host that shows code in a [CodeView] of its own gives it the menu: the view has none by itself. */
    @Test
    fun aViewOfTheHostsOwnTakesTheMenu() = runComposeUiTest {
        val editor = CodeEditor("float3 warm;\n".repeat(30), SlangLanguage)
        var gone: Place? = null
        val menu = EditorMenuState(editor, SpellMarks(editor), { CodeCommands(goToDefinition = { gone = it }) })
        setContent {
            EditorTheme {
                EditorMenu(menu)
                CodeView(editor, CodeThemes.current, Modifier.size(700.dp, 400.dp), onContextMenu = menu::request)
            }
        }
        waitForIdle()
        rightClickAt(Offset(120f, 200f))
        assertTrue(listOf("Cut", "Copy", "Paste").all { shown(it) })
        onNodeWithText("Go to definition").performClick()
        waitForIdle()
        assertEquals(editor.primary.caret, gone)
    }
}
