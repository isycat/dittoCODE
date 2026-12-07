package ditto.ide.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import toolkit.ui.spell.squiggle as drawSquiggle

/** A wavy line from [x0] to [x1] at [y], as a code view underlines what a compiler or a spell checker marks. */
internal fun DrawScope.squiggle(colour: Color, x0: Float, x1: Float, y: Float, density: Float) = drawSquiggle(colour, x0, x1, y, density)
