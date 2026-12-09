package ditto.ide.toml

import androidx.compose.runtime.LaunchedEffect
import ditto.ide.TomlCompletion
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.CodeView
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.languages.TomlLanguage
import ditto.ide.code.Themes
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Completion in a large TOML file: what completes is read off the interface's thread, from the lines as they stand
 * (no copy of the text), so typing in it costs what typing without completion does. On 12-09 it read the whole text
 * on the interface's thread for every key: a 100 MB file froze and ran out of memory.
 */
class TomlCompletionTest {
    @Test
    fun aLargeFilesCompletionIsReadOffTheInterfacesThreadFromItsLines() {
        // Some 8 MB: a header and two keys, again and again.
        val text = buildString { repeat(200_000) { append("[table$it]\nname = \"x$it\"\nsize = $it\n\n") } }
        val editor = CodeEditor(text, TomlLanguage)
        val reads = Collections.synchronizedList(ArrayList<Pair<Boolean, Boolean>>())
        val offers = listOf(TomlSchema.Offer("version", "version", ""), TomlSchema.Offer("verbose", "verbose", ""))
        val completion = TomlCompletion(editor) { read, offset ->
            reads += java.awt.EventQueue.isDispatchThread() to (read is String)
            // The word before the caret, as a schema's keys complete it.
            var from = offset
            while (from > 0 && read[from - 1].isLetter()) from--
            TomlCompletion.Found(from, offers, "k", androidx.compose.ui.graphics.Color.White)
        }
        CodeScene(editor, Themes.DITTO_DARK, content = { focus ->
            CodeView(editor, Themes.DITTO_DARK, focusRequester = focus)
            LaunchedEffect(completion) { completion.follow() }
        }).use { scene ->
            val end = editor.buffer.end
            for ((i, c) in "ver".withIndex()) {
                val at = Place(end.line, end.column + i)
                editor.change(EditKind.TYPING, listOf(CodeEditor.Replacement(at, at, c.toString())), listOf(Selection(Place(at.line, at.column + 1), Place(at.line, at.column + 1))))
                completion.typed(c.toString())
                scene.frames(1)
            }
            scene.renderAsWorkComes("completion open for the word typed") { completion.open?.caret == editor.primary.caret }
            val open = assertNotNull(completion.open)
            assertEquals(listOf("version", "verbose"), open.offers.map { it.label })
            assertTrue(reads.isNotEmpty())
            assertFalse(reads.any { it.first }, "read on the interface's thread")
            assertFalse(reads.any { it.second }, "read from a copy of the text")
        }
    }

    @Test
    fun aFileNamesItsOwnSchemaOnlyInItsRootTable() {
        assertTrue(TomlSchema.mayName("#:schema ./cargo.json\n[package]\n"))
        assertTrue(TomlSchema.mayName("# A file.\n\"\$schema\" = \"x.json\"\n[a]\n"))
        assertTrue(TomlSchema.mayName("list = [\n  [1, 2],\n]\n'\$schema' = \"x.json\"\n"))
        assertFalse(TomlSchema.mayName("[a]\n\"\$schema\" = \"x.json\"\n"))
        // A header-like line inside a multi-line string is no header; one after the root table ends it.
        assertFalse(TomlSchema.mayName("b = '''\n[c]\n'''\n[d]\n#:schema x.json\n"))
        assertTrue(TomlSchema.mayName("b = '''\n[c]\n'''\n#:schema x.json\n"))
        assertFalse(TomlSchema.mayName(""))
    }
}
