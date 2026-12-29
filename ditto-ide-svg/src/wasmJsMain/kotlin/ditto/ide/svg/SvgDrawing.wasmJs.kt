@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.ide.svg

import androidx.compose.ui.graphics.toComposeImageBitmap
import ditto.ide.Disk
import kotlin.io.encoding.Base64
import kotlin.js.Promise
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.await
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.khronos.webgl.Int8Array
import toolkit.files.FilePath
import toolkit.text.loc
import toolkit.ui.WebBytes

/** The most pixels across or down a drawing, and in all, as the desktop's (svg.rs). */
private const val MOST_ACROSS = 8192f
private const val MOST_PIXELS = (16 shl 20).toFloat()

/**
 * Drawn by the browser, whose own engine has the system's fonts, which a page cannot read for resvg. An SVG drawn as an
 * image runs no script and loads nothing, so the files it names beside it are put in it first.
 */
internal actual suspend fun drawSvg(text: String, directory: String?, width: Float, height: Float, density: Float): SvgDrawing {
    val svg = parsed(text)
    wrong(svg)?.let { return SvgDrawing.Failed(it) }
    if (directory != null) for (i in 0 until pictures(svg)) {
        val named = pictureNamed(svg, i)
        // Another place's (http:, data:) stay as they are.
        if (Regex("^[a-zA-Z][-+.a-zA-Z0-9]*:").containsMatchIn(named)) continue
        val bytes = Disk.bytes(FilePath.of(directory).resolve(named)) ?: continue
        givePicture(svg, i, "data:${kindOf(bytes)};base64,${Base64.encode(bytes)}")
    }
    val ownWidth = ownSize(svg, "width").toFloat()
    val ownHeight = ownSize(svg, "height").toFloat()
    if (!(ownWidth > 0f && ownHeight > 0f)) return SvgDrawing.Failed("The image has no size".loc)
    var scale = 1f
    if (width > 0f) scale = min(scale, width / ownWidth)
    if (height > 0f) scale = min(scale, height / ownHeight)
    scale *= if (density > 0f) density else 1f
    scale = min(scale, min(MOST_ACROSS / max(ownWidth, ownHeight), sqrt(MOST_PIXELS / (ownWidth * ownHeight))))
    val across = max(1, (ownWidth * scale).roundToInt())
    val down = max(1, (ownHeight * scale).roundToInt())
    val pixels = drawn(svg, ownWidth.toDouble(), ownHeight.toDouble(), across, down).await<Int8Array?>()
        ?: return SvgDrawing.Failed("The image could not be drawn".loc)
    val image = Image.makeRaster(ImageInfo(across, down, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL), WebBytes.kotlin(pixels), across * 4)
    return SvgDrawing.Drawn(image.toComposeImageBitmap(), ownWidth, ownHeight)
}

/** The kind of picture [bytes] are, by how they begin. */
private fun kindOf(bytes: ByteArray): String {
    fun starts(vararg with: Int) = with.indices.all { bytes.getOrNull(it) == with[it].toByte() }
    return when {
        starts(0x89, 0x50, 0x4e, 0x47) -> "image/png"
        starts(0xff, 0xd8) -> "image/jpeg"
        starts(0x47, 0x49, 0x46) -> "image/gif"
        starts(0x52, 0x49, 0x46, 0x46) -> "image/webp"
        else -> "image/svg+xml"
    }
}

/** [text] as the browser reads it: its root element, the pictures it names, and what is wrong with it. */
private fun parsed(text: String): JsAny = js(
    """(() => {
        const file = new DOMParser().parseFromString(text, 'image/svg+xml');
        const root = file.documentElement;
        const error = file.querySelector('parsererror');
        const xlink = 'http://www.w3.org/1999/xlink';
        // A browser words it as a page: its heading, what is wrong, and what it shows below.
        const lines = error ? error.textContent.split('\n').map(it => it.trim()).filter(it => it) : [];
        const wrong = error ? (lines.find(it => /line/i.test(it)) ?? lines[0] ?? 'It is not XML').replace(/^This page contains the following errors:\s*/, '').replace(/Below is a rendering.*$/, '')
            : root.localName !== 'svg' ? 'It has no <svg> element' : null;
        const pictures = error ? [] : [...file.querySelectorAll('image')].filter(it => it.getAttribute('href') || it.getAttributeNS(xlink, 'href'));
        return { root, wrong, pictures, xlink };
    })()""",
)

private fun wrong(svg: JsAny): String? = js("svg.wrong")
private fun pictures(svg: JsAny): Int = js("svg.pictures.length")
private fun pictureNamed(svg: JsAny, at: Int): String = js("svg.pictures[at].getAttribute('href') || svg.pictures[at].getAttributeNS(svg.xlink, 'href')")
private fun givePicture(svg: JsAny, at: Int, data: String): Unit = js("{ svg.pictures[at].removeAttributeNS(svg.xlink, 'href'); svg.pictures[at].setAttribute('href', data); }")

/** How wide or high ([side]) the SVG says it is, in CSS pixels: its attribute, a part of its view box where that is a percentage or not there; 100 where it has neither. */
private fun ownSize(svg: JsAny, side: String): Double = js(
    """(() => {
        const box = (svg.root.getAttribute('viewBox') ?? '').trim().split(/[\s,]+/).map(Number);
        const whole = box.length === 4 && box.every(Number.isFinite) ? box[side === 'width' ? 2 : 3] : 100;
        const read = /^\s*([-+]?(?:\d+\.?\d*|\.\d+)(?:e[-+]?\d+)?)\s*(px|pt|pc|mm|cm|in|em|ex|%)?\s*$/i.exec(svg.root.getAttribute(side) ?? '100%');
        if (!read) return whole;
        const unit = (read[2] ?? 'px').toLowerCase();
        return Number(read[1]) * (unit === '%' ? whole / 100 : { px: 1, pt: 4 / 3, pc: 16, mm: 96 / 25.4, cm: 96 / 2.54, in: 96, em: 12, ex: 6 }[unit]);
    })()""",
)

/** The pixels of [svg] drawn [across] by [down], RGBA; null where the browser could not. */
private fun drawn(svg: JsAny, width: Double, height: Double, across: Int, down: Int): Promise<Int8Array?> = js(
    """(async () => {
        if (!svg.root.hasAttribute('viewBox')) svg.root.setAttribute('viewBox', '0 0 ' + width + ' ' + height);
        svg.root.setAttribute('width', across);
        svg.root.setAttribute('height', down);
        const image = new globalThis.Image();
        image.src = 'data:image/svg+xml,' + encodeURIComponent(new XMLSerializer().serializeToString(svg.root));
        try { await image.decode(); } catch { return null; }
        const canvas = document.createElement('canvas');
        canvas.width = across;
        canvas.height = down;
        const context = canvas.getContext('2d', { willReadFrequently: true });
        context.drawImage(image, 0, 0, across, down);
        return new Int8Array(context.getImageData(0, 0, across, down).data.buffer);
    })()""",
)
