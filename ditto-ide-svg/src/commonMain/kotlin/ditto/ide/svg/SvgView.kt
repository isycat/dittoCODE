package ditto.ide.svg

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ditto.ide.ViewedPlace
import ditto.ide.code.CodeTheme
import ditto.ide.looksAround
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import kotlin.math.min
import kotlin.math.roundToInt

private const val MOST_PIXELS = 4096f

/** What a drawing is made from. */
private data class Wanted(val text: String, val width: Float, val height: Float, val density: Float)

/**
 * The picture the SVG [text] is, shown as the image viewer shows one: in the middle, at its own size (a pixel of it a CSS
 * pixel), scaled down evenly to fit where larger, and drawn at the screen's own pixels, so sharp on any. Drawn again as
 * the text or the view changes, one drawing at a time; where the text is wrong, why, over the picture as it last was.
 */
@Composable
internal fun SvgFile(text: String, directory: FilePath?, name: String, theme: CodeTheme, modifier: Modifier) {
    var drawn by remember { mutableStateOf<SvgDrawing.Drawn?>(null) }
    var failed by remember { mutableStateOf<SvgDrawing.Failed?>(null) }
    val place = remember { ViewedPlace() }
    BoxWithConstraints(modifier.fillMaxSize().background(theme.palette.background).looksAround(place), contentAlignment = Alignment.Center) {
        val width = maxWidth.value
        val height = maxHeight.value
        // Drawn again at more pixels as it is zoomed into, so it stays sharp, up to a picture of [MOST_PIXELS] a side.
        val screen = LocalDensity.current.density
        val longest = drawn?.let { maxOf(it.width, it.height) * screen } ?: MOST_PIXELS
        val closer = place.zoom.coerceIn(1f, maxOf(1f, MOST_PIXELS / longest))
        val wanted by rememberUpdatedState(Wanted(text, width, height, screen * closer))
        LaunchedEffect(directory) {
            snapshotFlow { wanted }.conflate().collect { next ->
                // A file with nothing in it yet has nothing wrong.
                if (next.text.isBlank()) {
                    drawn = null
                    failed = null
                    return@collect
                }
                if (next.width <= 0f || next.height <= 0f) return@collect
                when (val drawing = withContext(Dispatchers.Default) { drawSvg(next.text, directory?.text, next.width, next.height, next.density) }) {
                    is SvgDrawing.Drawn -> {
                        drawn = drawing
                        failed = null
                    }
                    is SvgDrawing.Failed -> failed = drawing
                }
            }
        }
        drawn?.let { picture ->
            // As large as the view now allows, whatever it was drawn for: the next drawing is on its way.
            val scale = min(1f, min(width / picture.width, height / picture.height))
            val looked = Modifier.graphicsLayer {
                scaleX = place.zoom
                scaleY = place.zoom
                translationX = place.moved.x
                translationY = place.moved.y
            }
            Canvas(Modifier.size((picture.width * scale).dp, (picture.height * scale).dp).then(looked).semantics { contentDescription = name }) {
                val size = IntSize(this.size.width.roundToInt(), this.size.height.roundToInt())
                val image = picture.picture
                drawImage(image, IntOffset.Zero, IntSize(image.width, image.height), IntOffset.Zero, size, filterQuality = FilterQuality.Medium)
            }
        }
        failed?.let { Failure(it, theme, Modifier.align(Alignment.TopStart).fillMaxWidth().padding(16.dp)) }
    }
}

/** Why the picture could not be drawn, as a diagram that could not says it. */
@Composable
private fun Failure(failed: SvgDrawing.Failed, theme: CodeTheme, modifier: Modifier) {
    val colour = theme.palette.error
    Box(
        modifier.drawBehind {
            val corner = CornerRadius(6.dp.toPx())
            drawRoundRect(theme.palette.background, cornerRadius = corner)
            drawRoundRect(colour.copy(alpha = 0.1f), cornerRadius = corner)
            val line = 1.dp.toPx()
            drawRoundRect(colour.copy(alpha = 0.4f), Offset(line / 2, line / 2), Size(size.width - line, size.height - line), corner, Stroke(line))
        }.padding(horizontal = 16.dp, vertical = 12.dp),
    ) { BasicText(failed.message, style = TextStyle(color = theme.palette.foreground, fontSize = 14.sp, lineHeight = 21.sp)) }
}
