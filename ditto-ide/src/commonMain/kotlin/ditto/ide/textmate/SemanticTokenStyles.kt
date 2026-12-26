package ditto.ide.textmate

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * The styles a VS Code theme gives semantic tokens, as VS Code works them out (`ColorThemeData.getTokenStyle`): the
 * theme's `semanticTokenColors` rules (with the person's customisations) by how well their selectors match, each
 * property from the best; then, for what they leave unset, the default rules ([SemanticTokenDefaults]: VS Code's own
 * and those a language's extension brings, as rust-analyzer's) through the scopes they probe, styled by the theme's
 * `tokenColors` as a TextMate token of that scope would be. Nothing where the theme does not turn semantic
 * highlighting on ([enabled]), as VS Code's `editor.semanticHighlighting.enabled` is by default.
 */
class SemanticTokenStyles(theme: VsCodeTheme, private val defaults: SemanticTokenDefaults = SemanticTokenDefaults.standard) {
    /** A semantic token's style: only what is set is laid over the grammar's. */
    data class Style(val foreground: String?, val bold: Boolean?, val italic: Boolean?, val underline: Boolean?, val strikethrough: Boolean?) {
        val empty: Boolean get() = foreground == null && bold == null && italic == null && underline == null && strikethrough == null
    }

    val enabled: Boolean = theme.semanticHighlighting

    /**
     * What unnecessary code is drawn in: the theme's plain text faded as VS Code fades such code, by
     * `editorUnnecessaryCode.opacity`'s alpha or its default, so it is grey whatever its own colours were.
     */
    val unnecessary: String = run {
        fun colour(key: String) = theme.color(key)?.let(TextMateLexer::colorOf)
        val background = colour("editor.background") ?: Color(0xFF1E1E1E)
        val foreground = colour("editor.foreground") ?: Color(0xFFBBBBBB)
        val alpha = colour("editorUnnecessaryCode.opacity")?.alpha ?: UNNECESSARY_ALPHA
        val faded = foreground.copy(alpha = alpha).compositeOver(background).toArgb()
        "#" + (faded and 0xFFFFFF).toString(16).padStart(6, '0')
    }

    private class Rule(val selector: SemanticTokenDefaults.Selector, val style: Style)

    private val rules: List<Rule> = theme.semanticTokenColors.mapNotNull { (selector, settings) ->
        val style = when (settings) {
            is String -> styleOf(settings, null)
            is Map<*, *> -> styleOf(
                settings["foreground"] as? String, settings["fontStyle"] as? String,
                settings["bold"] as? Boolean, settings["underline"] as? Boolean, settings["strikethrough"] as? Boolean, settings["italic"] as? Boolean,
            )
            else -> null
        } ?: return@mapNotNull null
        SemanticTokenDefaults.Selector.parse(selector)?.let { Rule(it, style) }
    }

    // The theme's TextMate rules, each with what matches its scopes (VS Code's getScopeMatcher), in order.
    private class ScopeRule(val matchers: List<(List<String>) -> Int>, val foreground: String?, val fontStyle: String?)

    private val scopeRules: List<ScopeRule> = theme.tokenColors.mapNotNull { rule ->
        @Suppress("UNCHECKED_CAST")
        val settings = rule["settings"] as? Map<String, Any?> ?: return@mapNotNull null
        val scopes = when (val scope = rule["scope"]) {
            is String -> listOf(scope)
            is List<*> -> scope.filterIsInstance<String>()
            else -> return@mapNotNull null
        }
        val matchers = scopes.flatMap { ScoredMatchers.create(it, ::nameMatcher) }
        if (matchers.isEmpty()) null else ScopeRule(matchers, settings["foreground"] as? String, settings["fontStyle"] as? String)
    }

    // Every editor under the theme asks, from any thread.
    private val lock = SynchronizedObject()
    private val cache = HashMap<String, Style?>()

    /** The style of a token of [type] with [modifiers] in [language]; null where nothing styles it, or the theme turns semantic highlighting off. */
    fun style(type: String, modifiers: List<String>, language: String): Style? {
        if (!enabled) return null
        val key = "$language:$type." + modifiers.joinToString(".")
        return synchronized(lock) {
            if (key in cache) cache[key] else resolve(type, modifiers, language).takeIf { !it.empty }.also { cache[key] = it }
        }
    }

    // VS Code's getTokenStyle: each property from the best-scoring rule that sets it, the theme's first.
    private fun resolve(type: String, modifiers: List<String>, language: String): Style {
        var foreground: String? = null
        var bold: Boolean? = null
        var italic: Boolean? = null
        var underline: Boolean? = null
        var strikethrough: Boolean? = null
        val score = IntArray(5) { -1 }
        fun take(match: Int, style: Style) {
            if (style.foreground != null && score[0] <= match) { score[0] = match; foreground = style.foreground }
            if (style.bold != null && score[1] <= match) { score[1] = match; bold = style.bold }
            if (style.underline != null && score[2] <= match) { score[2] = match; underline = style.underline }
            if (style.strikethrough != null && score[3] <= match) { score[3] = match; strikethrough = style.strikethrough }
            if (style.italic != null && score[4] <= match) { score[4] = match; italic = style.italic }
        }
        for (rule in rules) {
            val match = rule.selector.match(type, modifiers, language, defaults)
            if (match >= 0) take(match, rule.style)
        }
        if (score.any { it == -1 }) {
            // What the theme set is kept: a default never replaces it.
            for (i in score.indices) if (score[i] != -1) score[i] = Int.MAX_VALUE
            for (rule in defaults.rules) {
                val match = rule.selector.match(type, modifiers, language, defaults)
                if (match < 0) continue
                resolveScopes(rule.scopesToProbe)?.let { take(match, it) }
            }
        }
        return Style(foreground, bold, italic, underline, strikethrough)
    }

    // VS Code's resolveScopes: the first probe the theme's TextMate rules style, its foreground and font style from the best-matching rules.
    private fun resolveScopes(probes: List<List<String>>): Style? {
        for (probe in probes) {
            var foreground: String? = null
            var fontStyle: String? = null
            var foregroundScore = -1
            var fontStyleScore = -1
            for (rule in scopeRules) {
                var score = -1
                for (matcher in rule.matchers) score = maxOf(score, matcher(probe))
                if (score < 0) continue
                if (score >= foregroundScore && rule.foreground != null) { foreground = rule.foreground; foregroundScore = score }
                if (score >= fontStyleScore && rule.fontStyle != null) { fontStyle = rule.fontStyle; fontStyleScore = score }
            }
            if (foreground != null || fontStyle != null) return styleOf(foreground, fontStyle)
        }
        return null
    }

    companion object {
        /** VS Code's own `editorUnnecessaryCode.opacity`, `#000000aa`. */
        private const val UNNECESSARY_ALPHA = 0xAA / 255f

        /** A style as a rule writes it (VS Code's TokenStyle.fromSettings): a `fontStyle` sets all four of bold, italic, underline and strikethrough. */
        fun styleOf(foreground: String?, fontStyle: String?, bold: Boolean? = null, underline: Boolean? = null, strikethrough: Boolean? = null, italic: Boolean? = null): Style? {
            var b = bold
            var i = italic
            var u = underline
            var s = strikethrough
            if (fontStyle != null) {
                b = false; i = false; u = false; s = false
                for (word in Regex("italic|bold|underline|strikethrough").findAll(fontStyle)) when (word.value) {
                    "bold" -> b = true
                    "italic" -> i = true
                    "underline" -> u = true
                    "strikethrough" -> s = true
                }
            }
            val style = Style(foreground?.takeIf { it.startsWith('#') }, b, i, u, s)
            return if (style.empty) null else style
        }

        // VS Code's nameMatcher: each identifier matched in the probe, scored by how deep the last one matched.
        private fun nameMatcher(identifiers: List<String>, scopes: List<String>): Int {
            if (scopes.size < identifiers.size) return -1
            var score = -1
            for (identifier in identifiers) {
                var found = false
                for (i in scopes.indices.reversed()) {
                    if (scopesMatch(scopes[i], identifier)) {
                        score = (i + 1) * 0x10000 + identifier.length
                        found = true
                        break
                    }
                }
                if (!found) return -1
            }
            return score
        }

        private fun scopesMatch(scope: String, name: String): Boolean =
            scope == name || (scope.length > name.length && scope.startsWith(name) && scope[name.length] == '.')
    }
}

/** TextMate scope selectors scored as VS Code's theme matcher scores them (textMateScopeMatcher.ts): a match's score, or -1. */
internal object ScoredMatchers {
    private val TOKEN = Regex("""([LR]:|[\w.:][\w.:\-]*|[,|\-()])""")
    private val IDENTIFIER = Regex("""[\w.:]+""")

    fun create(selector: String, matchesName: (List<String>, List<String>) -> Int): List<(List<String>) -> Int> {
        val results = ArrayList<(List<String>) -> Int>()
        val tokens = TOKEN.findAll(selector).map { it.value }.iterator()
        var token: String? = if (tokens.hasNext()) tokens.next() else null
        fun next() { token = if (tokens.hasNext()) tokens.next() else null }
        fun isIdentifier(t: String?) = t != null && IDENTIFIER.containsMatchIn(t)

        lateinit var parseConjunction: () -> ((List<String>) -> Int)?
        lateinit var parseInner: () -> ((List<String>) -> Int)?
        fun parseOperand(): ((List<String>) -> Int)? {
            if (token == "-") {
                next()
                val negated = parseOperand() ?: return null
                return { input -> if (negated(input) < 0) 0 else -1 }
            }
            if (token == "(") {
                next()
                val inner = parseInner()
                if (token == ")") next()
                return inner
            }
            if (isIdentifier(token)) {
                val identifiers = ArrayList<String>()
                do { identifiers += token!!; next() } while (isIdentifier(token))
                return { input -> matchesName(identifiers, input) }
            }
            return null
        }
        parseConjunction = conjunction@{
            var matcher = parseOperand() ?: return@conjunction null
            val matchers = ArrayList<(List<String>) -> Int>()
            while (true) {
                matchers += matcher
                matcher = parseOperand() ?: break
            }
            { input ->
                var min = matchers[0](input)
                var i = 1
                while (min >= 0 && i < matchers.size) { min = minOf(min, matchers[i](input)); i++ }
                min
            }
        }
        parseInner = inner@{
            var matcher = parseConjunction() ?: return@inner null
            val matchers = ArrayList<(List<String>) -> Int>()
            while (true) {
                matchers += matcher
                if (token == "|" || token == ",") {
                    do next() while (token == "|" || token == ",")
                } else break
                matcher = parseConjunction() ?: break
            }
            { input -> matchers.maxOf { it(input) } }
        }
        while (token != null) {
            if (token!!.length == 2 && token!![1] == ':') next()
            parseConjunction()?.let { results += it }
            if (token != ",") break
            next()
        }
        return results
    }
}
