// Ported from IntelliJ IDEA's platform (IdeDocumentHistoryImpl, TextEditorState), intellij-community idea/253.30387.90
// (Apache License 2.0, Copyright 2000-2025 JetBrains s.r.o. and contributors). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide

import toolkit.files.filePath
import toolkit.files.path
import ditto.ide.code.Place
import java.nio.file.Path

/**
 * Where the caret was before each jump, to go back to and forward again (the mouse's back and forward buttons; Ctrl+Alt
 * and the arrows, IntelliJ's keys for them, cycle the tabs here), as IntelliJ IDEA keeps them (IdeDocumentHistoryImpl, read from 2025.3): a jump
 * (another file brought to the front, going to a declaration, a match opened from Find in Files, a link followed) that
 * moved the caret to another line or file keeps where it started; a place within [NEAR] lines of the last one kept, in
 * the same file, takes its place; at most [LIMIT] are kept. Going back keeps where it left, for going forward; a new
 * jump forgets what lay ahead.
 */
class Navigation(private val documents: CodeDocuments) {
    /** A place in a file: where its caret stood. */
    class Spot(val file: Path, val caret: Place)

    private val back = ArrayDeque<Spot>()
    private val forward = ArrayDeque<Spot>()

    /** Whether it is going back or forward, which no jump of its own keeps. */
    private var travelling = false

    val canGoBack: Boolean get() = back.isNotEmpty()
    val canGoForward: Boolean get() = forward.isNotEmpty()

    /** Where the caret of the file in front stands. */
    fun here(): Spot? = documents.front?.let { Spot(it.file.path, it.editor.primary.caret) }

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

    /** Back to where the last jump started. */
    fun goBack() = travel(back, forward)

    /** Forward again to where going back left. */
    fun goForward() = travel(forward, back)

    private fun travel(from: ArrayDeque<Spot>, to: ArrayDeque<Spot>) {
        if (from.isEmpty()) return
        val current = here()
        // Past those where the caret already stands.
        var target = from.removeLast()
        while (from.isNotEmpty() && current != null && same(current, target)) target = from.removeLast()
        current?.let { to.addLast(it) }
        travelling = true
        try {
            val document = documents.openFile(target.file.filePath) ?: return
            val buffer = document.editor.buffer
            val line = target.caret.line.coerceIn(0, buffer.lineCount - 1)
            document.editor.selectOne(Place(line, target.caret.column.coerceIn(0, buffer.line(line).length)))
            document.editor.reveal(centre = true)
        } finally {
            travelling = false
        }
    }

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
