package ditto.ide.code

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

/** Code coloured outside an editor, as its language's lexer colours it: a Markdown code block, a macro's expansion. */
object CodeColours {
    /** [code] coloured line by line by [language]'s lexer in [theme], or plain where none is known or ready. */
    fun of(code: String, language: Language?, theme: CodeTheme): AnnotatedString {
        if (language == null) return AnnotatedString(code)
        CodeThemes.shows(language)
        // Waiting for the theme chosen, code shows plain, as in an editor.
        if (theme === Themes.AWAITED) return AnnotatedString(code)
        val textMate = theme.textMate
        val lexer = (if (textMate != null && textMate.colours(language)) textMate.readyLexer(language) else language.readyLexer()) ?: return AnnotatedString(code)
        val styled = lexer as? StyledLexer
        return buildAnnotatedString {
            var state = lexer.start
            val tokens = LineTokens()
            for ((index, line) in code.split('\n').withIndex()) {
                if (index > 0) append('\n')
                tokens.clear()
                state = runCatching { lexer.line(line, state, tokens) }.getOrDefault(state)
                val spans = tokens.toArray()
                var at = 0
                var i = 0
                while (i < spans.size) {
                    val start = spans[i].coerceIn(at, line.length)
                    val end = spans[i + 1].coerceIn(start, line.length)
                    if (start > at) append(line, at, start)
                    val tokenStyle = styled?.style(spans[i + 2]) ?: theme.style(spans[i + 2])
                    withStyle(spanOf(tokenStyle)) { append(line, start, end) }
                    at = end
                    i += 3
                }
                if (at < line.length) append(line, at, line.length)
            }
        }
    }

    private fun spanOf(style: TokenStyle) = SpanStyle(
        color = style.foreground ?: Color.Unspecified,
        background = style.background ?: Color.Unspecified,
        fontWeight = if (style.bold) FontWeight.Bold else null,
        fontStyle = if (style.italic) FontStyle.Italic else null,
    )
}
