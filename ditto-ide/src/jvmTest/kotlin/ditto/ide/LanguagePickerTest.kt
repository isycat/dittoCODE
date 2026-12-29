package ditto.ide

import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import toolkit.files.filePath
import java.awt.event.KeyEvent
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class LanguagePickerTest {
    @Test
    fun escapeEmptiesTheSearchAndThenCloses() {
        var closed = 0
        CodeScene(CodeEditor("", Language.PLAIN), width = 600, height = 600, content = {
            LanguagePicker(Language.PLAIN, false, Path.of("a.txt").filePath, onPick = { _, _ -> }, onDismiss = { closed++ })
        }).use { scene ->
            fun settle() = repeat(10) { scene.render().close() }
            settle()
            scene.type("kot")
            settle()
            scene.key(KeyEvent.VK_ESCAPE)
            settle()
            assertEquals(0, closed, "the first Escape empties the search")
            scene.key(KeyEvent.VK_ESCAPE)
            settle()
            assertEquals(1, closed)
        }
    }
}
