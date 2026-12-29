package ditto.ide.code

import androidx.compose.ui.graphics.Color

/** The themes the IDE brings itself. */
object Themes {
    /**
     * The IDE's own dark theme: the editor's panels around code, its caret, selection and brackets in canonical ditto
     * lavender (its interface's accent), the code coloured as the shader editor first coloured Slang, keywords lilac,
     * types teal, numbers apricot, strings green, comments grey and slanted.
     */
    val DITTO_DARK: CodeTheme = run {
        val keyword = TokenStyle(Color(0xFFC59BFF))
        val type = TokenStyle(Color(0xFF6FD0C5))
        val comment = TokenStyle(Color(0xFF7D8494), italic = true)
        CodeTheme(
            name = "ditto Dark",
            dark = true,
            palette = EditorPalette(
                // The window's own ground (the ditto design standard's `surface`), which code in any theme stands on.
                background = Color(0xFF111118),
                foreground = Color(0xFFE4E6EC),
                caret = Color(0xFFBCB1F1),
                caretRow = Color(0x732A2C35),
                selection = Color(0xFF37364B),
                lineNumber = Color(0xFF5A5E6A),
                lineNumberCaret = Color(0xFFA3A7B3),
                indentGuide = Color(0xFF22242B),
                indentGuideActive = Color(0xFF3A3D48),
                matchedBracket = Color(0xFF37364B),
                matchedBracketBorder = Color(0xFFBCB1F1),
                searchMatch = Color(0x664F6B2E),
                searchMatchCurrent = Color(0xAA6B8E3A),
                wordHighlight = Color(0xFF26233A),
                error = Color(0xFFEF5B5B),
                warning = Color(0xFFF2B53D),
            ),
            styles = mapOf(
                DefaultKeys.TEXT.name to TokenStyle(Color(0xFFE4E6EC)),
                DefaultKeys.KEYWORD.name to keyword,
                DefaultKeys.NUMBER.name to TokenStyle(Color(0xFFF2B07A)),
                DefaultKeys.STRING.name to TokenStyle(Color(0xFFA8D88A)),
                DefaultKeys.VALID_STRING_ESCAPE.name to TokenStyle(Color(0xFFE88AC0)),
                DefaultKeys.LINE_COMMENT.name to comment,
                DefaultKeys.BLOCK_COMMENT.name to comment,
                DefaultKeys.DOC_COMMENT.name to comment,
                DefaultKeys.DOC_COMMENT_TAG.name to TokenStyle(Color(0xFF9AA2B5), italic = true, bold = true),
                DefaultKeys.METADATA.name to TokenStyle(Color(0xFFE8C46A)),
                DefaultKeys.CLASS_NAME.name to type,
                DefaultKeys.CLASS_REFERENCE.name to type,
                DefaultKeys.INTERFACE_NAME.name to type,
                DefaultKeys.FUNCTION_DECLARATION.name to TokenStyle(Color(0xFF8AB4FF)),
                DefaultKeys.FUNCTION_CALL.name to TokenStyle(Color(0xFFB9CCF2)),
                DefaultKeys.INSTANCE_FIELD.name to TokenStyle(Color(0xFFE8C46A)),
                DefaultKeys.STATIC_FIELD.name to TokenStyle(Color(0xFFE8C46A), italic = true),
                DefaultKeys.CONSTANT.name to TokenStyle(Color(0xFFF2B07A), italic = true),
                DefaultKeys.PARAMETER.name to TokenStyle(Color(0xFFD4C8F0)),
                DefaultKeys.LABEL.name to TokenStyle(Color(0xFFE88AC0)),
                DefaultKeys.MARKUP_TAG.name to keyword,
                DefaultKeys.MARKUP_ATTRIBUTE.name to TokenStyle(Color(0xFFE8C46A)),
                // What a Ctrl+click goes from, while Ctrl is held over it: in the accent's blue, underlined, as JetBrains shows it.
                ditto.ide.code.languages.Links.CTRL_CLICKABLE.name to TokenStyle(Color(0xFF8AB4FF), effect = TextEffect.UNDERLINE, effectColor = Color(0xFF8AB4FF)),
                DefaultKeys.BAD_CHARACTER.name to TokenStyle(effect = TextEffect.WAVE, effectColor = Color(0xFFEF5B5B)),
                ditto.ide.code.kotlin.unusedImport.name to TokenStyle(Color(0xFF7D8494)),
                // Slang's own kinds, by name, as a theme names any language's.
                "SLANG_BUILTIN_TYPE" to type,
                "SLANG_PREPROCESSOR" to TokenStyle(Color(0xFFE88AC0)),
            ),
        )
    }

    /** The theme code shows in while the one chosen is being read: ditto Dark's surfaces, its text plain ([CodeEditor.colourFor]). */
    val AWAITED: CodeTheme = CodeTheme("", dark = true, DITTO_DARK.palette, mapOf(DefaultKeys.TEXT.name to DITTO_DARK.style(DefaultKeys.TEXT)))

    /** Every theme the IDE brings, its own first. */
    val builtIn: List<CodeTheme> = listOf(DITTO_DARK)
}
