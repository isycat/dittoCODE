package ditto.ide.module

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import ditto.ide.code.CodeClipboard
import ditto.ide.code.SelectableText
import toolkit.ui.EditorTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/** A right click in text that is only read (Markdown's preview) opens the program's own menu, which selects and copies it (CODE-79). */
@OptIn(ExperimentalTestApi::class)
class SelectableTextMenuTest {
    @Test
    fun theMenuSelectsAllAndCopies() = runComposeUiTest {
        val clipboard = object : CodeClipboard {
            override var text: String? = null
        }
        setContent { EditorTheme { SelectableText(Modifier.size(400.dp, 200.dp), clipboard) { BasicText("only read") } } }
        fun choose(row: String) {
            onAllNodes(isRoot()).onLast().performMouseInput { rightClick(Offset(20f, 10f)) }
            waitForIdle()
            onNodeWithText(row).performClick()
            waitForIdle()
        }
        choose("Select all")
        choose("Copy")
        assertEquals("only read", clipboard.text)
    }
}
