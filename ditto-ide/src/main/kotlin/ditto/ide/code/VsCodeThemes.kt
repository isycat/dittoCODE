package ditto.ide.code

import androidx.compose.ui.graphics.Color
import ditto.ide.textmate.Grammars
import ditto.ide.textmate.RawData
import ditto.ide.textmate.TextMateLexer
import ditto.ide.textmate.VsCodeInstall
import ditto.ide.textmate.VsCodeSettings
import ditto.ide.textmate.VsCodeTheme
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText

/**
 * VS Code colour themes as moonshine's code themes: code coloured through VS Code's TextMate grammars by the theme's
 * rules, as VS Code colours it, the editor's colours from the theme's `colors`, and the font from the person's
 * settings. A theme can come from its file (`*-color-theme.json`), from the person's VS Code (an installed theme by
 * name), or from settings.json, its token and colour customisations laid over the theme it names, or over VS Code's
 * default, as VS Code lays them.
 */
object VsCodeThemes {
    /** The theme VS Code uses when settings name none: "Dark 2026" since VS Code 1.10x. */
    const val DEFAULT_THEME = "Dark 2026"

    /** VS Code's default themes, as moonshine carries them, for where VS Code is not installed. */
    private const val BUNDLED = "/ditto/ide/vscode-themes/"

    /** [theme] as a code theme, its code coloured through [grammars], its font [font] or VS Code's default. */
    fun theme(theme: VsCodeTheme, font: CodeFont? = null, name: String = theme.name, source: String = "VS Code theme ${theme.name}", grammars: Grammars = Grammars.installed): CodeTheme {
        fun colour(key: String): Color? = theme.color(key)?.let(TextMateLexer::colorOf)
        val background = colour("editor.background") ?: Color(0xFF1E1E1E)
        val foreground = colour("editor.foreground") ?: Color(0xFFBBBBBB)
        val palette = EditorPalette(
            background = background,
            foreground = foreground,
            caret = colour("editorCursor.foreground") ?: foreground,
            caretRow = colour("editor.lineHighlightBackground") ?: Color.Transparent,
            caretRowBorder = if (theme.colors["editor.lineHighlightBackground"] == null) colour("editor.lineHighlightBorder") else colour("editor.lineHighlightBorder").takeIf { theme.colors["editor.lineHighlightBorder"] != null },
            selection = colour("editor.selectionBackground") ?: Color(0xFF264F78),
            selectionForeground = colour("editor.selectionForeground"),
            lineNumber = colour("editorLineNumber.foreground") ?: Color(0xFF858585),
            lineNumberCaret = colour("editorLineNumber.activeForeground") ?: if (theme.dark) Color(0xFFC6C6C6) else Color(0xFF0B216F),
            gutter = colour("editorGutter.background") ?: background,
            indentGuide = colour("editorIndentGuide.background1") ?: colour("editorIndentGuide.background") ?: Color(0xFF404040),
            indentGuideActive = colour("editorIndentGuide.activeBackground1") ?: colour("editorIndentGuide.activeBackground") ?: Color(0xFF707070),
            whitespace = colour("editorWhitespace.foreground") ?: Color(0x29E3E4E2),
            matchedBracket = colour("editorBracketMatch.background") ?: Color(0x1A006400),
            matchedBracketBorder = colour("editorBracketMatch.border"),
            searchMatch = colour("editor.findMatchHighlightBackground") ?: Color(0x55EA5C00),
            searchMatchCurrent = colour("editor.findMatchBackground") ?: Color(0xFF515C6A),
            searchMatchBorder = colour("editor.findMatchHighlightBorder"),
            searchMatchCurrentBorder = colour("editor.findMatchBorder"),
            // VS Code's fold colours (its defaults: placeholder #808080, the background its selection at 30%).
            foldedForeground = colour("editor.foldPlaceholderForeground") ?: Color(0xFF808080),
            foldedBackground = colour("editor.foldBackground") ?: (colour("editor.selectionBackground") ?: Color(0xFF264F78)).copy(alpha = 0.3f),
            wordHighlight = colour("editor.wordHighlightBackground") ?: Color(0xB8575757),
            error = colour("editorError.foreground") ?: Color(0xFFF14C4C),
            warning = colour("editorWarning.foreground") ?: Color(0xFFCCA700),
            rightMargin = colour("editorRuler.foreground") ?: Color(0xFF5A5A5A),
        )
        return CodeTheme(name, theme.dark, palette, emptyMap(), parent = null, font = font, source = source, textMate = TextMateColouring(theme, grammars))
    }

    /**
     * The theme [settingsText] (a settings.json, or a fragment of its properties) makes: the theme it names, or VS
     * Code's default, its customisations over it, its font as the settings give it.
     */
    fun fromSettings(settingsText: String, name: String, source: String, install: VsCodeInstall? = VsCodeInstall.find()): CodeTheme {
        val settings = VsCodeSettings.parse(settingsText)
        val base = settings.colorTheme ?: DEFAULT_THEME
        val theme = (findInstalled(base, install) ?: bundled(base) ?: bundled(DEFAULT_THEME)!!).customized(settings)
        return theme(theme, fontOf(settings), name, source)
    }

    /** VS Code's font for [settings]: its family list, size and line height, VS Code's defaults where it says none. */
    fun fontOf(settings: VsCodeSettings): CodeFont {
        val families = (settings.fontFamily ?: DEFAULT_FONT_FAMILY).split(',').map { it.trim().trim('\'', '"') }.filter { it.isNotEmpty() && it != "monospace" }
        val size = settings.fontSize?.toFloat() ?: DEFAULT_FONT_SIZE
        // As VS Code works it out: none for its golden ratio, a ratio below 8, else pixels; rounded.
        val given = settings.lineHeight?.toFloat() ?: 0f
        val height = when {
            given == 0f -> GOLDEN_LINE_HEIGHT_RATIO * size
            given < 8f -> given * size
            else -> given
        }
        return CodeFont(families, size, Math.round(height).toFloat(), lineHeightPixels = true, ligatures = settings.fontLigatures ?: false)
    }

    private const val DEFAULT_FONT_FAMILY = "Consolas, 'Courier New', monospace"
    private const val DEFAULT_FONT_SIZE = 14f
    private val GOLDEN_LINE_HEIGHT_RATIO = if (System.getProperty("os.name").startsWith("Mac")) 1.5f else 1.35f

    /** One of VS Code's default themes as moonshine carries it, by its name or label ("Dark 2026", "Dark Modern"). */
    fun bundled(name: String): VsCodeTheme? {
        val manifest = VsCodeThemes::class.java.getResourceAsStream(BUNDLED + "package.json")?.use { it.readAllBytes().decodeToString() } ?: return null
        val nls = VsCodeThemes::class.java.getResourceAsStream(BUNDLED + "package.nls.json")?.use { it.readAllBytes().decodeToString() }
        val entry = themeEntries(manifest, nls).firstOrNull { it.matches(name) } ?: return null
        val scratch = Files.createTempDirectory("moonshine-vscode-theme")
        // Themes include each other by relative path; they are read from a copy of the directory.
        for (file in listOf("2026-dark.json", "2026-light.json", "dark_modern.json", "dark_plus.json", "dark_vs.json", "light_modern.json", "light_plus.json", "light_vs.json", "hc_black.json", "hc_light.json")) {
            VsCodeThemes::class.java.getResourceAsStream(BUNDLED + file)?.use { Files.copy(it, scratch.resolve(file)) }
        }
        return try {
            VsCodeTheme.load(scratch.resolve(entry.path.removePrefix("./themes/").removePrefix("./"))).asContributed(entry)
        } finally {
            scratch.toFile().deleteRecursively()
        }
    }

    /**
     * One Dark Pro (Binaryify, MIT), bundled: the most installed open-source dark theme. [nightFlat] gives its Night
     * Flat variant (background #16191d), moonshine's default code theme.
     */
    fun oneDarkPro(nightFlat: Boolean = false): VsCodeTheme = packaged(if (nightFlat) "OneDark-Pro-night-flat.json" else "OneDark-Pro.json")

    /** GitHub Dark Default (GitHub Theme, MIT), bundled: moonshine's default code theme, the most installed open one. */
    fun githubDark(): VsCodeTheme = packaged("GitHub-dark-default.json")

    /** Dracula (Dracula Theme, MIT), bundled. */
    fun dracula(): VsCodeTheme = packaged("Dracula.json")

    /** Ayu Dark (ayu-theme, MIT), bundled. */
    fun ayuDark(): VsCodeTheme = packaged("Ayu-dark.json")

    /** A theme moonshine carries from a VS Code extension, one self-contained file, by its file [name]. */
    private fun packaged(name: String): VsCodeTheme {
        val scratch = Files.createTempDirectory("moonshine-vscode-theme")
        return try {
            val file = scratch.resolve(name)
            VsCodeThemes::class.java.getResourceAsStream(BUNDLED + name)!!.use { Files.copy(it, file) }
            VsCodeTheme.load(file)
        } finally {
            scratch.toFile().deleteRecursively()
        }
    }

    /** An installed theme of the person's VS Code, built in or from an extension, by its id or label. */
    fun findInstalled(name: String, install: VsCodeInstall? = VsCodeInstall.find()): VsCodeTheme? {
        for (directory in themeDirectories(install)) {
            val manifest = directory.resolve("package.json").takeIf { it.exists() }?.readText() ?: continue
            val entry = themeEntries(manifest, nlsOf(directory)).firstOrNull { it.matches(name) } ?: continue
            val file = directory.resolve(entry.path).normalize()
            if (file.exists()) return VsCodeTheme.load(file).asContributed(entry)
        }
        return null
    }

    /** Every colour theme the person's VS Code has, by label. */
    fun installedNames(install: VsCodeInstall? = VsCodeInstall.find()): List<String> = themeDirectories(install).flatMap { directory ->
        directory.resolve("package.json").takeIf { it.exists() }?.let { runCatching { themeEntries(it.readText(), nlsOf(directory)).map { e -> e.label } }.getOrNull() }.orEmpty()
    }.distinct()

    private fun themeDirectories(install: VsCodeInstall?): List<Path> {
        val directories = ArrayList<Path>()
        install?.extensions?.takeIf { it.isDirectory() }?.let { directories += it.listDirectoryEntries().filter { dir -> dir.isDirectory() } }
        Path.of(System.getProperty("user.home"), ".vscode", "extensions").takeIf { it.isDirectory() }?.let { directories += it.listDirectoryEntries().filter { dir -> dir.isDirectory() } }
        return directories
    }

    private class ThemeEntry(val id: String?, val label: String, val uiTheme: String, val path: String) {
        fun matches(name: String) = name.equals(label, ignoreCase = true) || name.equals(id, ignoreCase = true)
    }

    private fun nlsOf(directory: Path): String? = directory.resolve("package.nls.json").takeIf { it.exists() }?.readText()

    /** The themes an extension's [manifest] brings, their `%key%` labels read from its [nls] strings. */
    @Suppress("UNCHECKED_CAST")
    private fun themeEntries(manifest: String, nls: String?): List<ThemeEntry> {
        val json = runCatching { RawData.json(manifest) as Map<String, Any?> }.getOrNull() ?: return emptyList()
        val themes = ((json["contributes"] as? Map<String, Any?>)?.get("themes") as? List<Map<String, Any?>>).orEmpty()
        val strings = nls?.let { runCatching { RawData.json(it) as Map<String, Any?> }.getOrNull() }.orEmpty()
        return themes.mapNotNull { theme ->
            val path = theme["path"] as? String ?: return@mapNotNull null
            val label = (theme["label"] as? String)?.let { raw -> if (raw.startsWith('%') && raw.endsWith('%')) strings[raw.trim('%')] as? String ?: raw else raw } ?: return@mapNotNull null
            ThemeEntry(theme["id"] as? String, label, theme["uiTheme"] as? String ?: "vs-dark", path)
        }
    }

    /**
     * The theme as the extension that brings it says it: VS Code's type for its `uiTheme` (`vs-dark` → dark), and what
     * settings call it, its id or else its label, as VS Code's `settingsId` is.
     */
    private fun VsCodeTheme.asContributed(entry: ThemeEntry): VsCodeTheme {
        val type = when (entry.uiTheme) {
            "vs" -> "light"
            "hc-black" -> "hcDark"
            "hc-light" -> "hcLight"
            else -> "dark"
        }
        return VsCodeTheme(name, type, colors, tokenColors, semanticTokenColors, semanticHighlighting, settingsId = entry.id ?: entry.label)
    }
}
