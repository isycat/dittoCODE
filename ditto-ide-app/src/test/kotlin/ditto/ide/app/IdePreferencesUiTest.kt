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
    fun everyPageDrawsAndTheTabsChooseIt() {
        val window = IdeTestWindow()
        val pages = com.isycat.editormodule.frame.hostPreferencesPages(window.documents, window.program)
        assertEquals(listOf("General", "Keyboard", "Code"), pages.map { it.title })
        var shown by mutableStateOf(pages.first())
        CodeScene(CodeEditor("", Language.PLAIN), width = 600, height = 530, content = {
            toolkit.appshell.PreferencesContent(pages, shown, Modifier.fillMaxSize()) { shown = it }
        }).use { scene ->
            for ((index, page) in pages.withIndex()) {
                // Each page's tab along the top, as the person clicks it.
                scene.click(TAB_X[index], TAB_Y)
                scene.frames(5)
                assertEquals(page, shown, "the ${page.title} tab shows its page")
                CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-preferences-${page.id}.png")) }
            }
        }
    }

    private companion object {
        /** Where the General, Keyboard and Code tabs stand along the top. */
        val TAB_X = floatArrayOf(40f, 125f, 205f)
        const val TAB_Y = 18f
    }
}
