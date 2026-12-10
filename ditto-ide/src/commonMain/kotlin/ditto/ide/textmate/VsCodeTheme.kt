package ditto.ide.textmate

import ditto.ide.Disk
import toolkit.files.FilePath

/**
 * A VS Code colour theme as VS Code builds it (`ColorThemeData`): the theme file and those it includes, their `colors`
 * merged, their `tokenColors` joined in order (a `.tmTheme` named by path read too), then the person's settings on
 * top, `editor.tokenColorCustomizations` after the theme's own rules so they win, and `workbench.colorCustomizations`
 * over its colours. [rules] is what VS Code's tokenizer is given: a first rule with no scope holding the editor's
 * foreground and background, then every rule with a scope and settings.
 */
class VsCodeTheme(
    val name: String,
    /** "dark", "light", "hcDark" or "hcLight". */
    val type: String,
    val colors: Map<String, String>,
    val tokenColors: List<Map<String, Any?>>,
    val semanticTokenColors: Map<String, Any?>,
    val semanticHighlighting: Boolean,
    /** What settings call it, in `workbench.colorTheme` and `"[Theme]"` sections: its id, or its label. */
    val settingsId: String = name,
) {
    val dark: Boolean get() = type == "dark" || type == "hcDark" || type == "vs-dark" || type == "hc-black"

    /** A colour the theme gives, or VS Code's default for it ([DEFAULTS]); null where neither says. */
    fun color(key: String): String? = colors[key] ?: DEFAULTS[key]?.let { if (dark) it.first else it.second }

    /**
     * The theme with [settings] on top, as VS Code applies a person's settings.json (`ColorThemeData`'s
     * `setCustomColors` and `setCustomTokenColors`): the general customisations, then those for this theme alone; in
     * each, the groups (`comments`, `strings`…) before `textMateRules`, so a rule wins where both name a scope. A colour
     * customised to `default` takes VS Code's default rather than the theme's.
     */
    fun customized(settings: VsCodeSettings): VsCodeTheme {
        val custom = ArrayList<Map<String, Any?>>()
        for (section in settings.tokenColorCustomizations(settingsId)) {
            for ((group, scopes) in TOKEN_GROUPS) {
                val value = section[group]
                if (!VsCodeSettings.truthy(value)) continue
                val style: Map<String, Any?> = when (value) {
                    is String -> mapOf("foreground" to value)
                    is Map<*, *> -> @Suppress("UNCHECKED_CAST") (value as Map<String, Any?>)
                    else -> continue
                }
                for (scope in scopes) custom += mapOf("scope" to scope, "settings" to style)
            }
            @Suppress("UNCHECKED_CAST")
            for (rule in (section["textMateRules"] as? List<Any?>).orEmpty()) {
                val r = rule as? Map<String, Any?> ?: continue
                if (VsCodeSettings.truthy(r["scope"]) && VsCodeSettings.truthy(r["settings"])) custom += r
            }
        }
        var semanticEnabled = semanticHighlighting
        val semanticRules = LinkedHashMap(semanticTokenColors)
        for (section in settings.semanticTokenColorCustomizations(settingsId)) {
            (section["enabled"] as? Boolean)?.let { semanticEnabled = it }
            @Suppress("UNCHECKED_CAST")
            (section["rules"] as? Map<String, Any?>)?.let { rules -> semanticRules.putAll(rules.filterKeys { !VsCodeSettings.isThemeScope(it) }) }
        }
        val colours = LinkedHashMap(colors)
        for ((key, value) in settings.colorCustomizations(settingsId)) if (value == DEFAULT_COLOUR) colours.remove(key) else colours[key] = value
        return VsCodeTheme(name, type, colours, this.tokenColors + custom, semanticRules, semanticEnabled, settingsId)
    }

    /** The rules VS Code's tokenizer styles tokens by. */
    fun rules(): List<RawThemeRule> {
        val out = ArrayList<RawThemeRule>()
        out += RawThemeRule(null, color("editor.foreground"), color("editor.background"), null)
        for (rule in tokenColors) {
            val scope = rule["scope"] ?: continue
            @Suppress("UNCHECKED_CAST")
            val settings = rule["settings"] as? Map<String, Any?> ?: continue
            out += RawThemeRule(scope, settings["foreground"] as? String, settings["background"] as? String, settings["fontStyle"] as? String)
        }
        return out
    }

    fun textMateTheme(): TextMateTheme = TextMateTheme.create(rules())

    companion object {
        /**
         * The editor colours VS Code registers with defaults (dark, light), for the ones a theme leaves out: from VS Code's
         * `editorColorRegistry` and `colorRegistry`.
         */
        val DEFAULTS: Map<String, Pair<String, String>> = mapOf(
            "editor.background" to ("#1E1E1E" to "#FFFFFF"),
            "editor.foreground" to ("#BBBBBB" to "#333333"),
            "editor.selectionBackground" to ("#264F78" to "#ADD6FF"),
            "editor.lineHighlightBorder" to ("#282828" to "#EEEEEE"),
            "editorLineNumber.foreground" to ("#858585" to "#237893"),
            "editorCursor.foreground" to ("#AEAFAD" to "#000000"),
            "editorWhitespace.foreground" to ("#E3E4E229" to "#33333333"),
            "editorIndentGuide.background1" to ("#404040" to "#D3D3D3"),
            "editorIndentGuide.activeBackground1" to ("#707070" to "#939393"),
            "editorBracketMatch.background" to ("#0064001A" to "#0064001A"),
            "editorBracketMatch.border" to ("#888888" to "#B9B9B9"),
            "editor.findMatchBackground" to ("#515C6A" to "#A8AC94"),
            "editor.findMatchHighlightBackground" to ("#EA5C0055" to "#EA5C0055"),
            "editor.wordHighlightBackground" to ("#575757B8" to "#57575740"),
            "editorError.foreground" to ("#F14C4C" to "#E51400"),
            "editorWarning.foreground" to ("#CCA700" to "#BF8803"),
        )

        /** What a colour is customised to, to have VS Code's default rather than the theme's. */
        const val DEFAULT_COLOUR = "default"

        /** The groups `editor.tokenColorCustomizations` may name, and the scopes each stands for, as VS Code has them. */
        val TOKEN_GROUPS: Map<String, List<String>> = linkedMapOf(
            "comments" to listOf("comment", "punctuation.definition.comment"),
            "strings" to listOf("string", "meta.embedded.assembly"),
            "keywords" to listOf("keyword - keyword.operator", "keyword.control", "storage", "storage.type"),
            "numbers" to listOf("constant.numeric"),
            "types" to listOf("entity.name.type", "entity.name.class", "support.type", "support.class"),
            "functions" to listOf("entity.name.function", "support.function"),
            "variables" to listOf("variable", "entity.name.variable"),
        )

        /** The theme in [file], with every theme it includes, each file's text as [read] gives it (from disk unless told). */
        fun load(file: FilePath, read: (FilePath) -> String? = Disk::text): VsCodeTheme {
            @Suppress("UNCHECKED_CAST")
            val raw = RawData.parse(read(file) ?: throw IllegalArgumentException("$file does not read"), file.name)
            var colors = LinkedHashMap<String, String>()
            var tokenColors = ArrayList<Map<String, Any?>>()
            var semantic = LinkedHashMap<String, Any?>()
            var semanticHighlighting = false
            (raw["include"] as? String)?.let { include ->
                val inner = load(file.sibling(include), read)
                colors = LinkedHashMap(inner.colors)
                tokenColors = ArrayList(inner.tokenColors)
                semantic = LinkedHashMap(inner.semanticTokenColors)
                semanticHighlighting = inner.semanticHighlighting
            }
            @Suppress("UNCHECKED_CAST")
            (raw["colors"] as? Map<String, Any?>)?.forEach { (key, value) -> if (value is String) colors[key] = value }
            when (val tokens = raw["tokenColors"]) {
                is List<*> -> @Suppress("UNCHECKED_CAST") tokenColors.addAll(tokens.filterIsInstance<Map<String, Any?>>())
                is String -> {
                    val path = file.sibling(tokens)
                    val text = read(path)
                    if (text != null) {
                        @Suppress("UNCHECKED_CAST")
                        val tm = RawData.parse(text, path.name)
                        @Suppress("UNCHECKED_CAST")
                        tokenColors.addAll((tm["settings"] as? List<Any?>).orEmpty().filterIsInstance<Map<String, Any?>>())
                    }
                }
            }
            @Suppress("UNCHECKED_CAST")
            (raw["semanticTokenColors"] as? Map<String, Any?>)?.let { semantic.putAll(it) }
            (raw["semanticHighlighting"] as? Boolean)?.let { semanticHighlighting = it }
            val type = raw["type"] as? String ?: "dark"
            return VsCodeTheme(raw["name"] as? String ?: file.name, type, colors, tokenColors, semantic, semanticHighlighting)
        }
    }
}

/**
 * A VS Code settings.json, or a fragment of one (its properties with no braces round them, as people paste them):
 * what of it bears on how code looks.
 */
class VsCodeSettings(val values: Map<String, Any?>) {
    /** [key]'s settings as VS Code applies them under [theme]: the general ones, then those for that theme alone, if any. */
    @Suppress("UNCHECKED_CAST")
    private fun sections(key: String, theme: String): List<Map<String, Any?>> {
        val all = values[key] as? Map<String, Any?> ?: return emptyList()
        return listOfNotNull(all, themeSpecific(all, theme))
    }

    fun tokenColorCustomizations(theme: String) = sections("editor.tokenColorCustomizations", theme)
    fun semanticTokenColorCustomizations(theme: String) = sections("editor.semanticTokenColorCustomizations", theme)

    /** The colours customised under [theme], those for it alone over the general ones. */
    fun colorCustomizations(theme: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (section in sections("workbench.colorCustomizations", theme)) for ((key, value) in section) if (value is String && !isThemeScope(key)) out[key] = value
        return out
    }

    /** The colour theme it chooses, or null for VS Code's default. */
    val colorTheme: String? get() = values["workbench.colorTheme"] as? String

    val fontFamily: String? get() = values["editor.fontFamily"] as? String
    val fontSize: Double? get() = (values["editor.fontSize"] as? Number)?.toDouble()
    val lineHeight: Double? get() = (values["editor.lineHeight"] as? Number)?.toDouble()
    val fontLigatures: Boolean? get() = when (val v = values["editor.fontLigatures"]) {
        is Boolean -> v
        is String -> true
        else -> null
    }

    companion object {
        private val THEME_SCOPE = Regex("""\[(.+?)\]""")

        /** Whether [key] names themes, as `"[Dark 2026]"` or `"[Dark*][*Light]"` do. */
        fun isThemeScope(key: String): Boolean = key.length >= 2 && key.first() == '[' && key.last() == ']'

        /** Whether [pattern], one name of a theme section, names [theme]: exactly, or with `*` at either end or both. */
        fun themeScopeMatches(pattern: String, theme: String): Boolean {
            val first = pattern.first()
            val last = pattern.last()
            return pattern == theme ||
                first == '*' && last == '*' && theme.contains(pattern.substring(1, maxOf(1, pattern.length - 1))) ||
                last == '*' && theme.startsWith(pattern.dropLast(1)) ||
                first == '*' && theme.endsWith(pattern.drop(1))
        }

        /**
         * Every section of [all] for [theme] gathered as VS Code gathers them (`getThemeSpecificColors`): lists joined,
         * other values the later's where it has one; null where no section is for it.
         */
        fun themeSpecific(all: Map<String, Any?>, theme: String): Map<String, Any?>? {
            var out: LinkedHashMap<String, Any?>? = null
            for ((key, value) in all) {
                if (!isThemeScope(key) || value !is Map<*, *>) continue
                for (match in THEME_SCOPE.findAll(key)) {
                    if (!themeScopeMatches(match.groupValues[1], theme)) continue
                    val into = out ?: LinkedHashMap<String, Any?>().also { out = it }
                    for ((name, setting) in value) {
                        val before = into[name as String]
                        if (before is List<*> && setting is List<*>) into[name] = before + setting else if (truthy(setting)) into[name] = setting
                    }
                }
            }
            return out
        }

        /** Whether [value] counts as given, as JavaScript tests it: not null, false, nought or an empty string. */
        fun truthy(value: Any?): Boolean = when (value) {
            null, false, "" -> false
            is Number -> value.toDouble() != 0.0 && !value.toDouble().isNaN()
            else -> true
        }

        /** Settings from [text]: a whole settings.json or a fragment of its properties. */
        fun parse(text: String): VsCodeSettings {
            val body = text.trim().trimStart('﻿')
            @Suppress("UNCHECKED_CAST")
            val values = if (body.startsWith("{")) RawData.json(body) as Map<String, Any?> else RawData.json("{\n$body\n}") as Map<String, Any?>
            return VsCodeSettings(values)
        }
    }
}
