package ditto.ide.code

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlin.concurrent.Volatile
import androidx.compose.ui.graphics.Color
import ditto.ide.textmate.Grammar
import ditto.ide.textmate.Grammars
import ditto.ide.textmate.Registry
import ditto.ide.textmate.TextMateLexer
import ditto.ide.textmate.ReadyGrammars
import ditto.ide.textmate.TextMateWarmup
import ditto.ide.textmate.VsCodeTheme

/**
 * Code coloured as VS Code colours it under [theme]: each language through its TextMate grammar from [grammars], its
 * tokens styled by the theme's rules. One registry serves every document, so each grammar is compiled once.
 */
class TextMateColouring(val theme: VsCodeTheme, val grammars: Grammars) {
    val registry: Registry = grammars.registry(theme.textMateTheme())

    private val lock = SynchronizedObject()

    /** [language]'s grammar, or null where none is known, when the language's own lexer colours it. */
    fun grammar(language: Language): Grammar? = synchronized(lock) { grammars.grammar(registry, language.id) }

    /** The styles the theme gives an analysis' semantic tokens, as VS Code's. */
    val semantic: ditto.ide.textmate.SemanticTokenStyles by lazy { ditto.ide.textmate.SemanticTokenStyles(theme) }

    /** A lexer for [language] under this theme, or null where no grammar is known for it. */
    fun lexer(language: Language): TextMateLexer? = grammar(language)?.let { TextMateLexer(it, semantic = semantic) }

    /** Whether [language] is coloured through its grammar under this theme. */
    fun colours(language: Language): Boolean = grammars.scopeOf(language.id) != null

    private val warmed = ReadyGrammars { id -> synchronized(lock) { grammars.grammar(registry, id) } }

    /**
     * [language]'s lexer under this theme once [TextMateWarmup] has made it ready; null until then, while it is. Where
     * its grammar would not read, the language's own lexer colours it instead.
     */
    fun readyLexer(language: Language): Lexer? = if (warmed.ready(language.id)) lexer(language) ?: language.readyLexer() else null
}

/** How a line drawn along or around text looks, as JetBrains schemes say it (`EFFECT_TYPE`). */
enum class TextEffect { BOX, UNDERLINE, WAVE, STRIKEOUT, BOLD_UNDERLINE, BOLD_DOTTED, ROUNDED_BOX }

/**
 * How one kind of text looks: its colour and background, bold or italic, and a line along or around it. A colour left
 * null leaves the text its plain colour, or no background.
 */
data class TokenStyle(
    val foreground: Color? = null,
    val background: Color? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val effect: TextEffect? = null,
    val effectColor: Color? = null,
    /** A second line, in another slot than [effect]'s, where styles painted over each other give one in each. */
    val extraEffect: TextEffect? = null,
    val extraEffectColor: Color? = null,
    /** The colour of the mark on the scrollbar for text so styled (JetBrains' `ERROR_STRIPE_COLOR`). */
    val stripe: Color? = null,
) {
    /** The lines drawn, each with its colour: one for each slot (underline, frame, strikeout) at most. */
    val effects: List<Pair<TextEffect, Color?>>
        get() = listOfNotNull(effect?.let { it to effectColor }, extraEffect?.let { it to extraEffectColor })

    companion object {
        val PLAIN = TokenStyle()
    }
}

/** Which of IntelliJ's effect slots a line goes in (`TextAttributesEffectsBuilder.EffectSlot`): one line per slot. */
internal fun TextEffect.slot(): Int = when (this) {
    TextEffect.BOX, TextEffect.ROUNDED_BOX -> 0
    TextEffect.UNDERLINE, TextEffect.WAVE, TextEffect.BOLD_UNDERLINE, TextEffect.BOLD_DOTTED -> 1
    TextEffect.STRIKEOUT -> 2
}

/**
 * The code editor's own colours around the text: its background and plain text, the caret and its line, selections,
 * line numbers, guides, matched brackets, found text and what slangc and compilers say.
 */
data class EditorPalette(
    val background: Color,
    val foreground: Color,
    val caret: Color,
    val caretRow: Color,
    /** A line drawn round the caret's line, as VS Code draws one where its theme gives the line no background. */
    val caretRowBorder: Color? = null,
    val selection: Color,
    val selectionForeground: Color? = null,
    val lineNumber: Color,
    val lineNumberCaret: Color,
    val gutter: Color = background,
    val indentGuide: Color,
    val indentGuideActive: Color = indentGuide,
    val whitespace: Color = indentGuide,
    val matchedBracket: Color,
    val matchedBracketBorder: Color? = null,
    /** The find bar's matches' background, and the current one's, where a theme does not colour them by keys (VS Code's). */
    val searchMatch: Color,
    val searchMatchCurrent: Color = searchMatch,
    /** A line round each match, and round the current one: VS Code's find match borders; IntelliJ's caret-coloured box. */
    val searchMatchBorder: Color? = null,
    val searchMatchCurrentBorder: Color? = null,
    /**
     * The scrollbar's thumb ([ScrollLane]), under the pointer, and held: a VS Code theme's `scrollbarSlider` colours, VS
     * Code's dark defaults here.
     */
    val scrollThumb: Color = ScrollLane.DARK_THUMB,
    val scrollThumbHover: Color = ScrollLane.DARK_THUMB_HOVER,
    val scrollThumbActive: Color = ScrollLane.DARK_THUMB_ACTIVE,
    /** The find bar's matches' ticks on the scrollbar: VS Code's `editorOverviewRuler.findMatchForeground` (its default here). */
    val searchMatchStripe: Color = Color(0x7ED18616),
    val wordHighlight: Color,
    val error: Color,
    val warning: Color,
    /** A collapsed fold's placeholder: its text, its background and the line round it. */
    val foldedForeground: Color = lineNumber,
    val foldedBackground: Color? = null,
    val foldedBorder: Color? = null,
    val rightMargin: Color = indentGuide,
)

/** The font code is drawn in: its family (the first of [families] installed), its size in points and its line spacing. */
data class CodeFont(
    val families: List<String>,
    val size: Float,
    /** The line's height over the font's size, or, from VS Code, a height in pixels where [lineHeightPixels]. */
    val lineSpacing: Float,
    val lineHeightPixels: Boolean = false,
    val ligatures: Boolean = false,
)

/**
 * How code looks: the editor's [palette] and, for each kind of text ([HighlightKey]), its style, found exactly as
 * JetBrains IDEs find theirs (IntelliJ IDEA 2025.3's `EditorColorsSchemeImpl` and `DefaultColorsScheme`, read from its
 * classes), so an imported scheme colours each kind of text as the IDE does:
 *
 * - A theme with no [parent], as Darcula or the IDE's own, gives a key its own style, else the first style along its
 *   fallbacks (each the key's own, a mark to inherit standing for nothing unless the chain ends there).
 * - A theme built on a [parent], as a person's scheme built on Darcula, looks first for a style given directly, its
 *   own or else its parent's, so a style Darcula gives `KOTLIN_KEYWORD` beats one the scheme gives only
 *   `DEFAULT_KEYWORD`; then along the key's fallbacks, again its own or its parent's; then asks its parent.
 *
 * A style that is null in [styles] is a mark to inherit (a scheme's "Inherit values from" box): it stands for nothing,
 * and the key's fallback is looked to instead.
 */
class CodeTheme(
    val name: String,
    val dark: Boolean,
    val palette: EditorPalette,
    styles: Map<String, TokenStyle?>,
    val parent: CodeTheme? = null,
    val font: CodeFont? = null,
    /** Where it came from, as `JetBrains scheme isycat`, said where themes are chosen. */
    val source: String = "ditto",
    /** What an importer keeps of the theme beyond its styles, as a JetBrains scheme's editor colours. */
    val extras: Map<String, Any?> = emptyMap(),
    /**
     * For a VS Code theme, how its code is coloured: through TextMate grammars, as VS Code colours it, in place of the
     * languages' own lexers and this theme's styles.
     */
    val textMate: TextMateColouring? = null,
) {
    private val defined: Map<String, TokenStyle?> = styles

    /** Each key's style, by its id, worked out as it is first asked for. */
    @Volatile
    private var resolved = arrayOfNulls<TokenStyle>(0)

    /** How text of [key] looks. */
    fun style(key: HighlightKey): TokenStyle {
        val cache = resolved
        cache.getOrNull(key.id)?.let { return it }
        val style = key.layers?.map(::style)?.reduce(if (key.stacked) ::stack else ::layer) ?: attributes(key)?.style ?: TokenStyle.PLAIN
        val grown = if (key.id < cache.size) cache else cache.copyOf(maxOf(HighlightKey.count, key.id + 1))
        grown[key.id] = style
        resolved = grown
        return style
    }

    /** How text of the key [id] looks. */
    fun style(id: Int): TokenStyle = style(HighlightKey.byId(id))

    /**
     * The background text of the key [id] keeps on the caret's line, as IntelliJ paints that line (IterationState): its
     * colour lies over what the lexer gave (a key alone, or the first of stacked keys) and under what analysis or an
     * annotator marked over it (the rest), so only a mark's background shows there; null for none.
     */
    fun backgroundOnCaretRow(id: Int): Color? {
        if (id < 0) return null
        val key = HighlightKey.byId(id)
        val marks = key.layers?.takeIf { key.stacked }?.drop(1)?.takeIf { it.isNotEmpty() } ?: return null
        return marks.map(::style).reduce(::stack).background
    }

    /** This theme drawn on [background]: its code area and gutter, its plain text's own background too. */
    fun onBackground(background: Color): CodeTheme = CodeTheme(
        name, dark, palette.copy(background = background, gutter = background),
        defined + (DefaultKeys.TEXT.name to style(DefaultKeys.TEXT).copy(background = background)),
        parent, font, source, extras, textMate,
    )

    /** What this theme alone writes for [key]: a style, a mark to inherit, or nothing. */
    fun own(key: HighlightKey): Entry? = if (key.name in defined) Entry(defined[key.name]) else null

    /** A style a theme writes for a key, or, where [style] is null, its mark to inherit from the key's fallback. */
    class Entry(val style: TokenStyle?) {
        val inherits: Boolean get() = style == null
    }

    /**
     * [above] laid over [under], as JetBrains merges attributes (`TextAttributes.merge`): its colours where it has
     * them, both font styles, its line where it draws one.
     */
    private fun layer(under: TokenStyle, above: TokenStyle): TokenStyle = TokenStyle(
        foreground = above.foreground ?: under.foreground,
        background = above.background ?: under.background,
        bold = above.bold || under.bold,
        italic = above.italic || under.italic,
        effect = above.effect ?: under.effect,
        effectColor = if (above.effect != null) above.effectColor else under.effectColor,
        stripe = above.stripe ?: under.stripe,
    )

    /**
     * [above] painted over [under] (IntelliJ's IterationState): each attribute from the topmost that sets it; font style
     * likewise; and a line in each slot (frame, underline, strikeout) from the topmost that draws one there, so an error's
     * wave and a warning's box both show (`TextAttributesEffectsBuilder.slipUnder`).
     */
    private fun stack(under: TokenStyle, above: TokenStyle): TokenStyle {
        val aboveFont = above.bold || above.italic
        val bySlot = arrayOfNulls<Pair<TextEffect, Color?>>(3)
        for ((effect, colour) in above.effects + under.effects) if (bySlot[effect.slot()] == null) bySlot[effect.slot()] = effect to colour
        val lines = bySlot.filterNotNull()
        return TokenStyle(
            foreground = above.foreground ?: under.foreground,
            background = above.background ?: under.background,
            bold = if (aboveFont) above.bold else under.bold,
            italic = if (aboveFont) above.italic else under.italic,
            effect = lines.getOrNull(0)?.first,
            effectColor = lines.getOrNull(0)?.second,
            extraEffect = lines.getOrNull(1)?.first,
            extraEffectColor = lines.getOrNull(1)?.second,
            stripe = above.stripe ?: under.stripe,
        )
    }

    private fun attributes(key: HighlightKey): Entry? {
        val parent = parent ?: return baseAttributes(key)
        val direct = directly(key)
        if (direct != null && !direct.inherits) return direct
        key.fallback?.let { fallback -> fallbackAttributes(fallback)?.let { return it } }
        return parent.attributes(key)
    }

    /** A theme with no parent: its own style for [key], else the first along its fallbacks. */
    private fun baseAttributes(key: HighlightKey): Entry? {
        own(key)?.let { return it }
        val fallback = key.fallback ?: return null
        return fallbackAttributes(fallback)?.takeUnless { it.inherits }
    }

    /** The style written directly for [key], here or in the themes this builds on. */
    private fun directly(key: HighlightKey): Entry? = own(key) ?: parent?.directly(key)

    private fun fallbackAttributes(from: HighlightKey): Entry? {
        var key = from
        while (true) {
            val found = directly(key)
            val next = key.fallback
            if (found != null && (!found.inherits || next == null)) return found
            key = next ?: return null
        }
    }

    override fun toString(): String = name
}
