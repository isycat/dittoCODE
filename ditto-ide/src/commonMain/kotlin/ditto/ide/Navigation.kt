// Ported from IntelliJ IDEA's platform (IdeDocumentHistoryImpl, TextEditorState), intellij-community idea/253.30387.90
// (Apache License 2.0, Copyright 2000-2025 JetBrains s.r.o. and contributors). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide

import toolkit.files.FilePath
import ditto.ide.code.Place
import toolkit.ui.BackForward

/**
 * Where the caret was before each jump, to go back to and forward again (the mouse's back and forward buttons; Ctrl+Alt
 * and the arrows, IntelliJ's keys for them, cycle the tabs here), as IntelliJ IDEA keeps them (IdeDocumentHistoryImpl, read from 2025.3): a jump
 * (another file brought to the front, going to a declaration, a match opened from Find in Files, a link followed) that
 * moved the caret to another line or file keeps where it started; a place within [NEAR] lines of the last one kept, in
 * the same file, takes its place; at most [LIMIT] are kept. Going back keeps where it left, for going forward; a new
 * jump forgets what lay ahead. Only files still open are gone to: a place in one closed since is passed over, and with
 * none left there is no step to take, so the host goes on to its tabs ([BackForward]).
 */
class Navigation(private val documents: CodeDocuments) : BackForward {
    /** A place in a file: where its caret stood, and which view when split side by side. */
    class Spot(val file: FilePath, val caret: Place, val document: CodeDocument? = null)

    private val back = ArrayDeque<Spot>()
    private val forward = ArrayDeque<Spot>()

    /** Whether it is going back or forward, which no jump of its own keeps. */
    private var travelling = false

    /** Where the caret of the file in front stands. */
    fun here(): Spot? = documents.front?.let { Spot(it.file, it.editor.primary.caret, it) }

    /** Runs [jump], which moves the caret here or to another file, keeping where it started if it moved. */
    fun jump(jump: () -> Unit) {
        val from = here()
        jump()
        jumped(from)
    }

    /** After a jump that started at [from]: kept, where the caret moved to another line or file. */
    fun jumped(from: Spot?) {
        if (travelling || from == null) return
        val to = here() ?: return
        if (to.file == from.file && to.caret.line == from.caret.line) return
        keep(back, from)
        forward.clear()
    }

    /** Back to where the last jump in a file still open started; whether there was one. */
    override fun back(): Boolean = travel(back, forward)

    /** Forward again to where going back left, in a file still open; whether there was one. */
    override fun forward(): Boolean = travel(forward, back)

    private fun travel(from: ArrayDeque<Spot>, to: ArrayDeque<Spot>): Boolean {
        val current = here()
        val open = from.indices.reversed().filter { documentAt(from[it]) != null }
        // Past those near where the caret already stands; with only those left, the farthest back, where it is another line.
        val index = open.firstOrNull { current == null || !same(current, from[it]) }
            ?: open.lastOrNull { from[it].caret.line != current?.caret?.line }
            ?: return false
        val target = from[index]
        val document = documentAt(target) ?: return false
        while (from.size > index) from.removeLast()
        current?.let { to.addLast(it) }
        travelling = true
        try {
            documents.show(document)
            val buffer = document.editor.buffer
            val line = target.caret.line.coerceIn(0, buffer.lineCount - 1)
            document.editor.selectOne(Place(line, target.caret.column.coerceIn(0, buffer.line(line).length)))
            document.editor.reveal(centre = true)
        } finally {
            travelling = false
        }
        return true
    }

    /** The open document [spot] is in, preferring its originating split view when still open; null once its file is closed. */
    private fun documentAt(spot: Spot): CodeDocument? =
        spot.document?.takeIf { view -> view in view.shared.views && documents.documents.any { it.shared === view.shared } }
            ?: documents.front?.takeIf { it.file == spot.file }
            ?: documents.documents.firstOrNull { it.file == spot.file }

    /** [spot] put last in [list], in place of the last where they are the same place; the oldest let go past [LIMIT]. */
    private fun keep(list: ArrayDeque<Spot>, spot: Spot) {
        if (list.isNotEmpty() && same(list.last(), spot)) list.removeLast()
        list.addLast(spot)
        if (list.size > LIMIT) list.removeFirst()
    }

    /** The same place, as IntelliJ's TextEditorState merges two: the same file, the caret fewer than [NEAR] lines apart. */
    private fun same(a: Spot, b: Spot): Boolean = a.file == b.file && kotlin.math.abs(a.caret.line - b.caret.line) < NEAR

    companion object {
        /** IntelliJ's `editor.navigation.history.stack.size`. */
        const val LIMIT = 150

        /** IntelliJ's TextEditorState.MIN_CHANGE_DISTANCE. */
        const val NEAR = 4
    }
}
