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
import toolkit.ui.spell.installSystem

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
        snapshotFlow { Triple(editor.revision, SpellChecking.active, SpellChecking.active?.revision) to editor.inSight }.collectLatest { (state, _) ->
            val (revision, session, _) = state
            if (session == null) {
                words = emptyList()
                return@collectLatest
            }
            delay(restMillis)
            read(session, revision)
        }
    }

    /**
     * Reads the words of the text as it is at [revision] with [session], where it has not moved on: those of the lines in
     * sight and [AROUND] lines either side, so a huge text costs what a small one does, read again as the view moves on.
     * IntelliJ IDEA stops checking a file over 2.5 MB and VS Code's spell checker reads a file's first 500 KB; this reads
     * wherever the person looks.
     */
    suspend fun read(session: SpellSession, revision: Long) {
        val buffer = editor.buffer
        val sight = editor.inSight
        val from = (sight.first - AROUND).coerceIn(0, buffer.lineCount - 1)
        val to = (sight.last + AROUND).coerceIn(from, buffer.lineCount - 1)
        val base = buffer.offsetOf(Place(from, 0))
        val text = buffer.text(Place(from, 0), Place(to, buffer.lineLength(to)))
        val markdown = editor.language === ditto.ide.code.languages.MarkdownLanguage
        val regions = if (markdown) null else SpellRegions.commentsAndStrings(editor, from, to, text)
        val lines = if (markdown && from > 0) buffer.snapshot() else null
        val found = withContext(Dispatchers.Default) {
            val read = regions ?: SpellRegions.markdown(text, lines?.let { SpellRegions.fenceAt(it, from) })
            session.check(text, read).map { if (base == 0) it else SpellWord(it.text, (it.range.first + base)..(it.range.last + base)) }
        }
        if (editor.revision != revision) return
        words = found
        this.revision = revision
    }

    companion object {
        /** How many lines either side of those in sight are read: a file of up to twice this many is read whole. */
        const val AROUND = 2_000
    }
}
