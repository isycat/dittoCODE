package ditto.ide.code

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect as SkiaRect
import toolkit.text.loc
import toolkit.ui.Label
import toolkit.ui.Theme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Which mobile touch handle is currently being dragged. */
internal enum class TouchHandle { CARET, START, END }

/**
 * Geometry, Skia drawing, and hit-testing for mobile touch cursor/selection teardrop handles and the Android-style
 * magnifying-glass loupe.
 */
internal object CodeTouchUi {
    const val HANDLE_RADIUS_DP = 9f
    const val HANDLE_HIT_DP = 28f
    const val LOUPE_WIDTH_DP = 124f
    const val LOUPE_HEIGHT_DP = 46f
    const val LOUPE_OFFSET_DP = 54f
    const val LOUPE_ZOOM = 1.45f

    /** Center of the teardrop bulb for a handle anchored at bottom-edge ([anchorX], [anchorY]). */
    fun handleCenter(kind: TouchHandle, anchorX: Float, anchorY: Float, density: Float): Offset {
        val r = HANDLE_RADIUS_DP * density
        return when (kind) {
            TouchHandle.CARET -> Offset(anchorX, anchorY + r * 1.45f)
            TouchHandle.START -> Offset(anchorX - r * 0.75f, anchorY + r * 1.25f)
            TouchHandle.END -> Offset(anchorX + r * 0.75f, anchorY + r * 1.25f)
        }
    }

    /** Hit-tests active touch handles with a finger-friendly hit radius. */
    fun hitHandle(
        point: Offset,
        selection: Selection,
        caretAt: (Place) -> androidx.compose.ui.geometry.Rect,
        density: Float,
        shown: (androidx.compose.ui.geometry.Rect) -> Boolean,
    ): TouchHandle? {
        val hit = HANDLE_HIT_DP * density
        if (selection.empty) {
            val rect = caretAt(selection.caret)
            if (!shown(rect)) return null
            val center = handleCenter(TouchHandle.CARET, rect.left + density, rect.bottom, density)
            if (hypot(point.x - center.x, point.y - center.y) <= hit) return TouchHandle.CARET
            return null
        }
        val startRect = caretAt(selection.start)
        val endRect = caretAt(selection.end)
        val startCenter = handleCenter(TouchHandle.START, startRect.left, startRect.bottom, density)
        val endCenter = handleCenter(TouchHandle.END, endRect.left, endRect.bottom, density)
        val dStart = if (shown(startRect)) hypot(point.x - startCenter.x, point.y - startCenter.y) else Float.MAX_VALUE
        val dEnd = if (shown(endRect)) hypot(point.x - endCenter.x, point.y - endCenter.y) else Float.MAX_VALUE
        return when {
            dStart <= hit && dEnd <= hit -> if (dStart <= dEnd) TouchHandle.START else TouchHandle.END
            dStart <= hit -> TouchHandle.START
            dEnd <= hit -> TouchHandle.END
            else -> null
        }
    }

    /** Draws a teardrop touch handle anchored at ([anchorX], [anchorY]). */
    fun drawHandle(
        skia: Canvas,
        paint: Paint,
        strokePaint: Paint,
        kind: TouchHandle,
        anchorX: Float,
        anchorY: Float,
        density: Float,
        colour: Color,
    ) {
        val r = HANDLE_RADIUS_DP * density
        val center = handleCenter(kind, anchorX, anchorY, density)
        val builder = PathBuilder()
        // Pointed tip at (anchorX, anchorY) merging smoothly into the teardrop circle around center.
        val dx = anchorX - center.x
        val dy = anchorY - center.y
        val tipAngle = kotlin.math.atan2(dy.toDouble(), dx.toDouble())
        val spread = 0.62 // radians from tip axis to circle tangent
        val startAngle = tipAngle + spread
        val sweep = 2.0 * PI - 2.0 * spread
        val steps = 20
        builder.moveTo(anchorX, anchorY)
        for (i in 0..steps) {
            val angle = startAngle + sweep * (i.toDouble() / steps)
            builder.lineTo(
                center.x + (r * cos(angle)).toFloat(),
                center.y + (r * sin(angle)).toFloat(),
            )
        }
        builder.closePath()
        val path = builder.detach()
        builder.close()
        try {
            // Subtle shadow for legibility over dark/light code.
            paint.color = Color(0x55000000).toArgb()
            skia.save()
            skia.translate(0f, 1.5f * density)
            skia.drawPath(path, paint)
            skia.restore()

            paint.color = colour.toArgb()
            skia.drawPath(path, paint)

            strokePaint.color = Color(0x40FFFFFF).toArgb()
            strokePaint.strokeWidth = density
            strokePaint.pathEffect = null
            skia.drawPath(path, strokePaint)
        } finally {
            path.close()
        }
    }

    /**
     * Draws an Android-style pill magnifying-glass loupe floating above [focusPoint], invoking [drawContent] inside
     * the clipped zoomed canvas centered on [focusPoint].
     */
    fun drawLoupe(
        skia: Canvas,
        paint: Paint,
        strokePaint: Paint,
        focusPoint: Offset,
        viewWidth: Float,
        viewHeight: Float,
        density: Float,
        background: Color,
        border: Color,
        drawContent: () -> Unit,
    ) {
        val w = LOUPE_WIDTH_DP * density
        val h = LOUPE_HEIGHT_DP * density
        val radius = h * 0.5f
        val margin = 8f * density
        val cx = focusPoint.x.coerceIn(w / 2f + margin, max(w / 2f + margin, viewWidth - w / 2f - margin))
        val aboveY = focusPoint.y - LOUPE_OFFSET_DP * density - h / 2f
        val cy = if (aboveY - h / 2f >= margin) aboveY else (focusPoint.y + LOUPE_OFFSET_DP * density + h / 2f).coerceAtMost(max(h / 2f + margin, viewHeight - h / 2f - margin))
        val left = cx - w / 2f
        val top = cy - h / 2f
        val pill = RRect.makeLTRB(left, top, left + w, top + h, radius)

        // Drop shadow.
        paint.color = Color(0x66000000).toArgb()
        skia.drawRRect(RRect.makeLTRB(left, top + 3f * density, left + w, top + h + 3f * density, radius), paint)

        // Clipped zoomed viewport.
        skia.save()
        skia.clipRRect(pill, true)
        paint.color = background.toArgb()
        skia.drawRRect(pill, paint)

        skia.translate(cx, cy)
        skia.scale(LOUPE_ZOOM, LOUPE_ZOOM)
        skia.translate(-focusPoint.x, -focusPoint.y)
        drawContent()
        skia.restore()

        // Crisp pill border.
        strokePaint.color = border.toArgb()
        strokePaint.strokeWidth = 1.5f * density
        strokePaint.pathEffect = null
        skia.drawRRect(pill, strokePaint)
    }
}

/**
 * Floating mobile selection action bar (Cut / Copy / Paste / Select All) positioned above the active touch selection
 * or caret inside [CodeView].
 */
@Composable
internal fun TouchActionBar(state: CodeViewState) {
    if (!state.showTouchMenu || state.activeHandle != null) return
    val editor = state.editor
    val primary = editor.primary
    val hasSelection = !primary.empty
    val canEdit = !editor.readOnly
    val colors = Theme.colors
    val shape = RoundedCornerShape(18.dp)

    val startRect = state.caretRect(primary.start)
    val endRect = state.caretRect(primary.end)
    val anchorX = if (startRect.top == endRect.top) (startRect.left + endRect.left) * 0.5f else startRect.left
    val anchorTop = min(startRect.top, endRect.top)
    val anchorBottom = max(startRect.bottom, endRect.bottom)

    Layout(
        content = {
            Row(
                Modifier
                    .clip(shape)
                    .background(colors.panelRaised)
                    .border(1.dp, colors.borderStrong, shape)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                var first = true
                @Composable
                fun action(label: String, onClick: () -> Unit) {
                    if (!first) {
                        Box(Modifier.width(1.dp).height(16.dp).background(colors.border))
                    }
                    first = false
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .pointerInput(label, onClick) {
                                awaitPointerEventScope {
                                    var downAt: Offset? = null
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull() ?: continue
                                        when (event.type) {
                                            PointerEventType.Press -> {
                                                downAt = change.position
                                                change.consume()
                                            }
                                            PointerEventType.Release -> {
                                                val start = downAt
                                                downAt = null
                                                change.consume()
                                                if (start != null && (change.position - start).getDistance() < 20f * density) {
                                                    onClick()
                                                }
                                            }
                                            PointerEventType.Exit -> if (!change.pressed) downAt = null
                                        }
                                    }
                                }
                            }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Label(label, style = Theme.type.small, color = colors.text)
                    }
                }
                if (hasSelection && canEdit) {
                    action("Cut".loc) {
                        CodeActions.cut(editor)
                        state.dismissTouchMenu()
                    }
                }
                if (hasSelection) {
                    action("Copy".loc) {
                        CodeActions.copy(editor)
                        state.dismissTouchMenu()
                    }
                }
                if (canEdit) {
                    action("Paste".loc) {
                        editor.clipboard.read {
                            CodeActions.paste(editor)
                            state.dismissTouchMenu()
                        }
                    }
                }
                action("Select all".loc) {
                    CodeActions.selectAll(editor)
                    state.showSelectionHandles = true
                    state.showTouchMenu = true
                }
            }
        },
    ) { measurables, constraints ->
        val d = state.density
        val placeable = measurables.single().measure(Constraints(maxWidth = max(0, constraints.maxWidth - (12f * d).toInt())))
        val w = placeable.width.toFloat()
        val h = placeable.height.toFloat()
        val maxW = constraints.maxWidth.toFloat()
        val maxH = constraints.maxHeight.toFloat()
        val gap = 10f * d
        val margin = 6f * d
        val x = (anchorX - w * 0.5f).coerceIn(margin, max(margin, maxW - w - margin))
        val y = if (anchorTop - h - gap >= margin) {
            anchorTop - h - gap
        } else {
            (anchorBottom + 24f * d).coerceIn(margin, max(margin, maxH - h - margin))
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place(x.toInt(), y.toInt())
        }
    }
}
