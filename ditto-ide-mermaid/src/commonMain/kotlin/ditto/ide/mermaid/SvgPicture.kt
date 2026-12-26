package ditto.ide.mermaid

import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color4f
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Gradient
import org.jetbrains.skia.Image
import org.jetbrains.skia.MaskFilter
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.Path
import org.jetbrains.skia.PathEffect
import org.jetbrains.skia.Picture
import org.jetbrains.skia.PictureRecorder
import org.jetbrains.skia.Point
import org.jetbrains.skia.RRect
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Shader
import org.jetbrains.skia.TextLine
import kotlin.io.encoding.Base64
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** A drawn diagram: its [picture], [width] by [height] CSS pixels, drawn sharp at any scale, and where its links are. */
internal class SvgPicture(val picture: Picture, val width: Float, val height: Float, val links: List<Link>) {
    class Link(val area: Rect, val target: String)
}

/**
 * Draws the SVG Mermaid writes into a picture, as a browser draws it: shapes, paths, text, gradients, shadows, links and
 * pictures in the text itself (`data:`); it fetches nothing. An edge's moving dashes (`animate`) stand still. Text in a
 * link is [link]'s colour, underlined, as GitHub shows it. What multiplies its colours with the page's (a Sankey diagram's bands) lights up a [dark] one instead,
 * where they would be lost.
 */
internal class SvgPainter(private val link: Int, private val dark: Boolean) {
    /** What a shape's `fill` or `stroke` names. */
    private sealed interface Ink {
        class Colour(val argb: Int) : Ink
        class Named(val id: String) : Ink
    }

    /** What an element takes from those it is in. */
    private data class Look(
        val fill: Ink? = Ink.Colour(BLACK), val stroke: Ink? = null, val strokeWidth: Float = 1f, val dashes: String? = null, val dashOffset: Float = 0f,
        val cap: PaintStrokeCap = PaintStrokeCap.BUTT, val join: PaintStrokeJoin = PaintStrokeJoin.MITER, val miter: Float = 4f,
        val fillOpacity: Float = 1f, val strokeOpacity: Float = 1f,
        val family: String? = null, val size: Float = 16f, val weight: Int = 400, val italic: Boolean = false,
        val anchor: String = "start", val baseline: String = "auto", val preserve: Boolean = false, val underline: Boolean = false,
        /** The link it is in. */
        val target: String? = null,
    )

    private lateinit var canvas: Canvas
    private val gradients = HashMap<String, SvgElement>()
    private val links = ArrayList<SvgPicture.Link>()

    fun paint(svg: SvgElement): SvgPicture {
        val (left, top, width, height) = numbers(requireNotNull(svg.attributes["viewBox"]) { "the picture has no size" })
        val recorder = PictureRecorder()
        canvas = recorder.beginRecording(Rect.makeWH(width, height))
        canvas.clipRect(Rect.makeWH(width, height))
        val place = Matrix33.makeTranslate(-left, -top)
        canvas.concat(place)
        gather(svg)
        // The list of fonts GitHub gives is the picture's own; only what differs from it is looked up.
        val look = look(svg, Look()).copy(family = null)
        fonts = svg.attributes["font-family"]
        for (child in svg.elements) element(child, look, place)
        return SvgPicture(recorder.finishRecordingAsPicture(), width, height, links)
    }

    private var fonts: String? = null

    private fun gather(element: SvgElement) {
        if (element.name == "linearGradient") element.attributes["id"]?.let { gradients[it] = element }
        element.elements.forEach(::gather)
    }

    private fun look(element: SvgElement, from: Look): Look {
        val a = element.attributes
        if (a.isEmpty()) return from
        val size = a["font-size"]?.let { length(it, from.size) } ?: from.size
        return from.copy(
            fill = a["fill"]?.let { ink(it) { from.fill } } ?: if ("fill" in a) null else from.fill,
            stroke = a["stroke"]?.let { ink(it) { from.stroke } } ?: if ("stroke" in a) null else from.stroke,
            strokeWidth = a["stroke-width"]?.let { length(it, size) } ?: from.strokeWidth,
            dashes = a["stroke-dasharray"] ?: from.dashes,
            dashOffset = a["stroke-dashoffset"]?.let { length(it, size) } ?: from.dashOffset,
            cap = when (a["stroke-linecap"]) {
                "round" -> PaintStrokeCap.ROUND
                "square" -> PaintStrokeCap.SQUARE
                "butt" -> PaintStrokeCap.BUTT
                else -> from.cap
            },
            join = when (a["stroke-linejoin"]) {
                "round" -> PaintStrokeJoin.ROUND
                "bevel" -> PaintStrokeJoin.BEVEL
                "miter" -> PaintStrokeJoin.MITER
                else -> from.join
            },
            miter = a["stroke-miterlimit"]?.toFloatOrNull() ?: from.miter,
            fillOpacity = a["fill-opacity"]?.let(::share) ?: from.fillOpacity,
            strokeOpacity = a["stroke-opacity"]?.let(::share) ?: from.strokeOpacity,
            family = a["font-family"]?.takeIf { it != fonts } ?: from.family,
            size = size,
            weight = when (val weight = a["font-weight"]) {
                null -> from.weight
                "bold", "bolder" -> 700
                "normal", "lighter" -> 400
                else -> weight.toIntOrNull() ?: from.weight
            },
            italic = a["font-style"]?.let { it == "italic" || it == "oblique" } ?: from.italic,
            anchor = a["text-anchor"] ?: from.anchor,
            baseline = a["dominant-baseline"] ?: a["alignment-baseline"] ?: from.baseline,
            preserve = a["space"]?.let { it == "preserve" } ?: from.preserve,
            underline = a["text-decoration"]?.let { "underline" in it } ?: from.underline,
        )
    }

    private inline fun ink(value: String, inherited: () -> Ink?): Ink? = when {
        value == "inherit" || value == "currentColor" -> inherited()
        value.startsWith("url(") -> Ink.Named(value.substringAfter('#').substringBefore(')').trim('"', '\''))
        else -> CssColours.parse(value)?.let { Ink.Colour(it) }
    }

    private fun element(element: SvgElement, from: Look, outer: Matrix33) {
        val a = element.attributes
        if (element.name in UNSHOWN || a["display"] == "none" || a["visibility"] == "hidden") return
        var look = look(element, from)
        val target = if (element.name == "a") a["href"] else null
        if (target != null) look = look.copy(target = target)
        val transform = a["transform"]?.let(::matrix)
        val place = if (transform == null) outer else outer.makeConcat(transform)
        val opacity = a["opacity"]?.let(::share) ?: 1f
        val multiplied = a["mix-blend-mode"] == "multiply"
        val saved = canvas.saveCount
        if (transform != null) {
            canvas.save()
            canvas.concat(transform)
        }
        if (opacity < 1f || multiplied) canvas.saveLayer(null, Paint().apply {
            setAlphaf(opacity.coerceIn(0f, 1f))
            if (multiplied) blendMode = if (dark) BlendMode.SCREEN else BlendMode.MULTIPLY
        })
        when (element.name) {
            "text" -> text(element, look, place)
            "image" -> image(a, look)
            "g", "a", "svg", "switch" -> for (child in element.elements) element(child, look, place)
            else -> shape(element.name, a, look)?.let { path -> draw(path, look, a["filter"], place, filled = element.name != "line") }
        }
        canvas.restoreToCount(saved)
    }

    private fun shape(name: String, a: Map<String, String>, look: Look): Path? {
        fun of(key: String) = a[key]?.let { length(it, look.size) } ?: 0f
        return when (name) {
            "path" -> a["d"]?.let { Path.makeFromSVGString(it) }
            "rect" -> {
                val rect = Rect.makeXYWH(of("x"), of("y"), of("width").coerceAtLeast(0f), of("height").coerceAtLeast(0f))
                if (rect.width == 0f || rect.height == 0f) return null
                val rx = (a["rx"] ?: a["ry"])?.let { length(it, look.size) } ?: 0f
                val ry = (a["ry"] ?: a["rx"])?.let { length(it, look.size) } ?: 0f
                if (rx <= 0f || ry <= 0f) Path.Rect(rect) else Path.RRect(RRect.makeXYWH(rect.left, rect.top, rect.width, rect.height, rx.coerceAtMost(rect.width / 2), ry.coerceAtMost(rect.height / 2)))
            }
            "circle" -> if (of("r") <= 0f) null else Path.Circle(of("cx"), of("cy"), of("r"))
            "ellipse" -> Path.Oval(Rect(of("cx") - of("rx"), of("cy") - of("ry"), of("cx") + of("rx"), of("cy") + of("ry")))
            "line" -> Path.Line(Point(of("x1"), of("y1")), Point(of("x2"), of("y2")))
            "polygon", "polyline" -> {
                val points = numbers(a["points"].orEmpty()).chunked(2).filter { it.size == 2 }.map { (x, y) -> Point(x, y) }
                if (points.size < 2) null else Path.Polygon(points.toTypedArray(), name == "polygon")
            }
            else -> null
        }
    }

    private fun draw(path: Path, look: Look, filter: String?, place: Matrix33, filled: Boolean = true) {
        val bounds = path.bounds
        val fill = if (filled) paint(look.fill, look.fillOpacity, bounds) else null
        val stroke = if (look.strokeWidth > 0f) paint(look.stroke, look.strokeOpacity, bounds)?.apply { stroked(look) } else null
        if (filter != null && (fill != null || stroke != null)) shadow(path, filter, fill != null, stroke != null, look)
        fill?.let { canvas.drawPath(path, it) }
        stroke?.let { canvas.drawPath(path, it) }
        look.target?.let { links += SvgPicture.Link(mapped(place, bounds), it) }
    }

    private fun Paint.stroked(look: Look) {
        mode = PaintMode.STROKE
        strokeWidth = look.strokeWidth
        strokeCap = look.cap
        strokeJoin = look.join
        strokeMiter = look.miter
        val dashes = look.dashes?.let(::numbers).orEmpty()
        if (dashes.any { it > 0f }) pathEffect = PathEffect.makeDash((if (dashes.size % 2 == 0) dashes else dashes + dashes).toFloatArray(), look.dashOffset)
    }

    /** `drop-shadow(x y blur colour)`: the shape's own outline blurred behind it, which costs a fraction of a filter over all it draws. */
    private fun shadow(path: Path, filter: String, filled: Boolean, stroked: Boolean, look: Look) {
        val shadow = SHADOW.find(filter) ?: return
        val (x, y, blur) = shadow.groupValues.drop(1).take(3).map { it.toFloatOrNull() ?: 0f }
        val colour = CssColours.parse(shadow.groupValues[4]) ?: return
        canvas.save()
        canvas.translate(x, y)
        canvas.drawPath(path, Paint().apply {
            isAntiAlias = true
            color = colour
            mode = if (filled && stroked) PaintMode.STROKE_AND_FILL else if (filled) PaintMode.FILL else PaintMode.STROKE
            strokeWidth = look.strokeWidth
            if (blur > 0f) maskFilter = MaskFilter.makeBlur(FilterBlurMode.NORMAL, blur)
        })
        canvas.restore()
    }

    private fun paint(ink: Ink?, opacity: Float, bounds: Rect): Paint? {
        val paint = Paint().apply { isAntiAlias = true }
        when (ink) {
            null -> return null
            is Ink.Colour -> paint.color = ink.argb
            is Ink.Named -> paint.shader = gradients[ink.id]?.let { shader(it, bounds) } ?: return null
        }
        if (opacity < 1f) paint.setAlphaf(paint.alphaf * opacity.coerceIn(0f, 1f))
        return if (paint.alpha == 0) null else paint
    }

    private fun shader(gradient: SvgElement, bounds: Rect): Shader? {
        val a = gradient.attributes
        fun at(key: String, none: Float) = a[key]?.let(::share) ?: none
        var from = Point(at("x1", 0f), at("y1", 0f))
        var to = Point(at("x2", 1f), at("y2", 0f))
        if (a["gradientUnits"] != "userSpaceOnUse") {
            // Of a shape with no width or no height, SVG draws none.
            if (bounds.width == 0f || bounds.height == 0f) return null
            from = Point(bounds.left + from.x * bounds.width, bounds.top + from.y * bounds.height)
            to = Point(bounds.left + to.x * bounds.width, bounds.top + to.y * bounds.height)
        }
        val stops = gradient.elements.filter { it.name == "stop" }
        val colours = stops.map { stop ->
            val colour = Color4f(stop.attributes["stop-color"]?.let(CssColours::parse) ?: BLACK)
            Color4f(colour.r, colour.g, colour.b, colour.a * (stop.attributes["stop-opacity"]?.let(::share) ?: 1f))
        }
        if (colours.size < 2) return null
        return Shader.makeLinearGradient(from, to, Gradient(Gradient.Colors(colours.toTypedArray(), stops.map { it.attributes["offset"]?.let(::share) ?: 0f }.toFloatArray(), FilterTileMode.CLAMP)))
    }

    private fun image(a: Map<String, String>, look: Look) {
        val data = a["href"]?.takeIf { it.startsWith("data:") && ";base64," in it } ?: return
        val image = runCatching { Image.makeFromEncoded(Base64.Mime.decode(data.substringAfter(";base64,"))) }.getOrNull() ?: return
        fun of(key: String, none: Float) = a[key]?.let { length(it, look.size) } ?: none
        var into = Rect.makeXYWH(of("x", 0f), of("y", 0f), of("width", image.width.toFloat()), of("height", image.height.toFloat()))
        if (a["preserveAspectRatio"] != "none") {
            val scale = minOf(into.width / image.width, into.height / image.height)
            val width = image.width * scale
            val height = image.height * scale
            into = Rect.makeXYWH(into.left + (into.width - width) / 2, into.top + (into.height - height) / 2, width, height)
        }
        canvas.drawImageRect(image, into)
    }

    // Text.

    /** Letters set alike, standing at [x] and [y] where those are given, else after what comes before. */
    private class Run(val text: String, val look: Look, val x: Float?, val y: Float?, val dx: Float, val dy: Float)

    private fun text(element: SvgElement, look: Look, place: Matrix33) {
        val runs = ArrayList<Run>()
        collect(element, look, runs)
        if (!look.preserve) tidy(runs)
        var x = 0f
        var y = 0f
        var index = 0
        while (index < runs.size) {
            // Each run with an x of its own starts a line, which stands about it as `text-anchor` says, whole.
            var end = index + 1
            while (end < runs.size && runs[end].x == null) end++
            val line = runs.subList(index, end)
            val set = line.map { TextLine.make(it.text, DiagramFont.font(it.look.family, it.look.size, it.look.weight, it.look.italic)) }
            val width = set.sumOf { it.width.toDouble() }.toFloat() + line.drop(1).sumOf { it.dx.toDouble() }.toFloat()
            x = (line[0].x ?: x) - when (line[0].look.anchor) {
                "middle" -> width / 2
                "end" -> width
                else -> 0f
            }
            for ((run, letters) in line.zip(set)) {
                x += run.dx
                y = (run.y ?: y) + run.dy
                letters(run.look, letters, x, y + shift(run.look, letters), place)
                x += letters.width
            }
            index = end
        }
    }

    private fun letters(look: Look, letters: TextLine, x: Float, y: Float, place: Matrix33) {
        if (letters.width == 0f) return
        val box = Rect(x, y + letters.ascent, x + letters.width, y + letters.descent)
        val linked = look.target != null
        val fill = if (linked) Paint().apply { color = link } else paint(look.fill, look.fillOpacity, box)
        if (fill != null) {
            canvas.drawTextLine(letters, x, y, fill)
            if (linked || look.underline) canvas.drawRect(Rect.makeXYWH(x, y + look.size / 10, letters.width, look.size / 16), fill)
        }
        if (look.stroke != null && look.strokeWidth > 0f) paint(look.stroke, look.strokeOpacity, box)?.let { canvas.drawTextLine(letters, x, y, it.apply { stroked(look) }) }
        look.target?.let { links += SvgPicture.Link(mapped(place, box), it) }
    }

    /** How far below the given y the letters stand, as Chromium has each `dominant-baseline`. */
    private fun shift(look: Look, letters: TextLine): Float = when (look.baseline) {
        "middle" -> letters.xHeight / 2
        "central" -> (-letters.ascent - letters.descent) / 2
        "hanging" -> -letters.ascent * 0.8f
        "text-before-edge", "before-edge", "text-top" -> -letters.ascent
        "text-after-edge", "after-edge", "ideographic", "text-bottom" -> -letters.descent
        else -> 0f
    }

    private fun collect(element: SvgElement, look: Look, into: ArrayList<Run>) {
        val a = element.attributes
        fun of(key: String) = a[key]?.let { length(it, look.size) }
        // The element's place is its first letters'.
        var first = true
        for (child in element.children) {
            val at = into.size
            if (child is String) into += Run(child.replace('\n', ' '), look, null, null, 0f, 0f)
            else if (child is SvgElement && child.name in SPANS) collect(child, look(child, look).let { if (child.name == "a") it.copy(target = child.attributes["href"]) else it }, into)
            if (first && into.size > at) {
                val run = into[at]
                into[at] = Run(run.text, run.look, run.x ?: of("x"), run.y ?: of("y"), run.dx + (of("dx") ?: 0f), run.dy + (of("dy") ?: 0f))
                first = false
            }
        }
    }

    /** Spaces as SVG has them without `xml:space="preserve"`: runs of them one, none at the ends. */
    private fun tidy(runs: ArrayList<Run>) {
        var spaced = true
        for (index in runs.indices) {
            val run = runs[index]
            val text = buildString {
                for (c in run.text) {
                    val space = c == ' ' || c == '\t' || c == '\n'
                    if (!space) append(c) else if (!spaced) append(' ')
                    spaced = space
                }
            }
            runs[index] = Run(if (index == runs.lastIndex) text.trimEnd(' ') else text, run.look, run.x, run.y, run.dx, run.dy)
        }
    }

    private companion object {
        const val BLACK = 0xFF shl 24
        val UNSHOWN = setOf("defs", "style", "title", "desc", "linearGradient", "animate", "script")
        val SPANS = setOf("tspan", "a")
        val SEPARATORS = Regex("[\\s,]+")
        val SHADOW = Regex("drop-shadow\\(\\s*(-?[\\d.]+)(?:px)?\\s+(-?[\\d.]+)(?:px)?\\s+(-?[\\d.]+)(?:px)?\\s+([^()]+(?:\\([^()]*\\))?)\\s*\\)")
        val TRANSFORM = Regex("(\\w+)\\s*\\(([^)]*)\\)")

        fun numbers(text: String): List<Float> = text.trim().split(SEPARATORS).mapNotNull { it.removeSuffix("px").toFloatOrNull() }

        /** A length in pixels: a number, `px`, `pt`, or `em` and `%` of [size]. */
        fun length(text: String, size: Float): Float? {
            val value = text.trim()
            return when {
                value.endsWith("px") -> value.dropLast(2).toFloatOrNull()
                value.endsWith("rem") -> value.dropLast(3).toFloatOrNull()?.times(16f)
                value.endsWith("em") -> value.dropLast(2).toFloatOrNull()?.times(size)
                value.endsWith("pt") -> value.dropLast(2).toFloatOrNull()?.times(4f / 3f)
                value.endsWith("%") -> value.dropLast(1).toFloatOrNull()?.times(size / 100f)
                else -> value.toFloatOrNull()
            }
        }

        fun share(text: String): Float? = text.trim().let { if (it.endsWith('%')) it.dropLast(1).toFloatOrNull()?.div(100f) else it.toFloatOrNull() }

        fun matrix(text: String): Matrix33 = TRANSFORM.findAll(text).fold(Matrix33.IDENTITY) { whole, match ->
            val n = numbers(match.groupValues[2])
            fun at(index: Int, none: Float = 0f) = n.getOrElse(index) { none }
            whole.makeConcat(
                when (match.groupValues[1]) {
                    "translate" -> Matrix33.makeTranslate(at(0), at(1))
                    "scale" -> Matrix33.makeScale(at(0, 1f), at(1, at(0, 1f)))
                    "rotate" -> {
                        val angle = at(0) * PI / 180
                        val c = cos(angle).toFloat()
                        val s = sin(angle).toFloat()
                        Matrix33.makeTranslate(at(1), at(2)).makeConcat(Matrix33(c, -s, 0f, s, c, 0f, 0f, 0f, 1f)).makeConcat(Matrix33.makeTranslate(-at(1), -at(2)))
                    }
                    "skewX" -> Matrix33(1f, tan(at(0) * PI / 180).toFloat(), 0f, 0f, 1f, 0f, 0f, 0f, 1f)
                    "skewY" -> Matrix33(1f, 0f, 0f, tan(at(0) * PI / 180).toFloat(), 1f, 0f, 0f, 0f, 1f)
                    "matrix" -> Matrix33(at(0), at(2), at(4), at(1), at(3), at(5), 0f, 0f, 1f)
                    else -> Matrix33.IDENTITY
                },
            )
        }

        /** The upright box round [box] as [place] sets it. */
        fun mapped(place: Matrix33, box: Rect): Rect {
            val m = place.mat
            val xs = listOf(box.left to box.top, box.right to box.top, box.left to box.bottom, box.right to box.bottom)
            val points = xs.map { (x, y) -> Point(m[0] * x + m[1] * y + m[2], m[3] * x + m[4] * y + m[5]) }
            return Rect(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
        }
    }
}
