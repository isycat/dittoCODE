package ditto.ide.markdown

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ditto.commonmark.ext.gfm.tables.TableBlock
import toolkit.text.loc

/**
 * Draws the arrows that sort [table], whose lines are [lines], one at the right of a column's name, in its cell's
 * padding, so the table is laid out as one without them: lit where the column sorts the rows, faint under the pointer, as
 * the CSV table's.
 */
internal fun DrawScope.drawArrows(table: TableBlock, shown: TableShown?, tables: TablesShown, lines: TableLines, look: MarkdownLook, measurer: TextMeasurer) {
    val sort = shown?.sort.orEmpty()
    val hovered = tables.hovered?.takeIf { it.parent?.parent?.parent === table }
    if ((sort.isEmpty() && hovered == null) || lines.rows.size < 2) return
    val on = if (hovered == null) -1 else generateSequence(hovered.previous) { it.previous }.count()
    val middle = (lines.rows[0] + lines.rows[1] + 1.dp.toPx()) / 2
    for (column in 0 until lines.columns.size - 1) {
        val at = sort.indexOfFirst { it.column == column }
        if (at < 0 && column != on) continue
        val x = lines.columns[column + 1] - CELL_X.dp.toPx() / 2
        val colour = if (at < 0) look.muted else look.link
        // Sorted by several columns, each arrow has its place in the order under it.
        val placed = at >= 0 && sort.size > 1
        val y = if (placed) middle - 5.dp.toPx() else middle
        arrow(colour, x, y, up = at < 0 || !sort[at].descending, down = at < 0 || sort[at].descending)
        if (placed) {
            val place = measurer.measure((at + 1).toString(), TextStyle(color = colour, fontFamily = look.body, fontSize = 9.sp))
            drawText(place, topLeft = Offset(x - place.size.width / 2f, y + 5.dp.toPx()))
        }
    }
}

private fun DrawScope.arrow(colour: Color, x: Float, y: Float, up: Boolean, down: Boolean) {
    val half = 4.5.dp.toPx()
    val head = 2.5.dp.toPx()
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(colour, Offset(x1, y1), Offset(x2, y2), 1.2.dp.toPx(), StrokeCap.Round)
    line(x, y - half, x, y + half)
    if (up) for (side in listOf(-head, head)) line(x + side, y - half + head, x, y - half)
    if (down) for (side in listOf(-head, head)) line(x + side, y + half - head, x, y + half)
}

/** How tall the line under a long table is, which says which of its rows show and turns its pages. */
internal const val PAGES_HEIGHT = 32f

/** Under a long table: the page before and the next, which rows show, and every row at once. */
@Composable
internal fun TablePages(shown: TableShown, look: MarkdownLook) {
    val style = bodyStyle(look).copy(color = look.muted, fontSize = 12.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum")
    Row(Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
        if (shown.pages > 1) {
            PageButton("Previous page".loc, look, left = true, enabled = shown.page > 0) { shown.turn(shown.page - 1) }
            PageButton("Next page".loc, look, left = false, enabled = shown.page < shown.pages - 1) { shown.turn(shown.page + 1) }
            BasicText("{from}–{to} of {count} rows".loc("from" to (shown.places.first + 1).toString(), "to" to (shown.places.last + 1).toString(), "count" to shown.count.toString()), Modifier.padding(start = 6.dp, end = 12.dp), style)
        }
        val link = Modifier.pointerHoverIcon(PointerIcon.Hand).pressed(shown) { shown.showWhole(!shown.whole) }
        BasicText(if (shown.whole) "Show pages".loc else "Show all".loc, link, style.copy(color = look.link))
    }
}

@Composable
private fun PageButton(name: String, look: MarkdownLook, left: Boolean, enabled: Boolean, turn: () -> Unit) {
    val press = if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier
    Box(
        Modifier.width(24.dp).fillMaxHeight().semantics { contentDescription = name }.then(press)
            // A click where there is no page further does nothing, not even in the text.
            .pressed(turn) { if (enabled) turn() }
            .drawBehind {
                val colour = if (enabled) look.foreground else look.muted.copy(alpha = 0.3f)
                val across = 2.25.dp.toPx() * if (left) 1 else -1
                val half = 4.5.dp.toPx()
                val tip = Offset(center.x - across, center.y)
                for (y in listOf(-half, half)) drawLine(colour, Offset(center.x + across, center.y + y), tip, 1.5.dp.toPx(), StrokeCap.Round)
            },
    )
}
