package ditto.ide.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import kotlin.test.Test
import kotlin.test.assertEquals

/** The IDE's Preferences pages, drawn as its Preferences window draws them, at its size. */
class IdePreferencesUiTest {
    @Test
    fun everyPageDrawsAndTheSectionsChooseIt() {
        val window = IdeTestWindow()
        val pages = com.isycat.editormodule.frame.hostPreferencesPages(window.documents, window.program)
        assertEquals(listOf("General", "Keyboard", "Code"), pages.map { it.title })
        var shown by mutableStateOf(pages.first())
        CodeScene(CodeEditor("", Language.PLAIN), width = 820, height = 570, content = {
            toolkit.appshell.PreferencesContent(pages, shown, Modifier.fillMaxSize()) { shown = it }
        }).use { scene ->
            // From the last up: a page's own parts are listed under its section while it shows, and move those below.
            for ((index, page) in pages.withIndex().reversed()) {
                // Each page's section in the list down the left, as the person clicks it.
                scene.click(SECTION_X, SECTION_Y[index])
                scene.frames(5)
                assertEquals(page, shown, "the ${page.title} section shows its page")
                CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-preferences-${page.id}.png")) }
            }
        }
    }

    private companion object {
        /** Where the General, Keyboard and Code sections stand down the left, under the search: 30 from one to the next. */
        const val SECTION_X = 60f
        val SECTION_Y = floatArrayOf(69f, 99f, 129f)
    }
}
