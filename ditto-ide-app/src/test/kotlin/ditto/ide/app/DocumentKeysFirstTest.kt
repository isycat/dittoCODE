package ditto.ide.app

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import com.isycat.editormodule.host.InputRouter
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import toolkit.files.filePath
import toolkit.ui.TextFocus

/** No key a document has for what it can do now is taken by the window first, in any scheme dittoCODE ships for this system. */
@OptIn(InternalComposeUiApi::class)
class DocumentKeysFirstTest {
    @Test
    fun theWindowTakesNoKeyOfTheDocumentInFront() {
        val directory = Files.createTempDirectory("document-keys")
        val files = listOf("Snow.kt" to "fun flakes(): Int {\n    return 3\n}\nval more = flakes()\n", "Plan.md" to "# Plan\n\nSnow falls\n")
        for ((name, text) in files) Files.writeString(directory.resolve(name), text)
        try {
            val program = ideProgram(TestIde)
            val state = ideDocuments(program, CoroutineScope(Dispatchers.Unconfined), preferences = null, IdeParts.of(program, shared = null))
            val keymap = state.settings.keymap
            for ((name, _) in files) {
                state.open(directory.resolve(name).filePath)
                val until = System.nanoTime() + 30_000_000_000
                while (state.front?.title != name) {
                    check(System.nanoTime() < until) { "$name never opened" }
                    Thread.sleep(20)
                }
                val front = checkNotNull(state.front)
                for (scheme in keymap.schemes) {
                    keymap.choose(scheme)
                    val can = front.keyActions.filter { it.enabled() }
                    assertTrue(can.isNotEmpty(), "$name has keys")
                    val taken = can.flatMap { action -> keymap.chords(action).filter { it.then == null && !it.doubleTap }.map { action.key to it } }.filter { (_, chord) ->
                        // One that starts a two-key chord waits for its second key, whoever has it.
                        !keymap.startsChord(chord, can) && InputRouter(state, TextFocus()) {}.first(chord)
                    }
                    assertEquals(emptyList(), taken.map { (key, chord) -> "$key ${keymap.text(chord)}" }, "$name in $scheme")
                }
                keymap.choose(keymap.schemes.first())
                val definition = front.keyActions.single { it.key == "code/go-to-definition" }
                val f12 = KeyEvent(Key.F12, KeyEventType.KeyDown)
                assertEquals(definition.enabled(), InputRouter(state, TextFocus()) {}.binds(f12), "$name: F12 is the document's where it goes to definitions")
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
