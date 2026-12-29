package ditto.ide.mermaid

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import ditto.ide.code.CodeTheme
import ditto.ide.code.DefaultKeys
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** The colours a diagram is drawn in, all of the code theme it is shown in ([of]). */
internal data class DiagramLook(val dark: Boolean, val background: Int, val foreground: Int, val accents: List<Int>, val error: Int) {
    /** A link's colour. */
    val link: Int get() = accents[1]

    /** As `draw.mjs` reads it. */
    val told: JsonObject by lazy {
        buildJsonObject {
            put("dark", dark)
            put("background", css(background))
            put("foreground", css(foreground))
            putJsonArray("accents") { for (accent in accents) add(css(accent)) }
            put("error", css(error))
        }
    }

    companion object {
        /** What tells a diagram's parts apart: what a theme colours most unlike each other. */
        private val ACCENTS = with(DefaultKeys) { listOf(KEYWORD, FUNCTION_DECLARATION, STRING, NUMBER, CLASS_NAME, INSTANCE_FIELD, CONSTANT, METADATA) }

        fun of(theme: CodeTheme): DiagramLook {
            val palette = theme.palette
            fun solid(colour: Color): Int = colour.compositeOver(palette.background).toArgb()
            // A theme may give two of them one colour, or leave them the text's: its other colours make up what is missing.
            val own = ACCENTS.mapNotNull { theme.style(it).foreground }.map(::solid).distinct() - solid(palette.foreground)
            val all = (own + listOf(palette.warning, palette.error, palette.lineNumberCaret, palette.foreground).map(::solid)).distinct()
            val accents = List(maxOf(own.size, LEAST)) { all[it % all.size] }
            return DiagramLook(theme.dark, solid(palette.background), solid(palette.foreground), accents, solid(palette.error))
        }

        /** As many as `draw.mjs` names one by one. */
        private const val LEAST = 4

        private fun css(colour: Int): String = "#" + (colour and 0xFFFFFF).toString(16).padStart(6, '0')
    }
}
