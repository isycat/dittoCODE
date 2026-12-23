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
 * How rendered Markdown looks in a code theme: set as GitHub sets it (github-markdown-css 5.9, GitHub's own
 * `markdown-body`), in the theme's editor colours and those VS Code's colour registry gives where the theme says
 * nothing. Text in GitHub's fonts at 16 px on lines of 1.5; code in the theme's own font (GitHub's where the system has
 * none of the theme's) at 85% of that, on lines of 1.45 in a block; keys at 11 px. Lengths are in CSS pixels, drawn as
 * density-independent pixels.
 */
class MarkdownLook(
    val dark: Boolean,
    val background: Color,
    val foreground: Color,
    val link: Color,
    val inlineCode: Color,
    val inlineCodeBackground: Color,
    val quoteBorder: Color,
    val codeBlockBackground: Color,
    val codeBlockBorder: Color?,
    /** The lines under the first two headings, between table rows and of a thematic break. */
    val rule: Color,
    val keyBackground: Color,
    val keyForeground: Color,
    val keyBorder: Color,
    val body: FontFamily,
    val code: FontFamily,
    /** A key's font: GitHub's monospace. */
    val key: FontFamily,
    /** The text font's family, as the system knows it, for its metrics. */
    val bodyFamilyName: String,
    /** The code font's family, as the system knows it, for its metrics. */
    val codeFamilyName: String,
    /** The key font's family, as the system knows it, for its metrics. */
    val keyFamilyName: String,
    /** Quieter marks: a code block's copy button. */
    val muted: Color = foreground.copy(alpha = 0.6f),
    /** Behind a button under the pointer. */
    val hover: Color = muted.copy(alpha = 0.2f),
    /** A done mark: the copy button once it copied. */
    val success: Color = if (dark) Color(0xFF3FB950) else Color(0xFF1A7F37),
    /** The text's size; what is sized in ems follows it. */
    val fontSize: Float = 16f,
    /** Each alert's colours, the kinds in order. */
    private val alerts: List<AlertColours> = AlertKind.entries.map { if (dark) it.dark else it.light },
) {
    internal fun alert(kind: AlertKind): AlertColours = alerts[kind.ordinal]

    val lineHeight = CssText.unit(fontSize * 1.5f)

    /** Code, inline and in blocks: 85% of the text. */
    val codeFontSize = fontSize * 0.85f

    /** A code block's lines. */
    val codeLineHeight = CssText.unit(codeFontSize * 1.45f)

    val keyFontSize = 11f

    /** Each font's family as the system knows it, for its metrics. */
    val families: Map<FontFamily, String> = mapOf(body to bodyFamilyName, code to codeFamilyName, key to keyFamilyName)

    /** This look with text [size] pixels tall, as a block whose font size differs (GitHub's footnotes) is set. */
    fun sized(size: Float): MarkdownLook = MarkdownLook(
        dark, background, foreground, link, inlineCode, inlineCodeBackground, quoteBorder, codeBlockBackground,
        codeBlockBorder, rule, keyBackground, keyForeground, keyBorder, body, code, key, bodyFamilyName, codeFamilyName,
        keyFamilyName, muted, hover, success, size, alerts,
    )

    companion object {
        /** The look of Markdown in [theme]: a VS Code theme's own colours, a JetBrains scheme's or the IDE's editor colours. */
        fun of(theme: CodeTheme): MarkdownLook {
            val vscode = theme.textMate?.theme
            val dark = theme.dark
            fun colour(id: String): Color? = vscode?.colors?.get(id)?.let(::parse)
            fun registry(id: String): Color = parse(if (dark) DARK_DEFAULTS.getValue(id) else LIGHT_DEFAULTS.getValue(id))
            // The palette's: a VS Code theme's editor.background, or the IDE's where the theme's own is not used.
            val background = theme.palette.background
            val foreground = colour("editor.foreground") ?: theme.style(DefaultKeys.TEXT).foreground ?: theme.palette.foreground
            val bodyName = CssText.installed(BODY_FAMILIES) ?: CssText.generic(SANS_SERIF)
            val keyName = CssText.installed(MONO_FAMILIES) ?: CssText.monospace()
            val codeName = CssText.installed(theme.font?.families.orEmpty().filter { it !in GENERIC }) ?: keyName
            return MarkdownLook(
                dark = dark,
                background = background,
                foreground = foreground,
                link = colour("textLink.foreground") ?: registry("textLink.foreground"),
                // Code's surfaces are the text's own colour, thinned over the background, as the program's own surfaces
                // are: a theme's greys for them are made for its own window, and stand out of this one.
                inlineCode = foreground,
                inlineCodeBackground = foreground.copy(alpha = CHIP),
                quoteBorder = colour("textBlockQuote.border") ?: registry("textBlockQuote.border"),
                codeBlockBackground = foreground.copy(alpha = SURFACE),
                codeBlockBorder = colour("widget.border"),
                rule = if (dark) Color(1f, 1f, 1f, 0.18f) else Color(0f, 0f, 0f, 0.18f),
                keyBackground = colour("keybindingLabel.background") ?: if (dark) Color(128, 128, 128, (0.17f * 255).toInt()) else Color(221, 221, 221, (0.4f * 255).toInt()),
                keyForeground = colour("keybindingLabel.foreground") ?: if (dark) Color(0xFFCCCCCC) else Color(0xFF555555),
                keyBorder = colour("keybindingLabel.border") ?: if (dark) Color(51, 51, 51, (0.6f * 255).toInt()) else Color(204, 204, 204, (0.4f * 255).toInt()),
                body = family(bodyName),
                code = family(codeName),
                key = family(keyName),
                bodyFamilyName = bodyName,
                codeFamilyName = codeName,
                keyFamilyName = keyName,
                muted = colour("descriptionForeground") ?: foreground.copy(alpha = 0.6f),
                hover = colour("toolbar.hoverBackground") ?: (colour("descriptionForeground") ?: foreground).copy(alpha = 0.2f),
                success = colour("testing.iconPassed") ?: if (dark) Color(0xFF3FB950) else Color(0xFF1A7F37),
                // The theme's one colour for both, as VS Code draws an alert; GitHub's own two where it has none.
                alerts = AlertKind.entries.map { kind ->
                    kind.colours.firstNotNullOfOrNull(::colour)?.let { AlertColours(it, it) } ?: if (dark) kind.dark else kind.light
                },
            )
        }

        /** How much of the text's colour a code block and a table's striped rows hold, and inline code's box. */
        private const val SURFACE = 0.05f
        private const val CHIP = 0.1f

        /** The browser's own fonts, where none of a list is on the system. */
        private const val SANS_SERIF = "sans-serif"
        private const val MONOSPACE = "monospace"
        private val GENERIC = setOf(SANS_SERIF, MONOSPACE, "serif")

        /** GitHub's text fonts, the system's own first (`-apple-system, BlinkMacSystemFont` name San Francisco). */
        private val BODY_FAMILIES = listOf(".AppleSystemUIFont", "Segoe UI", "Noto Sans", "Helvetica", "Arial")

        /** GitHub's code fonts (`ui-monospace, SFMono-Regular, SF Mono, Menlo, Consolas, Liberation Mono`), and Courier New, which
         * every Windows has, before the system's `monospace`, which Windows does not name. */
        private val MONO_FAMILIES = listOf("SF Mono", "SFMono-Regular", "Menlo", "Consolas", "Liberation Mono", "Courier New")

        /** [name] as a family with its regular, semibold and bold faces, upright and italic, and its medium one upright (an alert's title). */
        @OptIn(ExperimentalTextApi::class)
        private fun family(name: String): FontFamily {
            if (CssText.installed(listOf(name)) == null) carried(name)?.let { return it }
            val weights = listOf(FontWeight.Normal, FontWeight.SemiBold, FontWeight.Bold)
            return FontFamily(weights.flatMap { listOf(SystemFont(name, it, FontStyle.Normal), SystemFont(name, it, FontStyle.Italic)) } + SystemFont(name, FontWeight.Medium, FontStyle.Normal))
        }

        /** [name] as a family of the faces the IDE carries for it, where the system has no such family; null where it carries none. */
        private fun carried(name: String): FontFamily? {
            if (ditto.ide.code.BundledFonts.bytes(name, bold = false, italic = false) == null) return null
            val fonts = listOf(FontWeight.Normal to false, FontWeight.Medium to false, FontWeight.SemiBold to true, FontWeight.Bold to true).flatMap { (weight, bold) ->
                listOf(FontStyle.Normal, FontStyle.Italic).mapNotNull { style ->
                    val italic = style == FontStyle.Italic
                    ditto.ide.code.BundledFonts.bytes(name, bold, italic)?.let { bytes ->
                        androidx.compose.ui.text.platform.Font("$name ${weight.weight} $italic", bytes, weight, style)
                    }
                }
            }
            return FontFamily(fonts)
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
            "textBlockQuote.border" to "#007ACC80",
        )
        private val LIGHT_DEFAULTS = mapOf(
            "textLink.foreground" to "#006AB1",
            "textBlockQuote.border" to "#007ACC80",
        )
    }
}
