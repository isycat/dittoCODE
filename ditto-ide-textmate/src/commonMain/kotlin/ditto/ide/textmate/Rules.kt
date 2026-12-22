package ditto.ide.textmate

/**
 * A grammar's rules compiled, as vscode-textmate 9.3 compiles them (`rule.ts`, ported rule for rule): each rule has an
 * id in its grammar; `begin`/`end` rules push and pop, `begin`/`while` rules hold while their condition matches each
 * line, match rules colour what they match, and include-only rules gather patterns. The end pattern's id is
 * [END_RULE_ID], the while condition's [WHILE_RULE_ID].
 */
const val END_RULE_ID = -1
const val WHILE_RULE_ID = -2

private val CAPTURING_NAME = Regex("""\$(\d+)|\$\{(\d+):/(downcase|upcase)}""")
private val BACK_REFERENCE = Regex("""\\(\d+)""")

/** Whether a scope name takes text from captures (`$1`, `${1:/downcase}`). */
internal fun hasCaptures(name: String?): Boolean = name != null && CAPTURING_NAME.containsMatchIn(name)

/** [name] with each `$n` replaced by what capture n took, leading dots dropped, as vscode-textmate does. */
internal fun replaceCaptures(name: String, line: String, captures: Array<Capture>): String = CAPTURING_NAME.replace(name) { match ->
    val index = (match.groupValues[1].ifEmpty { match.groupValues[2] }).toInt()
    val capture = captures.getOrNull(index) ?: return@replace match.value
    var text = line.substring(capture.start.coerceIn(0, line.length), capture.end.coerceIn(0, line.length))
    while (text.startsWith('.')) text = text.substring(1)
    when (match.groupValues[3]) {
        "downcase" -> text.lowercase()
        "upcase" -> text.uppercase()
        else -> text
    }
}

private val REGEX_SPECIALS = Regex("""[\-\\{}*+?|^$.,\[\]()#\s]""")

internal fun escapeRegExpCharacters(text: String): String = REGEX_SPECIALS.replace(text) { "\\" + it.value }

abstract class Rule(val id: Int, private val name: String?, private val contentName: String?) {
    private val nameIsCapturing = hasCaptures(name)
    private val contentNameIsCapturing = hasCaptures(contentName)

    fun getName(line: String?, captures: Array<Capture>?): String? =
        if (nameIsCapturing && name != null && line != null && captures != null) replaceCaptures(name, line, captures) else name

    fun getContentName(line: String, captures: Array<Capture>): String? =
        if (contentNameIsCapturing && contentName != null) replaceCaptures(contentName, line, captures) else contentName

    abstract fun collectPatterns(grammar: Grammar, out: RegExpSourceList)
    abstract fun compileAG(grammar: Grammar, endRegexSource: String?, allowA: Boolean, allowG: Boolean): CompiledRule
}

class CaptureRule(id: Int, name: String?, contentName: String?, val retokenizeCapturedWithRuleId: Int) : Rule(id, name, contentName) {
    override fun collectPatterns(grammar: Grammar, out: RegExpSourceList) = throw UnsupportedOperationException()
    override fun compileAG(grammar: Grammar, endRegexSource: String?, allowA: Boolean, allowG: Boolean) = throw UnsupportedOperationException()
}

class MatchRule(id: Int, name: String?, match: String, val captures: List<CaptureRule?>) : Rule(id, name, null) {
    private val match = RegExpSource(match, id)
    private var cached: RegExpSourceList? = null

    override fun collectPatterns(grammar: Grammar, out: RegExpSourceList) = out.push(match)

    override fun compileAG(grammar: Grammar, endRegexSource: String?, allowA: Boolean, allowG: Boolean): CompiledRule =
        (cached ?: RegExpSourceList().also { collectPatterns(grammar, it); cached = it }).compileAG(allowA, allowG)
}

class IncludeOnlyRule(id: Int, name: String?, contentName: String?, patterns: CompiledPatterns) : Rule(id, name, contentName) {
    val patterns: IntArray = patterns.patterns
    val hasMissingPatterns: Boolean = patterns.hasMissingPatterns
    private var cached: RegExpSourceList? = null

    override fun collectPatterns(grammar: Grammar, out: RegExpSourceList) {
        for (pattern in patterns) grammar.getRule(pattern).collectPatterns(grammar, out)
    }

    override fun compileAG(grammar: Grammar, endRegexSource: String?, allowA: Boolean, allowG: Boolean): CompiledRule =
        (cached ?: RegExpSourceList().also { collectPatterns(grammar, it); cached = it }).compileAG(allowA, allowG)
}

class BeginEndRule(
    id: Int,
    name: String?,
    contentName: String?,
    begin: String,
    val beginCaptures: List<CaptureRule?>,
    end: String?,
    val endCaptures: List<CaptureRule?>,
    val applyEndPatternLast: Boolean,
    patterns: CompiledPatterns,
) : Rule(id, name, contentName) {
    private val begin = RegExpSource(begin, id)
    // An end missing or empty never matches, as vscode-textmate reads it (`end ? end : '\uFFFF'`).
    private val end = RegExpSource(end?.takeIf { it.isNotEmpty() } ?: "\uFFFF", END_RULE_ID)
    val endHasBackReferences: Boolean = this.end.hasBackReferences
    val patterns: IntArray = patterns.patterns
    val hasMissingPatterns: Boolean = patterns.hasMissingPatterns
    private var cached: RegExpSourceList? = null

    fun getEndWithResolvedBackReferences(line: String, captures: Array<Capture>): String = end.resolveBackReferences(line, captures)

    override fun collectPatterns(grammar: Grammar, out: RegExpSourceList) = out.push(begin)

    override fun compileAG(grammar: Grammar, endRegexSource: String?, allowA: Boolean, allowG: Boolean): CompiledRule = cachedPatterns(grammar, endRegexSource).compileAG(allowA, allowG)

    private fun cachedPatterns(grammar: Grammar, endRegexSource: String?): RegExpSourceList {
        val list = cached ?: RegExpSourceList().also { list ->
            for (pattern in patterns) grammar.getRule(pattern).collectPatterns(grammar, list)
            val endSource = if (end.hasBackReferences) end.clone() else end
            if (applyEndPatternLast) list.push(endSource) else list.unshift(endSource)
            cached = list
        }
        if (end.hasBackReferences) {
            if (applyEndPatternLast) list.setSource(list.length - 1, endRegexSource!!) else list.setSource(0, endRegexSource!!)
        }
        return list
    }
}

class BeginWhileRule(
    id: Int,
    name: String?,
    contentName: String?,
    begin: String,
    val beginCaptures: List<CaptureRule?>,
    whileSource: String,
    val whileCaptures: List<CaptureRule?>,
    patterns: CompiledPatterns,
) : Rule(id, name, contentName) {
    private val begin = RegExpSource(begin, id)
    private val condition = RegExpSource(whileSource, WHILE_RULE_ID)
    val whileHasBackReferences: Boolean = condition.hasBackReferences
    val patterns: IntArray = patterns.patterns
    val hasMissingPatterns: Boolean = patterns.hasMissingPatterns
    private var cached: RegExpSourceList? = null
    private var cachedWhile: RegExpSourceList? = null

    fun getWhileWithResolvedBackReferences(line: String, captures: Array<Capture>): String = condition.resolveBackReferences(line, captures)

    override fun collectPatterns(grammar: Grammar, out: RegExpSourceList) = out.push(begin)

    override fun compileAG(grammar: Grammar, endRegexSource: String?, allowA: Boolean, allowG: Boolean): CompiledRule =
        (cached ?: RegExpSourceList().also { list -> for (pattern in patterns) grammar.getRule(pattern).collectPatterns(grammar, list); cached = list }).compileAG(allowA, allowG)

    fun compileWhileAG(endRegexSource: String?, allowA: Boolean, allowG: Boolean): CompiledRule {
        val list = cachedWhile ?: RegExpSourceList().also { it.push(if (condition.hasBackReferences) condition.clone() else condition); cachedWhile = it }
        if (condition.hasBackReferences) list.setSource(0, endRegexSource ?: "\uFFFF")
        return list.compileAG(allowA, allowG)
    }
}

/** A rule's patterns, as their rule ids, and whether any it named could not be found. */
class CompiledPatterns(val patterns: IntArray, val hasMissingPatterns: Boolean)

/**
 * One regular expression of a grammar's, with what VS Code does to it before compiling: `\z` made `$(?!\n)(?<!\n)`, and
 * `\A` and `\G` each kept or made unmatchable depending on whether the search starts at the line's start and at the
 * last match's end, four variants kept.
 */
class RegExpSource(source: String, val ruleId: Int) {
    var source: String
        private set
    val hasAnchor: Boolean
    val hasBackReferences: Boolean
    private var anchorCache: Array<String>? = null

    init {
        var anchor = false
        val parts = StringBuilder()
        var last = 0
        var i = 0
        while (i < source.length) {
            if (source[i] == '\\' && i + 1 < source.length) {
                val next = source[i + 1]
                if (next == 'z') {
                    parts.append(source, last, i).append("$(?!\\n)(?<!\\n)")
                    last = i + 2
                } else if (next == 'A' || next == 'G') {
                    anchor = true
                }
                i++
            }
            i++
        }
        this.source = if (last == 0) source else parts.append(source, last, source.length).toString()
        hasAnchor = anchor
        hasBackReferences = BACK_REFERENCE.containsMatchIn(this.source)
    }

    fun clone(): RegExpSource = RegExpSource(source, ruleId)

    fun setSource(newSource: String) {
        if (source == newSource) return
        source = newSource
        anchorCache = null
    }

    /** This expression with each `\n` back-reference replaced by what that capture took, escaped. */
    fun resolveBackReferences(line: String, captures: Array<Capture>): String {
        val texts = captures.map { line.substring(it.start.coerceIn(0, line.length), it.end.coerceIn(0, line.length)) }
        return BACK_REFERENCE.replace(source) { match -> escapeRegExpCharacters(texts.getOrNull(match.groupValues[1].toInt()) ?: "") }
    }

    private fun buildAnchorCache(): Array<String> {
        val a0g0 = StringBuilder(source.length)
        val a0g1 = StringBuilder(source.length)
        val a1g0 = StringBuilder(source.length)
        val a1g1 = StringBuilder(source.length)
        var i = 0
        while (i < source.length) {
            val c = source[i]
            a0g0.append(c); a0g1.append(c); a1g0.append(c); a1g1.append(c)
            if (c == '\\' && i + 1 < source.length) {
                val next = source[i + 1]
                when (next) {
                    'A' -> { a0g0.append('\uFFFF'); a0g1.append('\uFFFF'); a1g0.append('A'); a1g1.append('A') }
                    'G' -> { a0g0.append('\uFFFF'); a0g1.append('G'); a1g0.append('\uFFFF'); a1g1.append('G') }
                    else -> { a0g0.append(next); a0g1.append(next); a1g0.append(next); a1g1.append(next) }
                }
                i++
            }
            i++
        }
        return arrayOf(a0g0.toString(), a0g1.toString(), a1g0.toString(), a1g1.toString())
    }

    fun resolveAnchors(allowA: Boolean, allowG: Boolean): String {
        if (!hasAnchor) return source
        val cache = anchorCache ?: buildAnchorCache().also { anchorCache = it }
        return cache[(if (allowA) 2 else 0) + (if (allowG) 1 else 0)]
    }
}

/** A rule's expressions, compiled together into a scanner per anchor variant, as they are first needed. */
class RegExpSourceList {
    private val items = ArrayList<RegExpSource>()
    private var hasAnchors = false
    // The scanner without anchors, then one per anchor variant.
    private var compiled = arrayOfNulls<CompiledRule>(5)

    /**
     * The scanners made for each text an end or while expression with back-references took, the last used last, at most
     * [KEPT]: YAML's ends take their line's indentation, which goes back and forth between a few, and each set compiled
     * anew took a third of the time a file was read in.
     */
    private val bySource = LinkedHashMap<String, Array<CompiledRule?>>()

    val length: Int get() = items.size

    fun push(item: RegExpSource) {
        items += item
        hasAnchors = hasAnchors || item.hasAnchor
    }

    fun unshift(item: RegExpSource) {
        items.add(0, item)
        hasAnchors = hasAnchors || item.hasAnchor
    }

    /** Gives the one expression with back-references, at [index], the text it is now. */
    fun setSource(index: Int, source: String) {
        if (items[index].source == source) return
        bySource.remove(items[index].source)
        bySource[items[index].source] = compiled
        compiled = bySource.remove(source) ?: arrayOfNulls(5)
        if (bySource.size > KEPT) bySource.remove(bySource.keys.first())
        items[index].setSource(source)
    }

    fun compile(): CompiledRule = compiled[0] ?: CompiledRule(items.map { it.source }, items.map { it.ruleId }.toIntArray()).also { compiled[0] = it }

    fun compileAG(allowA: Boolean, allowG: Boolean): CompiledRule {
        if (!hasAnchors) return compile()
        val index = 1 + (if (allowA) 2 else 0) + (if (allowG) 1 else 0)
        return compiled[index] ?: CompiledRule(items.map { it.resolveAnchors(allowA, allowG) }, items.map { it.ruleId }.toIntArray()).also { compiled[index] = it }
    }

    private companion object {
        const val KEPT = 16
    }
}

/** A scanner over a rule's expressions, and which rule each expression is. */
class CompiledRule(val regExps: List<String>, val rules: IntArray) {
    private val scanner = OnigScanner(regExps)

    /** The first match from [position] in [line]: the rule it is, and its captures. */
    fun findNextMatch(line: OnigString, position: Int): Pair<Int, Array<Capture>>? {
        val result = scanner.findNextMatch(line, position) ?: return null
        return rules[result.index] to result.captures
    }
}
