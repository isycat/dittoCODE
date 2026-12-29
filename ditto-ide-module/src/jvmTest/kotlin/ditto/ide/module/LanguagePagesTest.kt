package ditto.ide.module

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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
import ditto.ide.csv.CsvModule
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
 * Each language module with settings has its own page under Preferences ▸ Code (IDE-152), with the settings it declares: Format on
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
    fun everyLanguageModuleWithSettingsHasItsOwnPageWithTheSettingsItDeclares() {
        val pages = languagePages()
        assertEquals(LanguageModule.all.filter { it.allSettings.isNotEmpty() }.map { it.name }.sortedBy { it.lowercase() }, pages.map { it.title }, "a page for each with settings, by name")
        assertTrue(pages.size < LanguageModule.all.size, "and none that says there are none")
        assertEquals(pages.size, pages.map { it.id }.distinct().size, "each found by its own name")
        assertTrue(KotlinModule.formatOnSave != null && MarkdownModule.formatOnSave != null, "modules with a formatter are formatted on save, or not, on their page")
        assertNull(CsvModule.formatOnSave, "a module with no formatter has no Format on save")
        assertTrue(MarkdownModule.OPENS_IN in MarkdownModule.allSettings && MarkdownModule.PICTURES in MarkdownModule.allSettings)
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
            inDocuments { dir, documents ->
                val file = dir.resolve("README.md").also { Files.writeString(it, "# Notes\n") }
                val document = checkNotNull(documents.openFile(file.filePath))
                assertEquals(DocumentMode.Split, document.modes?.mode, "opens side by side")
            }
        } finally {
            opens.choose(opens.default)
        }
    }

    private fun inDocuments(test: (java.nio.file.Path, ditto.ide.CodeDocuments) -> Unit) {
        val dir = Files.createTempDirectory("ditto-language-pages")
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
            test(dir, documents)
        } finally {
            documents.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun aPictureIsPastedIntoTheFileOrBesideItAsChosen() = inDocuments { dir, documents ->
        fun picture(bytes: ByteArray, type: String = "image/png") = object : ditto.ide.code.CodeClipboard {
            override var text: String? = null
            override fun hasImage() = true
            override fun image() = ditto.ide.code.ClipboardImage(type, bytes)
        }
        fun paste(document: ditto.ide.CodeDocument, clipboard: ditto.ide.code.CodeClipboard): String {
            document.editor.setText("", ditto.ide.code.EditKind.OTHER)
            document.editor.clipboard = clipboard
            assertTrue(ditto.ide.code.CodeActions.paste(document.editor))
            return document.editor.text
        }
        fun files() = dir.toFile().list().orEmpty().sorted()
        val one = byteArrayOf(1, 2, 3)
        val document = checkNotNull(documents.openFile(dir.resolve("My trip (1).md").also { Files.writeString(it, "") }.filePath))
        val pictures = MarkdownModule.PICTURES
        try {
            assertEquals("![](data:image/png;base64,AQID)", paste(document, picture(one)), "in the file unless chosen otherwise")
            assertEquals(listOf("My trip (1).md"), files())
            pictures.choose("separate-files")
            assertEquals("![](My%20trip%20%281%29-1.png)", paste(document, picture(one)))
            assertTrue(Files.readAllBytes(dir.resolve("My trip (1)-1.png")).contentEquals(one))
            assertEquals("![](My%20trip%20%281%29-2.png)", paste(document, picture(byteArrayOf(3, 2, 1))))
            assertEquals("![](My%20trip%20%281%29-1.jpg)", paste(document, picture(one, "image/jpeg")))
            assertEquals("![](My%20trip%20%281%29-1.png)", paste(document, picture(one)), "the same picture is kept once")
            assertEquals(listOf("My trip (1)-1.jpg", "My trip (1)-1.png", "My trip (1)-2.png", "My trip (1).md"), files())
            // One never saved has no place for a file yet.
            val new = documents.untitled("Untitled.md", dir.resolve("Untitled.md").filePath)
            assertEquals("![](data:image/png;base64,AQID)", paste(new, picture(one)))
            assertEquals(4, files().size)
        } finally {
            pictures.choose(pictures.default)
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

    @Test
    fun theCodePageStandsByItselfInAProgramThatListsItItself() = runComposeUiTest {
        setContent { EditorTheme { ditto.ide.CodeThemePage(Modifier.size(900.dp, 900.dp)) } }
        for (setting in listOf("Theme", "Font", "Save after", "Check spelling", "Middle button")) onNodeWithText(setting).assertExists()
        toolkit.ui.AutoSave.chooseIdle(toolkit.ui.AutoSave.IDLE_CHOICES.first { it != toolkit.ui.AutoSave.DEFAULT_IDLE_SECONDS })
        waitForIdle()
        onNodeWithText("Restore defaults").performClick()
        waitForIdle()
        assertEquals(toolkit.ui.AutoSave.DEFAULT_IDLE_SECONDS, toolkit.ui.AutoSave.idleSeconds)
    }

    @Test
    fun searchOverPreferencesFindsASettingOfTheCodePageAndOfALanguage() = runComposeUiTest {
        val code = ditto.ide.codePage()
        setContent { EditorTheme { PreferencesContent(listOf(code), code, Modifier.size(900.dp, 900.dp)) {} } }
        onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("introduce variable")
        waitForIdle()
        onNodeWithText("Introduce variable with var").assertExists()
        onNodeWithText("Middle button").assertDoesNotExist()
    }
}
