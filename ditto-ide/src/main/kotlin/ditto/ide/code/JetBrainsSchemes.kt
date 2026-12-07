package ditto.ide.code

import androidx.compose.ui.graphics.Color
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.nio.file.Path
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * JetBrains colour schemes (`.icls`, as IntelliJ IDEA and Rider keep them and export them), read as those IDEs read
 * them (IntelliJ IDEA 2025.3's `AbstractColorsScheme`): each kind of text's attributes (colour, background, bold and
 * italic, and a line drawn along or round it in its own colour), and the editor's colours. A scheme built on Darcula
 * or the light Default finds what it leaves out there; moonshine carries both, as IntelliJ IDEA 2025.3 ships them
 * (from intellij-community, Apache 2.0), with what the Kotlin, YAML and Markdown plugins add to Darcula.
 */
object JetBrainsSchemes {
    /** A scheme as its file holds it, before any parent is looked to. */
    class Scheme(
        val name: String,
        val parentName: String?,
        /** Each kind of text's attributes; null for one marked to inherit (`baseAttributes`). */
        val attributes: Map<String, TokenStyle?>,
        val colors: Map<String, Color?>,
        val options: Map<String, String>,
    )

    /**
     * Darcula, as IntelliJ IDEA 2025.3 ships it, with the Kotlin, Compose, YAML and Markdown plugins' additions. The Markdown
     * plugin's Default-scheme attributes (bold, italic, reference links) apply where Darcula has none, as IntelliJ takes
     * a key's default attributes from the Default scheme.
     */
    val darcula: CodeTheme by lazy { bundled("Darcula", dark = true, additions = listOf("Darcula_Kotlin.xml", "IntelliJComposeColorSchemeDarcula.xml", "YAMLDarcula.xml", "MarkdownDarcula.xml", "MarkdownDefault.xml")) }

    /** Islands Dark, IntelliJ IDEA 2025.3's default dark scheme (its default Islands Dark theme's), on Darcula. */
    val islandsDark: CodeTheme by lazy { load(resource("IslandsDark.xml"), "Islands Dark") }

    /** The light Default scheme, as IntelliJ IDEA 2025.3 ships it, with the Kotlin, Compose and Markdown plugins' additions. */
    val default: CodeTheme by lazy { bundled("Default", dark = false, additions = listOf("Default_Kotlin.xml", "IntelliJComposeColorSchemeDefault.xml", "MarkdownDefault.xml")) }

    private fun bundled(name: String, dark: Boolean, additions: List<String>): CodeTheme {
        val scheme = parse(resource("$name.xml"))
        val attributes = LinkedHashMap(scheme.attributes)
        for (addition in additions) for ((key, style) in parseAttributes(root(resource(addition)))) attributes.putIfAbsent(key, style)
        return theme(Scheme(scheme.name, null, attributes, scheme.colors, scheme.options), null, dark, font = null, source = "JetBrains, $name")
    }

    private fun resource(name: String): String = JetBrainsSchemes::class.java.getResourceAsStream("/ditto/ide/schemes/$name")!!.use { it.readAllBytes().decodeToString() }

    /**
     * The scheme in [file] as a theme, built on the scheme it names (Darcula, or Default for a light one), its editor
     * font [font] where the scheme gives none of its own, as the IDE's Font settings give it.
     */
    fun load(file: Path, font: CodeFont? = null): CodeTheme = load(file.readText(), file.name, font)

    fun load(text: String, fileName: String, font: CodeFont? = null): CodeTheme {
        val scheme = parse(text)
        val parent = when (scheme.parentName) {
            null, "Darcula", "_@user_Darcula" -> darcula
            "Default", "_@user_Default" -> default
            else -> if ((scheme.parentName.contains("Dark", ignoreCase = true) || scheme.parentName.contains("Darcula", ignoreCase = true))) darcula else default
        }
        return theme(scheme, parent, parent.dark, font ?: fontOf(scheme), "JetBrains scheme ${scheme.name} ($fileName)")
    }

    fun parse(text: String): Scheme {
        val root = root(text)
        val scheme = if (root.tagName == "scheme") root else children(root).first { it.tagName == "scheme" }
        val colors = LinkedHashMap<String, Color?>()
        val options = LinkedHashMap<String, String>()
        var attributes: Map<String, TokenStyle?> = emptyMap()
        for (child in children(scheme)) when (child.tagName) {
            "option" -> child.getAttribute("name").takeIf { it.isNotEmpty() }?.let { options[it] = child.getAttribute("value") }
            "colors" -> for (option in children(child).filter { it.tagName == "option" }) {
                colors[option.getAttribute("name")] = color(option.getAttribute("value").takeIf { option.hasAttribute("value") })
            }
            "attributes" -> attributes = parseAttributes(child)
            "font" -> for (option in children(child).filter { it.tagName == "option" }) options["font." + option.getAttribute("name")] = option.getAttribute("value")
        }
        val parent = if (scheme.getAttribute("default_scheme") == "true") null else scheme.getAttribute("parent_scheme").ifEmpty { "Default" }
        return Scheme(scheme.getAttribute("name"), parent, attributes, colors, options)
    }

    /** `<option name="KEY"><value>…</value></option>` entries, or `baseAttributes` alone marking a key to inherit. */
    private fun parseAttributes(element: Element): Map<String, TokenStyle?> {
        val out = LinkedHashMap<String, TokenStyle?>()
        for (option in children(element).filter { it.tagName == "option" }) {
            val name = option.getAttribute("name")
            val value = children(option).firstOrNull { it.tagName == "value" }
            when {
                value != null -> out[name] = style(value)
                option.hasAttribute("baseAttributes") -> out[name] = null
            }
        }
        return out
    }

    private fun style(value: Element): TokenStyle {
        val fields = children(value).filter { it.tagName == "option" }.associate { it.getAttribute("name") to it.getAttribute("value").takeIf { _ -> it.hasAttribute("value") } }
        val fontType = fields["FONT_TYPE"]?.toIntOrNull()?.takeIf { it in 0..3 } ?: 0
        val effectColor = color(fields["EFFECT_COLOR"])
        val effect = when (fields["EFFECT_TYPE"]?.toIntOrNull() ?: 0) {
            0 -> TextEffect.BOX
            1 -> TextEffect.UNDERLINE
            2 -> TextEffect.WAVE
            3 -> TextEffect.STRIKEOUT
            4 -> TextEffect.BOLD_UNDERLINE
            5 -> TextEffect.BOLD_DOTTED
            else -> null
        }
        return TokenStyle(
            foreground = color(fields["FOREGROUND"]),
            background = color(fields["BACKGROUND"]),
            bold = fontType and 1 != 0,
            italic = fontType and 2 != 0,
            // An effect draws only in a colour of its own, as JetBrains IDEs draw it.
            effect = effect.takeIf { effectColor != null },
            effectColor = effectColor,
            stripe = color(fields["ERROR_STRIPE_COLOR"]),
        )
    }

    /** A colour as JetBrains writes it: six hex digits, opaque. */
    private fun color(value: String?): Color? {
        val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val rgb = text.toIntOrNull(16) ?: return null
        return Color(0xFF000000.toInt() or rgb)
    }

    /** The scheme's own editor font, where it keeps one rather than following the IDE's Font settings. */
    private fun fontOf(scheme: Scheme): CodeFont? {
        val name = scheme.options["EDITOR_FONT_NAME"] ?: scheme.options["font.EDITOR_FONT_NAME"] ?: return null
        val size = (scheme.options["EDITOR_FONT_SIZE"] ?: scheme.options["font.EDITOR_FONT_SIZE"])?.toFloatOrNull() ?: DEFAULT_SIZE
        val spacing = scheme.options["LINE_SPACING"]?.toFloatOrNull() ?: DEFAULT_LINE_SPACING
        return CodeFont(listOf(name), size, spacing, ligatures = scheme.options["EDITOR_LIGATURES"] == "true")
    }

    private fun theme(scheme: Scheme, parent: CodeTheme?, dark: Boolean, font: CodeFont?, source: String): CodeTheme {
        val parentColors = (parent?.extras?.get(COLORS) as? Map<*, *>).orEmpty()
        fun colour(key: String): Color? = if (key in scheme.colors) scheme.colors[key] else parentColors[key] as Color?
        val attributesForPalette = HashMap<String, TokenStyle?>()
        fun attribute(key: String): TokenStyle? = attributesForPalette.getOrPut(key) {
            (if (key in scheme.attributes) scheme.attributes[key] else null) ?: parent?.own(HighlightKey.of(key))?.style
        }
        val text = attribute("TEXT")
        val background = text?.background ?: if (dark) Color(0xFF2B2B2B) else Color.White
        val foreground = text?.foreground ?: if (dark) Color(0xFFA9B7C6) else Color.Black
        val palette = EditorPalette(
            background = background,
            foreground = foreground,
            caret = colour("CARET_COLOR") ?: foreground,
            caretRow = colour("CARET_ROW_COLOR") ?: background,
            selection = colour("SELECTION_BACKGROUND") ?: Color(0xFF214283),
            selectionForeground = colour("SELECTION_FOREGROUND"),
            lineNumber = colour("LINE_NUMBERS_COLOR") ?: foreground.copy(alpha = 0.5f),
            lineNumberCaret = colour("LINE_NUMBER_ON_CARET_ROW_COLOR") ?: foreground,
            // The new UI's (EditorGutterColor): its own key, else the editor's background; GUTTER_BACKGROUND is the old UI's.
            gutter = colour("EDITOR_GUTTER_BACKGROUND") ?: background,
            indentGuide = colour("INDENT_GUIDE") ?: foreground.copy(alpha = 0.15f),
            indentGuideActive = colour("SELECTED_INDENT_GUIDE") ?: foreground.copy(alpha = 0.3f),
            whitespace = colour("WHITESPACES") ?: foreground.copy(alpha = 0.2f),
            matchedBracket = attribute("MATCHED_BRACE_ATTRIBUTES")?.background ?: Color.Transparent,
            matchedBracketBorder = attribute("MATCHED_BRACE_ATTRIBUTES")?.effectColor,
            // The find bar's (EditorLivePreviewPresentation): every match in TEXT_SEARCH_RESULT_ATTRIBUTES, the current one
            // selected and boxed, rounded, in the caret's colour.
            searchMatch = attribute("TEXT_SEARCH_RESULT_ATTRIBUTES")?.background ?: Color(0xFF32593D),
            searchMatchCurrent = attribute("TEXT_SEARCH_RESULT_ATTRIBUTES")?.background ?: Color(0xFF32593D),
            searchMatchCurrentBorder = colour("CARET_COLOR") ?: foreground,
            foldedForeground = attribute("FOLDED_TEXT_ATTRIBUTES")?.foreground ?: foreground.copy(alpha = 0.6f),
            foldedBackground = attribute("FOLDED_TEXT_ATTRIBUTES")?.background,
            foldedBorder = colour("FOLDED_TEXT_BORDER_COLOR"),
            wordHighlight = attribute("IDENTIFIER_UNDER_CARET_ATTRIBUTES")?.background ?: Color.Transparent,
            error = attribute("ERRORS_ATTRIBUTES")?.effectColor ?: Color(0xFFBC3F3C),
            warning = attribute("WARNING_ATTRIBUTES")?.effectColor ?: Color(0xFFBE9117),
            rightMargin = colour("RIGHT_MARGIN_COLOR") ?: foreground.copy(alpha = 0.2f),
        )
        val colors = LinkedHashMap<String, Color?>(parentColors.entries.associate { it.key as String to it.value as Color? })
        colors.putAll(scheme.colors)
        return CodeTheme(scheme.name, dark, palette, scheme.attributes, parent, font, source, extras = mapOf(COLORS to colors))
    }

    private const val COLORS = "jetbrains.colors"

    /** IntelliJ IDEA's editor font size and line spacing when its Font settings say none. */
    const val DEFAULT_SIZE = 13f
    const val DEFAULT_LINE_SPACING = 1.2f

    /** A scheme one of the person's JetBrains IDEs has, whether it is the one in use, and the IDE's editor font. */
    class Installed(val product: String, val file: Path, val name: String, val current: Boolean, val font: CodeFont?)

    /** The schemes the person's JetBrains IDEs keep, each IDE's own directory under its config directory, newest first. */
    fun installed(): List<Installed> {
        val config = System.getenv("APPDATA")?.let { Path.of(it, "JetBrains") }
            ?: Path.of(System.getProperty("user.home"), if (System.getProperty("os.name").startsWith("Mac")) "Library/Application Support/JetBrains" else ".config/JetBrains")
        if (!config.isDirectory()) return emptyList()
        val out = ArrayList<Installed>()
        // IntelliJ IDEA's schemes first (its copy of a scheme and its editor font win over another IDE's), newest first.
        val ides = config.listDirectoryEntries().filter { it.isDirectory() && it.resolve("options").isDirectory() }
            .sortedWith(compareByDescending<Path> { it.name.startsWith("IntelliJIdea") || it.name.startsWith("IdeaIC") }.thenByDescending { it.name })
        for (ide in ides) {
            val colors = ide.resolve("colors")
            if (!colors.isDirectory()) continue
            val current = runCatching { Regex("""global_color_scheme name="([^"]+)"""").find(ide.resolve("options/colors.scheme.xml").readText())?.groupValues?.get(1) }.getOrNull()
            val font = runCatching { editorFont(ide.resolve("options/editor-font.xml")) }.getOrNull()
            for (file in colors.listDirectoryEntries("*.icls")) {
                val name = runCatching { parse(file.readText()).name }.getOrNull() ?: continue
                out += Installed(ide.name, file, name, name == current, font)
            }
        }
        return out
    }

    /** The editor font of the IDE whose `colors` directory holds [scheme], where it keeps one. */
    fun fontOf(scheme: Path): CodeFont? = runCatching { editorFont(scheme.toAbsolutePath().parent.parent.resolve("options/editor-font.xml")) }.getOrNull()

    /** An IDE's editor font from its `editor-font.xml`: family, size and line spacing, with IntelliJ's defaults. */
    fun editorFont(file: Path): CodeFont? {
        if (!file.exists()) return null
        val root = root(file.readText())
        val options = HashMap<String, String>()
        fun walk(element: Element) {
            if (element.tagName == "option") options[element.getAttribute("name")] = element.getAttribute("value")
            children(element).forEach(::walk)
        }
        walk(root)
        val family = options["FONT_FAMILY"] ?: return null
        return CodeFont(
            listOf(family),
            options["FONT_SIZE_2D"]?.toFloatOrNull() ?: options["FONT_SIZE"]?.toFloatOrNull() ?: DEFAULT_SIZE,
            options["LINE_SPACING"]?.toFloatOrNull() ?: DEFAULT_LINE_SPACING,
            ligatures = options["USE_LIGATURES"] == "true",
        )
    }

    /**
     * [text]'s root element. A scheme is imported from anywhere, so the XML may say nothing but elements: no DOCTYPE, so
     * no entities to expand or fetch, nothing included, nothing read from elsewhere.
     */
    private fun root(text: String): Element {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
            isXIncludeAware = false
            isExpandEntityReferences = false
        }
        return factory.newDocumentBuilder().apply { setErrorHandler(null) }.parse(org.xml.sax.InputSource(java.io.StringReader(text))).documentElement
    }

    private fun children(element: Element): List<Element> {
        val out = ArrayList<Element>()
        var node = element.firstChild
        while (node != null) {
            if (node.nodeType == Node.ELEMENT_NODE) out += node as Element
            node = node.nextSibling
        }
        return out
    }
}
