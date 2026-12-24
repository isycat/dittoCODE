package ditto.ide.code

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * [ScrollLane]'s bar for what a document scrolls by Compose: a table both ways, a wide table or a long line of code in
 * Markdown sideways. Its lane is as wide, its thumb looks and widens the same, over code in [palette].
 */
@Composable
fun LaneBar(of: ScrollbarAdapter, orientation: Orientation, palette: EditorPalette, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val dragged by source.collectIsDraggedAsState()
    val lit = hovered || dragged
    val style = remember(palette, orientation, lit) {
        ScrollbarStyle(
            minimalHeight = ScrollLane.LEAST_THUMB.dp, thickness = ScrollLane.WIDTH.dp,
            shape = LaneThumb(orientation, if (lit) ScrollLane.THUMB_LIT else ScrollLane.THUMB), hoverDurationMillis = 0,
            unhoverColor = ScrollLane.thumbColour(palette, ScrollLane.REST), hoverColor = ScrollLane.thumbColour(palette, ScrollLane.HOVER),
        )
    }
    if (orientation == Orientation.Vertical) VerticalScrollbar(of, modifier, style = style, interactionSource = source)
    else HorizontalScrollbar(of, modifier, style = style, interactionSource = source)
}

/** The thumb, [thick] dp of the lane's middle, round at its ends. */
private class LaneThumb(private val orientation: Orientation, private val thick: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val half = thick / 2 * density.density
        val round = CornerRadius(half)
        return Outline.Rounded(
            if (orientation == Orientation.Vertical) RoundRect(size.width / 2 - half, 0f, size.width / 2 + half, size.height, round)
            else RoundRect(0f, size.height / 2 - half, size.width, size.height / 2 + half, round),
        )
    }
}
