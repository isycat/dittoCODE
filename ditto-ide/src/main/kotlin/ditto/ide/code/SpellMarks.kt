package ditto.ide.code

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import toolkit.ui.spell.SpellChecking
import toolkit.ui.spell.SpellSession
import toolkit.ui.spell.SpellWord

/**
 * The misspelled words of one editor's text, kept current: read again once typing has rested, away from the interface's
 * thread (the system's checker may wait), and again as a word is ignored or added. Offsets are those of the editor's text
 * as it was read; a view draws them only while [revision] is the editor's.
 */
class SpellMarks(private val editor: CodeEditor) {
    /** The words found, and the revision of the text they were found in. */
    var words: List<SpellWord> by mutableStateOf(emptyList())
        private set
    var revision: Long by mutableStateOf(-1)
        private set

    /** The words as marks for a code view. */
    fun marks(): List<CodeMark> {
        if (revision != editor.revision) return emptyList()
        val buffer = editor.buffer
        return words.map { word ->
            CodeMark(buffer.placeOf(word.range.first), buffer.placeOf(word.range.last + 1), error = false, message = "Misspelled: ${word.text}", spelling = true)
        }
    }

    /** The word at [offset], or null. */
    fun wordAt(offset: Int): SpellWord? = if (revision != editor.revision) null else words.firstOrNull { offset in word(it) }

    private fun word(word: SpellWord) = word.range.first..(word.range.last + 1)

    /** Keeps [words] current until cancelled: the editor's text, the session and a word ignored or added, each read again after [restMillis]. */
    suspend fun follow(restMillis: Long = 400) {
        // The system's checker, found once, away from the interface's thread.
        withContext(Dispatchers.IO) { SpellChecking.installSystem() }
        snapshotFlow { Triple(editor.revision, SpellChecking.active, SpellChecking.active?.revision) }.collectLatest { (revision, session, _) ->
            if (session == null) {
                words = emptyList()
                return@collectLatest
            }
            delay(restMillis)
            read(session, revision)
        }
    }

    /** Reads the words of the text as it is at [revision] with [session], where it has not moved on. */
    suspend fun read(session: SpellSession, revision: Long) {
        val text = editor.text
        val regions = SpellRegions.of(editor)
        val found = withContext(Dispatchers.Default) { session.check(text, regions) }
        if (editor.revision != revision) return
        words = found
        this.revision = revision
    }
}
