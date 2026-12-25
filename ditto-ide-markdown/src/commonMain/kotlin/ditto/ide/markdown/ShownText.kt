package ditto.ide.markdown

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates

/** Where a document's text stands in its view, by its blocks' places in their list, for what floats over it. */
internal class ShownText {
    private val blocks = HashMap<Int, ArrayList<LaidText>>()

    fun add(index: Int, texts: ArrayList<LaidText>) {
        blocks[index] = texts
    }

    /** The block at [index] is gone; not where another took its place. */
    fun remove(index: Int, texts: ArrayList<LaidText>) {
        if (blocks[index] === texts) blocks -= index
    }

    /** Whether a line of the blocks [list] shows lies within [area], in the pixels of the window's content. */
    fun within(list: LazyListState, area: Rect): Boolean =
        // Only what shows: blocks kept beside it still say where they last stood.
        list.layoutInfo.visibleItemsInfo.any { item -> blocks[item.index]?.any { it.within(area) } == true }
}

/** One text of a block: where it stands, and each of its lines within it. */
internal class LaidText {
    var coordinates: LayoutCoordinates? = null
    var lines: List<Rect> by mutableStateOf(emptyList())

    fun within(area: Rect): Boolean {
        val lines = lines
        val origin = coordinates?.takeIf { it.isAttached }?.localToRoot(Offset.Zero) ?: return false
        val here = area.translate(-origin)
        return lines.any { !it.isEmpty && it.overlaps(here) }
    }
}

internal val LocalShownText = staticCompositionLocalOf<ShownText?> { null }

/** The texts of the block being drawn. */
internal val LocalBlockTexts = staticCompositionLocalOf<ArrayList<LaidText>?> { null }
