package ditto.ide.module

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.isycat.editormodule.ui.DocumentMode
import ditto.ide.CodeEditorSettings
import ditto.ide.IdeSettings
import ditto.ide.LanguageModule
import ditto.ide.code.CodeFormat
import ditto.ide.code.languages.JsonLanguage
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.languagePages
import ditto.ide.markdown.MarkdownModule
import ditto.ide.modules.DelimitedModule
import ditto.ide.modules.KotlinModule
import toolkit.appshell.PreferencesContent
import toolkit.appshell.PreferencesPage
import toolkit.files.Preferences
import toolkit.files.filePath
import toolkit.ui.EditorTheme
import toolkit.ui.Label
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Each language module has its own page under Preferences ▸ Code (IDE-152), with the settings it declares: Format on
 * save where it has a formatter, chosen for its language alone, and its own (Kotlin's Introduce Variable choices,
 * Markdown's first view).
 */
@OptIn(ExperimentalTestApi::class)
class LanguagePagesTest {
    private val before = IdeSettings.current
    private lateinit var store: Preferences

    @BeforeTest
    fun ownSettings() {
        val dir = Files.createTempDirectory("ditto-language-pages")
        store = Preferences(dir.resolve("editor"))
        IdeSettings.current = CodeEditorSettings(inDitto = true, store, dir.filePath, dir.filePath)
        IdeSettings.current.reload()
    }

    @AfterTest
    fun settingsBack() {
        IdeSettings.current = before
        IdeSettings.current.reload()
    }

    @Test
    fun everyLanguageModuleHasItsOwnPageWithTheSettingsItDeclares() {
        val pages = languagePages()
        assertEquals(LanguageModule.all.map { it.name }.sortedBy { it.lowercase() }, pages.map { it.title }, "a page for each module, by name")
        assertEquals(pages.size, pages.map { it.id }.distinct().size, "each found by its own name")
        assertTrue(KotlinModule.formatOnSave != null && MarkdownModule.formatOnSave != null, "modules with a formatter are formatted on save, or not, on their page")
        assertNull(DelimitedModule.formatOnSave, "a module with no formatter has no Format on save")
        assertTrue(MarkdownModule.OPENS_IN in MarkdownModule.allSettings)
    }

    @Test
    fun formatOnSaveIsChosenForEachLanguageAloneAndTheChoiceKeptForAllCarriesOver() {
        store.write("ide-format-on-save", "true")
        IdeSettings.current.reload()
        assertTrue(CodeFormat.onSave(KotlinLanguage) && CodeFormat.onSave(JsonLanguage), "the choice kept for every language before")
        checkNotNull(KotlinModule.formatOnSave).choose(false)
        assertFalse(CodeFormat.onSave(KotlinLanguage))
        assertTrue(CodeFormat.onSave(JsonLanguage), "JSON's own choice stands")
        assertEquals("false", store.read("ide-kotlin-format-on-save"))
        IdeSettings.current.reload()
        assertFalse(CodeFormat.onSave(KotlinLanguage), "kept")
    }

    @Test
    fun markdownOpensInTheViewChosen() {
        val opens = MarkdownModule.OPENS_IN
        try {
            assertEquals("live", opens.value)
            opens.choose("split")
            IdeSettings.current.reload()
            assertEquals("split", opens.value, "kept")
            val dir = Files.createTempDirectory("ditto-opens-in")
            val documents = ditto.ide.CodeDocuments(object : ditto.ide.CodeHost {
                override val root: toolkit.files.FilePath get() = dir.filePath
                override val sourceDirectory: toolkit.files.FilePath? get() = null
                override val log: ditto.ide.CodeLog = object : ditto.ide.CodeLog {
                    override fun info(message: String) = Unit
                    override fun warning(message: String) = Unit
                    override fun error(message: String, failure: Throwable?) = Unit
                }
                override fun show(document: ditto.ide.CodeDocument) = Unit
                override val projectFind: ditto.ide.ProjectFindState = ditto.ide.ProjectFindState({ dir.filePath }, { emptyMap() }, { null })
            })
            try {
                val file = dir.resolve("README.md").also { Files.writeString(it, "# Notes\n") }
                val document = checkNotNull(documents.openFile(file.filePath))
                assertEquals(DocumentMode.Split, document.modes?.mode, "opens side by side")
            } finally {
                documents.close()
                dir.toFile().deleteRecursively()
            }
        } finally {
            opens.choose(opens.default)
        }
    }

    @Test
    fun aLanguagesPageStandsUnderCodeAndShowsItsSettings() = runComposeUiTest {
        val code = PreferencesPage("Code", toolkit.ui.Icons.Code, "Code", pages = languagePages()) { Label("Code page") }
        var shown by mutableStateOf(code)
        setContent { EditorTheme { PreferencesContent(listOf(code), shown, Modifier.size(900.dp, 640.dp)) { shown = it } } }
        onNodeWithText("Kotlin").performClick()
        waitForIdle()
        onNodeWithText("Format on save").assertExists()
        onNodeWithText("Introduce variable with var").assertExists()
        onNodeWithText("CSV and TSV").performClick()
        waitForIdle()
        onNodeWithText("Opens as a table").assertExists()
    }
}
