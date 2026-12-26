package ditto.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.isycat.compose.ditto.Floating
import com.isycat.compose.ditto.FloatingContent
import com.isycat.compose.ditto.floating
import ditto.ide.code.CodeThemes

/** What says something of the code at a place in it (what a name is, a call's parameters), framed as the design's tooltip. */
@Composable
internal fun FloatingCard(modifier: Modifier = Modifier, arrangement: Arrangement.Vertical = Arrangement.Top, ground: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = DittoParts {
    Column(Modifier.floating(Floating.Tooltip).then(ground).then(modifier), arrangement) { FloatingContent { content() } }
}

/** [FloatingCard] for code: on the code's own background, as its colours are made for it. */
@Composable
internal fun CodeCard(modifier: Modifier = Modifier, arrangement: Arrangement.Vertical = Arrangement.Top, content: @Composable ColumnScope.() -> Unit) =
    FloatingCard(modifier, arrangement, Modifier.background(CodeThemes.current.palette.background), content)
