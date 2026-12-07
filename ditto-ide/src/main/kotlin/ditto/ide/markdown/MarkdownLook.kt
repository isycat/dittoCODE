package ditto.ide.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.SystemFont
import ditto.ide.code.CodeTheme
import ditto.ide.code.DefaultKeys

/**
 * How rendered Markdown looks in a code theme, as VS Code's Markdown preview draws it (its markdown.css over the
 * webview's own styles, version 1.144): the theme's editor colours and those VS Code's colour registry gives the
 * preview where the theme says nothing; Segoe UI at 14 px on lines of 1.6; code in the theme's own font at the text's
 * size, on lines of 1.357. Lengths are in CSS pixels, drawn as density-independent pixels.
 */
class MarkdownLook(
    val dark: Boolean,
    val background: Color,
    val foreground: Color,
    val link: Color,
    val inlineCode: Color,
    val inlineCodeBackground: Color,
    val quoteBackground: Color,
    val quoteBorder: Color,
    val codeBlockBackground: Color,
    val codeBlockBorder: Color?,
    /** The lines under the first two headings, between table rows and of a thematic break. */
    val rule: Color,
    /** The line under a table's head. */
    val headRule: Color,
    val keyBackground: Color,
    val keyForeground: Color,
    val keyBorder: Color,
    val body: FontFamily,
    val code: FontFamily,
    /** A key's font: the browser's monospace, as the preview leaves `kbd` to it. */
    val key: FontFamily,
    /** The code font's family, as the system knows it, for its metrics. */
    val codeFamilyName: String,
) {
    /** The text font's family, as the system knows it. */
    val bodyFamilyName = "Segoe UI"

    val fontSize = 14f
    val lineHeight = CssText.unit(14f * 1.6f)
    val codeLineHeight = CssText.unit(14f * 1.357f)

    companion object {
        /** The look of Markdown in [theme]: a VS Code theme's own colours, a JetBrains scheme's or moonshine's editor colours. */
        fun of(theme: CodeTheme): MarkdownLook {
            val vscode = theme.textMate?.theme
            val dark = theme.dark
            fun colour(id: String): Color? = vscode?.colors?.get(id)?.let(::parse)
            fun registry(id: String): Color = parse(if (dark) DARK_DEFAULTS.getValue(id) else LIGHT_DEFAULTS.getValue(id))
            // The palette's: a VS Code theme's editor.background, or moonshine's where the theme's own is not used.
            val background = theme.palette.background
            val foreground = colour("editor.foreground") ?: theme.style(DefaultKeys.TEXT).foreground ?: theme.palette.foreground
            val codeFamilies = theme.font?.families.orEmpty().ifEmpty { listOf("Consolas", "Courier New") }
            return MarkdownLook(
                dark = dark,
                background = background,
                foreground = foreground,
                link = colour("textLink.foreground") ?: registry("textLink.foreground"),
                inlineCode = colour("textPreformat.foreground") ?: registry("textPreformat.foreground"),
                inlineCodeBackground = colour("textPreformat.background") ?: registry("textPreformat.background"),
                quoteBackground = colour("textBlockQuote.background") ?: registry("textBlockQuote.background"),
                quoteBorder = colour("textBlockQuote.border") ?: registry("textBlockQuote.border"),
                codeBlockBackground = colour("textCodeBlock.background") ?: registry("textCodeBlock.background"),
                codeBlockBorder = colour("widget.border"),
                rule = if (dark) Color(1f, 1f, 1f, 0.18f) else Color(0f, 0f, 0f, 0.18f),
                headRule = if (dark) Color(1f, 1f, 1f, 0.69f) else Color(0f, 0f, 0f, 0.69f),
                keyBackground = colour("keybindingLabel.background") ?: if (dark) Color(128, 128, 128, (0.17f * 255).toInt()) else Color(221, 221, 221, (0.4f * 255).toInt()),
                keyForeground = colour("keybindingLabel.foreground") ?: if (dark) Color(0xFFCCCCCC) else Color(0xFF555555),
                keyBorder = colour("keybindingLabel.border") ?: if (dark) Color(51, 51, 51, (0.6f * 255).toInt()) else Color(204, 204, 204, (0.4f * 255).toInt()),
                body = family(listOf("Segoe UI", "Segoe WPC")),
                code = family(codeFamilies),
                key = family(listOf("Consolas")),
                codeFamilyName = codeFamilies.first(),
            )
        }

        /** The first of [names] as a family with its regular, semibold and bold faces, upright and italic. */
        @OptIn(ExperimentalTextApi::class)
        private fun family(names: List<String>): FontFamily {
            val name = names.first()
            val weights = listOf(FontWeight.Normal, FontWeight.SemiBold, FontWeight.Bold)
            return FontFamily(weights.flatMap { listOf(SystemFont(name, it, FontStyle.Normal), SystemFont(name, it, FontStyle.Italic)) })
        }

        /** A CSS colour as themes write it: `#RGB`, `#RGBA`, `#RRGGBB` or `#RRGGBBAA`. */
        fun parse(hex: String): Color {
            val h = hex.removePrefix("#")
            val full = when (h.length) {
                3, 4 -> h.map { "$it$it" }.joinToString("")
                else -> h
            }
            val rgb = full.substring(0, 6).toLong(16)
            val alpha = if (full.length >= 8) full.substring(6, 8).toInt(16) else 255
            return Color(((rgb shr 16) and 0xFF).toInt(), ((rgb shr 8) and 0xFF).toInt(), (rgb and 0xFF).toInt(), alpha)
        }

        // VS Code's colour registry: what the preview's colours are where a theme gives none.
        private val DARK_DEFAULTS = mapOf(
            "textLink.foreground" to "#3794FF",
            "textPreformat.foreground" to "#D7BA7D",
            "textPreformat.background" to "#FFFFFF1A",
            "textBlockQuote.background" to "#222222",
            "textBlockQuote.border" to "#007ACC80",
            "textCodeBlock.background" to "#0A0A0A66",
        )
        private val LIGHT_DEFAULTS = mapOf(
            "textLink.foreground" to "#006AB1",
            "textPreformat.foreground" to "#A31515",
            "textPreformat.background" to "#0000001A",
            "textBlockQuote.background" to "#F2F2F2",
            "textBlockQuote.border" to "#007ACC80",
            "textCodeBlock.background" to "#DCDCDC66",
        )
    }
}
