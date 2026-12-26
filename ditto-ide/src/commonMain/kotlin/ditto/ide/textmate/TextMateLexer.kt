package ditto.ide.textmate

import androidx.compose.ui.graphics.Color
import ditto.ide.code.LineTokens
import ditto.ide.code.StyledLexer
import ditto.ide.code.TextEffect
import ditto.ide.code.TokenStyle

/**
 * A code editor's lexer reading through a TextMate [grammar], each span carrying VS Code's token attributes, whose
 * colours and font style come from the grammar's registry theme as VS Code's do. Spans in the theme's own foreground
 * and background are left plain. Lines past [maxLineLength] are left uncoloured, as VS Code leaves them. An analysis'
 * semantic tokens are laid over the spans in the styles [semantic] gives them ([over]), as VS Code lays them.
 */
class TextMateLexer(private val grammar: Grammar, private val maxLineLength: Int = 20_000, private val semantic: SemanticTokenStyles? = null) : StyledLexer {
    private val colorMap = grammar.theme.colorMap
    private val defaults = grammar.theme.defaults
    private val styles = HashMap<Int, TokenStyle>()

    // Colours semantic styles bring that the theme's TextMate rules do not use, numbered on from the theme's own.
    private val semanticColours = ArrayList<String>()
    private val colourIds = HashMap<String, Int>().also { ids -> colorMap.forEachIndexed { i, c -> if (c != null && i != 0) ids.getOrPut(c.uppercase()) { i } } }
    private val laid = HashMap<Long, Int>()

    override val start: Any = StateStack.NULL

    // The grammar reads one line at a time, whichever thread asks.
    override val rereadsApart: Boolean get() = true

    override fun line(line: String, state: Any, out: LineTokens): Any {
        if (line.length >= maxLineLength) return state
        val result = grammar.tokenizeLine(line, state as StateStack, TIME_LIMIT)
        val tokens = result.tokens
        var i = 0
        while (i < tokens.size) {
            val start = tokens[i]
            val end = if (i + 2 < tokens.size) tokens[i + 2] else line.length
            out.add(start, end, tokens[i + 1] and CODE_BITS)
            i += 2
        }
        // A line that took too long keeps the state before it, as VS Code does, so the lines after stand.
        return if (result.stoppedEarly) state else result.state
    }

    override fun quiet(code: Int): Boolean = EncodedTokenAttributes.tokenType(code).let { it == StandardTokenType.COMMENT || it == StandardTokenType.STRING }

    override fun string(code: Int): Boolean = EncodedTokenAttributes.tokenType(code) == StandardTokenType.STRING

    /**
     * [code] with the semantic token class [semanticClass]'s style laid over it, as VS Code merges a semantic token's
     * metadata into a TextMate token's: its foreground and each font style it sets replace the span's own.
     */
    override fun over(code: Int, semanticClass: Int): Int {
        val semantic = semantic ?: return code
        val key = (code.toLong() shl 32) or (semanticClass.toLong() and 0xFFFFFFFFL)
        return laid.getOrPut(key) {
            val token = ditto.ide.code.SemanticTokenClasses.byId(semanticClass)
            if (token === ditto.ide.code.SemanticTokenClasses.UNNECESSARY) return@getOrPut (code and 0xFF8000.inv()) or ((colourId(semantic.unnecessary) ?: return@getOrPut code) shl 15)
            val style = semantic.style(token.type, token.modifiers, token.language) ?: return@getOrPut code
            var fontStyle = EncodedTokenAttributes.fontStyle(code)
            fun set(bit: Int, on: Boolean?) { if (on != null) fontStyle = if (on) fontStyle or bit else fontStyle and bit.inv() }
            set(FontStyle.BOLD, style.bold)
            set(FontStyle.ITALIC, style.italic)
            set(FontStyle.UNDERLINE, style.underline)
            set(FontStyle.STRIKETHROUGH, style.strikethrough)
            val foreground = style.foreground?.let(::colourId) ?: EncodedTokenAttributes.foreground(code)
            (code and (0x7800 or 0xFF8000).inv()) or (fontStyle shl 11) or (foreground shl 15)
        }
    }

    // The number of a colour: the theme's, or one of the semantic styles' own after them (as many as the attributes hold).
    private fun colourId(hex: String): Int? {
        val upper = hex.uppercase()
        colourIds[upper]?.let { return it }
        val id = colorMap.size + semanticColours.size
        if (id > MAX_COLOUR) return null
        semanticColours += upper
        colourIds[upper] = id
        return id
    }

    private fun colourAt(id: Int): String? = if (id < colorMap.size) colorMap[id] else semanticColours.getOrNull(id - colorMap.size)

    override fun style(code: Int): TokenStyle = styles.getOrPut(code) {
        val foreground = EncodedTokenAttributes.foreground(code)
        val background = EncodedTokenAttributes.background(code)
        val fontStyle = EncodedTokenAttributes.fontStyle(code)
        TokenStyle(
            foreground = if (foreground == defaults.foregroundId || foreground == 0) null else colorOf(colourAt(foreground)),
            background = if (background == defaults.backgroundId || background == 0) null else colorOf(colorMap[background]),
            bold = fontStyle and FontStyle.BOLD != 0,
            italic = fontStyle and FontStyle.ITALIC != 0,
            effect = when {
                fontStyle and FontStyle.UNDERLINE != 0 -> TextEffect.UNDERLINE
                fontStyle and FontStyle.STRIKETHROUGH != 0 -> TextEffect.STRIKEOUT
                else -> null
            },
        )
    }

    companion object {
        /** The bits of VS Code's token attributes kept: its kind (comment, string), font style and colours. */
        /** How long one line may take, as VS Code gives each line, before it is left as far as it got. */
        const val TIME_LIMIT = 500L

        const val CODE_BITS = 0x300 or 0x7800 or 0xFF8000 or (0xFF shl 24)

        // The highest colour number the attributes' nine foreground bits hold.
        private const val MAX_COLOUR = 0x1FF

        /** A colour as themes write it, `#RGB`, `#RGBA`, `#RRGGBB` or `#RRGGBBAA`. */
        fun colorOf(hex: String?): Color? {
            if (hex == null || !hex.startsWith('#')) return null
            val digits = hex.substring(1)
            val full = when (digits.length) {
                3, 4 -> digits.map { "$it$it" }.joinToString("")
                6, 8 -> digits
                else -> return null
            }
            val value = full.toLongOrNull(16) ?: return null
            return if (full.length == 6) Color(0xFF000000L or value) else Color(((value and 0xFF) shl 24) or (value ushr 8))
        }
    }
}
