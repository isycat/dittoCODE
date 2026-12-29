package ditto.ide.mermaid

import org.jetbrains.skia.Font
import org.jetbrains.skia.FontEdging
import org.jetbrains.skia.FontHinting
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontSlant
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.FontWeight
import org.jetbrains.skia.FontWidth
import org.jetbrains.skia.Typeface

/**
 * The font a diagram's text is set in: the first the system has of GitHub's list for diagrams (`trebuchet ms, verdana,
 * arial, sans-serif`), and the one of the fonts Mermaid knows the letters' widths of that measures as it does.
 */
internal object DiagramFont {
    // Each family, and the font Mermaid measures it as: Liberation Sans and Helvetica have Arial's widths, DejaVu Sans Verdana's.
    private val FAMILIES = listOf(
        "Trebuchet MS" to "Trebuchet MS", "Verdana" to "Verdana", "Arial" to "Arial", "Liberation Sans" to "Arial", "Helvetica" to "Arial", "DejaVu Sans" to "Verdana",
    )

    private val found: Pair<String?, String> by lazy { FAMILIES.firstOrNull { (family, _) -> has(family) } ?: (null to "Verdana") }

    /** What Mermaid is told the font is. */
    val measured: String get() = found.second

    // Only what the drawing thread asks for: a match is a search of every font the system has.
    private val faces = HashMap<Triple<String?, Int, Boolean>, Typeface?>()

    /** [families]' (a CSS list's, null for the diagram's own) first installed one at [size], of a weight and slant. */
    fun font(families: String?, size: Float, weight: Int, italic: Boolean): Font {
        val face = faces.getOrPut(Triple(families, weight, italic)) {
            val named = families?.split(',')?.map { it.trim().trim('"', '\'') }?.firstNotNullOfOrNull { if (it.lowercase() == "monospace" || has(it)) it else null }
            val style = FontStyle(FontWeight(weight), FontWidth.NORMAL, if (italic) FontSlant.ITALIC else FontSlant.UPRIGHT)
            FontMgr.default.matchFamilyStyle(named ?: found.first ?: "sans-serif", style) ?: FontMgr.default.legacyMakeTypeface("", style)
        }
        return Font(face, size).apply {
            isSubpixel = true
            edging = FontEdging.ANTI_ALIAS
            // The picture is drawn at any scale: letters stand where they were measured, not at whole pixels.
            hinting = FontHinting.NONE
            // A family with no bold or italic face of its own, as a browser makes them.
            if (face != null && weight >= 600 && face.fontStyle.weight.value < 600) isEmboldened = true
            if (face != null && italic && face.fontStyle.slant == FontSlant.UPRIGHT) skewX = -0.25f
        }
    }

    private fun has(family: String): Boolean = FontMgr.default.matchFamilyStyle(family, FontStyle.NORMAL)?.familyName.equals(family, ignoreCase = true)
}
