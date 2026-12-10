package ditto.ide.textmate

import androidx.compose.ui.graphics.Color
import ditto.ide.code.LineTokens
import ditto.ide.code.StyledLexer
import ditto.ide.code.TextEffect
import ditto.ide.code.TokenStyle

/**
 * A code editor's lexer reading through a TextMate [grammar], each span carrying VS Code's token attributes, whose
 * colours and font style come from the grammar's registry theme as VS Code's do. Spans in the theme's own foreground
 * and background are left plain. Lines past [maxLineLength] are left uncoloured, as VS Code leaves them.
 */
class TextMateLexer(private val grammar: Grammar, private val maxLineLength: Int = 20_000) : StyledLexer {
    private val colorMap = grammar.theme.colorMap
    private val defaults = grammar.theme.defaults
    private val styles = HashMap<Int, TokenStyle>()

    override val start: Any = StateStack.NULL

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

    override fun style(code: Int): TokenStyle = styles.getOrPut(code) {
        val foreground = EncodedTokenAttributes.foreground(code)
        val background = EncodedTokenAttributes.background(code)
        val fontStyle = EncodedTokenAttributes.fontStyle(code)
        TokenStyle(
            foreground = if (foreground == defaults.foregroundId || foreground == 0) null else colorOf(colorMap[foreground]),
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
