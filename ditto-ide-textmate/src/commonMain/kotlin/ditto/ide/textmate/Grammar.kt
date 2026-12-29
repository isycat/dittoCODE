package ditto.ide.textmate

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlin.time.TimeSource

/** Grammars by scope name, as VS Code's registry holds them, with the theme every grammar's tokens are styled by. */
class Registry(var theme: TextMateTheme, private val load: (String) -> Map<String, Any?>?, private val injectionsOf: (String) -> List<String> = { emptyList() }) {
    private val raw = HashMap<String, Map<String, Any?>?>()
    private val grammars = HashMap<String, Grammar>()
    private val rawLock = SynchronizedObject()
    private val grammarsLock = SynchronizedObject()

    /** The raw grammar for [scope], read the first time it is asked for. */
    fun lookup(scope: String): Map<String, Any?>? = synchronized(rawLock) { raw.getOrPut(scope) { load(scope) } }

    fun injections(scope: String): List<String> = injectionsOf(scope)

    /** The grammar for [scope], [embeddedLanguages] giving the language ids its embedded scopes stand for. */
    fun grammar(scope: String, initialLanguage: Int = 1, embeddedLanguages: Map<String, Int> = emptyMap()): Grammar? = synchronized(grammarsLock) {
        grammars[scope] ?: lookup(scope)?.let { Grammar(scope, it, initialLanguage, embeddedLanguages, this) }?.also { grammars[scope] = it }
    }
}

/**
 * A TextMate grammar as VS Code's tokenizer runs it (vscode-textmate 9.3's `Grammar`, `_tokenizeString` and their
 * helpers, ported step for step): each line read from the state the line before left, the rule stack pushed and popped
 * as patterns begin and end, captures scoped and re-tokenized, injections matched against the scopes in force, and
 * each token's style looked up in the registry's theme as its scopes are pushed.
 */
class Grammar internal constructor(
    private val rootScopeName: String,
    rawGrammar: Map<String, Any?>,
    initialLanguage: Int,
    embeddedLanguages: Map<String, Int>,
    private val registry: Registry,
) {
    private val grammar: Map<String, Any?> = withRepository(rawGrammar, null)
    private val rules = ArrayList<Rule?>().apply { add(null) }
    private val ruleIds = HashMap<Identity, Int>()
    private val includedGrammars = HashMap<String, Map<String, Any?>>()
    private var rootId = -1
    private var injections: List<Injection>? = null
    private val defaultAttributes = BasicScopeAttributes(initialLanguage, StandardTokenType.OTHER)
    private val embedded = embeddedLanguages.entries.sortedByDescending { it.key }
    private val basicAttributes = HashMap<String, BasicScopeAttributes>()

    // Rules are compiled as lines ask for them and states are marked as they are read, so one line is read at a time.
    private val reading = SynchronizedObject()

    /** What a line's time is measured by. */
    internal var clock: TimeSource = TimeSource.Monotonic

    val theme: TextMateTheme get() = registry.theme

    fun getRule(id: Int): Rule = rules[id]!!

    /** The rule [id], or null while it is still being made (a rule including itself). */
    internal fun ruleOrNull(id: Int): Rule? = rules[id]

    fun registerRule(make: (Int) -> Rule): Rule {
        val id = reserveRule()
        return make(id).also { setRule(id, it) }
    }

    /** The id of a rule about to be made, taken before the rules it holds are made: one of them may be itself. */
    internal fun reserveRule(): Int {
        rules += null
        return rules.size - 1
    }

    /** Gives the reserved [id] its [rule]. */
    internal fun setRule(id: Int, rule: Rule) {
        rules[id] = rule
    }

    /** [scope]'s grammar as this one includes it, its `$base` this one's. */
    fun externalGrammar(scope: String, repository: Map<String, Any?>?): Map<String, Any?>? {
        includedGrammars[scope]?.let { return it }
        val raw = registry.lookup(scope) ?: return null
        @Suppress("UNCHECKED_CAST")
        val base = repository?.get("\$base") as Map<String, Any?>?
        return withRepository(raw, base).also { includedGrammars[scope] = it }
    }

    internal fun ruleIdOf(desc: Any): Int? = ruleIds[Identity(desc)]
    internal fun setRuleId(desc: Any, id: Int) {
        ruleIds[Identity(desc)] = id
    }

    fun scopeAttributes(scope: String?): BasicScopeAttributes {
        if (scope == null) return BasicScopeAttributes.NULL
        return basicAttributes.getOrPut(scope) {
            val language = embedded.firstOrNull { (prefix, _) -> scope == prefix || (scope.startsWith(prefix) && scope[prefix.length] == '.') }?.value ?: 0
            BasicScopeAttributes(language, StandardTokenType.of(scope))
        }
    }

    fun getInjections(): List<Injection> {
        injections?.let { return it }
        val result = ArrayList<Injection>()
        val root = grammar
        @Suppress("UNCHECKED_CAST")
        (root["injections"] as? Map<String, Any?>)?.let { declared ->
            for ((selector, rule) in declared) addInjections(result, selector, rule as Map<String, Any?>, root)
        }
        for (scope in registry.injections(rootScopeName)) {
            val external = externalGrammar(scope, null) ?: continue
            val selector = external["injectionSelector"] as? String ?: continue
            addInjections(result, selector, external, external)
        }
        result.sortBy { it.priority }
        injections = result
        return result
    }

    @Suppress("UNCHECKED_CAST")
    private fun addInjections(out: MutableList<Injection>, selector: String, rule: Map<String, Any?>, owner: Map<String, Any?>) {
        val matchers = Matchers.create(selector, ::nameMatcher)
        val ruleId = RuleFactory.compiledRuleId(rule, this, owner["repository"] as Map<String, Any?>)
        for (matcher in matchers) out += Injection(selector, matcher.matcher, ruleId, matcher.priority)
    }

    /**
     * Reads [line] from [previous] (null for the first line), giving its tokens' starts and styles, and the state after.
     * May be called from any thread: a line asked for while another is read waits for it.
     */
    fun tokenizeLine(line: String, previous: StateStack?, timeLimitMillis: Long = 0): LineResult = synchronized(reading) {
        if (rootId == -1) {
            @Suppress("UNCHECKED_CAST")
            rootId = RuleFactory.compiledRuleId((grammar["repository"] as Map<String, Any?>)["\$self"]!!, this, grammar["repository"] as Map<String, Any?>)
            getInjections()
        }
        val first: Boolean
        var state: StateStack
        if (previous == null || previous === StateStack.NULL) {
            first = true
            val defaults = theme.defaults
            val defaultMetadata = EncodedTokenAttributes.set(0, defaultAttributes.languageId, defaultAttributes.tokenType, null, defaults.fontStyle, defaults.foregroundId, defaults.backgroundId)
            val rootName = getRule(rootId).getName(null, null)
            val scopes = if (rootName != null) AttributedScopeStack.createRootAndLookUpScopeName(rootName, defaultMetadata, this) else AttributedScopeStack.createRoot("unknown", defaultMetadata)
            state = StateStack(null, rootId, -1, -1, false, null, scopes, scopes)
        } else {
            first = false
            state = previous
            state.reset()
        }
        val text = line + "\n"
        val onig = OnigString(text)
        val tokens = LineTokens(text)
        val result = Tokenizer(this, clock).tokenize(onig, first, 0, state, tokens, true, timeLimitMillis)
        LineResult(tokens.binaryResult(result.stack, text.length), result.stack, result.stoppedEarly)
    }

    /**
     * Reads [line] as [tokenizeLine] does, giving each token's start and the scopes in force over it, and whether it took
     * longer than [timeLimitMillis] (0 for no limit) and stopped.
     */
    fun tokenizeLineScopes(line: String, previous: StateStack?, timeLimitMillis: Long = 0): ScopedLine = synchronized(reading) {
        // The rules are compiled as the first line is read.
        if (rootId == -1) tokenizeLine("", null)
        val first = previous == null || previous === StateStack.NULL
        val state = if (first) initialState() else previous!!.also { it.reset() }
        val text = line + "\n"
        val tokens = LineTokens(text, withScopes = true)
        val result = Tokenizer(this, clock).tokenize(OnigString(text), first, 0, state, tokens, true, timeLimitMillis)
        ScopedLine(tokens.scopedResult(result.stack, text.length), result.stack, result.stoppedEarly)
    }

    /** A line's tokens, each its start and the scopes in force over it, the state the next begins in, and whether it stopped short. */
    class ScopedLine(val tokens: List<Pair<Int, AttributedScopeStack?>>, val state: StateStack, val stoppedEarly: Boolean)

    private fun initialState(): StateStack {
        val defaults = theme.defaults
        val defaultMetadata = EncodedTokenAttributes.set(0, defaultAttributes.languageId, defaultAttributes.tokenType, null, defaults.fontStyle, defaults.foregroundId, defaults.backgroundId)
        val rootName = getRule(rootId).getName(null, null)
        val scopes = if (rootName != null) AttributedScopeStack.createRootAndLookUpScopeName(rootName, defaultMetadata, this) else AttributedScopeStack.createRoot("unknown", defaultMetadata)
        return StateStack(null, rootId, -1, -1, false, null, scopes, scopes)
    }

    /** A line's tokens, as `[start, metadata]` pairs, and the state the next line begins in. */
    class LineResult(val tokens: IntArray, val state: StateStack, val stoppedEarly: Boolean)

    companion object {
        /** Whether every one of [identifiers] matches, in order, among [scopes]. */
        fun nameMatcher(identifiers: List<String>, scopes: List<String>): Boolean {
            if (scopes.size < identifiers.size) return false
            var at = 0
            return identifiers.all { identifier ->
                for (i in at until scopes.size) {
                    if (scopesAreMatching(scopes[i], identifier)) {
                        at = i + 1
                        return@all true
                    }
                }
                false
            }
        }

        private fun scopesAreMatching(scope: String?, identifier: String): Boolean {
            if (scope == null) return false
            if (scope == identifier) return true
            return scope.length > identifier.length && scope.startsWith(identifier) && scope[identifier.length] == '.'
        }

        @Suppress("UNCHECKED_CAST")
        private fun withRepository(raw: Map<String, Any?>, base: Map<String, Any?>?): Map<String, Any?> {
            val grammar = LinkedHashMap(raw)
            val repository = LinkedHashMap((raw["repository"] as? Map<String, Any?>) ?: emptyMap())
            val self = linkedMapOf<String, Any?>("patterns" to raw["patterns"], "name" to raw["scopeName"])
            repository["\$self"] = self
            repository["\$base"] = base ?: self
            grammar["repository"] = repository
            return grammar
        }
    }
}

/** An injection: patterns a grammar adds wherever [matcher] matches the scopes in force, ahead of or behind the others. */
class Injection(val selector: String, val matcher: (List<String>) -> Boolean, val ruleId: Int, val priority: Int)

/** What a scope says of itself before any theme: the language it is (embedded ones) and its kind of token. */
class BasicScopeAttributes(val languageId: Int, val tokenType: Int) {
    companion object {
        val NULL = BasicScopeAttributes(0, 0)
    }
}

object StandardTokenType {
    const val OTHER = 0
    const val COMMENT = 1
    const val STRING = 2
    const val REGEX = 3
    const val NOT_SET = 8
    private val TYPE = Regex("""\b(comment|string|regex|meta\.embedded)\b""")

    fun of(scope: String): Int {
        val match = TYPE.find(scope) ?: return NOT_SET
        return when (match.groupValues[1]) {
            "comment" -> COMMENT
            "string" -> STRING
            "regex" -> REGEX
            else -> OTHER
        }
    }
}

/** A token's language, kind, font style and colours packed in one int, as VS Code's tokens carry them. */
object EncodedTokenAttributes {
    fun languageId(v: Int) = v and 0xFF
    fun tokenType(v: Int) = (v and 0x300) ushr 8
    fun fontStyle(v: Int) = (v and 0x7800) ushr 11
    fun foreground(v: Int) = (v and 0xFF8000) ushr 15
    fun background(v: Int) = (v.toLong() and 0xFF000000L).toInt() ushr 24

    fun set(v: Int, languageId: Int, tokenType: Int, balanced: Boolean?, fontStyle: Int, foreground: Int, background: Int): Int {
        var language = languageId(v)
        var type = tokenType(v)
        var brackets = if ((v and 0x400) != 0) 1 else 0
        var style = fontStyle(v)
        var fg = foreground(v)
        var bg = background(v)
        if (languageId != 0) language = languageId
        if (tokenType != StandardTokenType.NOT_SET) type = tokenType
        if (balanced != null) brackets = if (balanced) 1 else 0
        if (fontStyle != FontStyle.NOT_SET) style = fontStyle
        if (foreground != 0) fg = foreground
        if (background != 0) bg = background
        return language or (type shl 8) or (brackets shl 10) or (style shl 11) or (fg shl 15) or (bg shl 24)
    }
}

/** The scopes in force, each with the token attributes the theme gives the stack down to it. */
class AttributedScopeStack(val parent: AttributedScopeStack?, val scopePath: ScopeStack, val tokenAttributes: Int) {
    val scopeName: String get() = scopePath.scopeName

    fun scopeNames(): List<String> = scopePath.segments()

    fun pushAttributed(scopePath: String?, grammar: Grammar): AttributedScopeStack {
        if (scopePath == null) return this
        if (' ' !in scopePath) return push(this, scopePath, grammar)
        var result = this
        for (scope in scopePath.split(' ')) result = push(result, scope, grammar)
        return result
    }

    override fun equals(other: Any?): Boolean {
        var a: AttributedScopeStack? = this
        var b = other as? AttributedScopeStack ?: return false
        while (true) {
            if (a === b) return true
            if (a == null) return false
            if (a.scopeName != b.scopeName || a.tokenAttributes != b.tokenAttributes) return false
            a = a.parent
            b = b.parent ?: return a == null
        }
    }

    override fun hashCode(): Int = scopeName.hashCode() * 31 + tokenAttributes

    companion object {
        fun createRoot(scope: String, metadata: Int) = AttributedScopeStack(null, ScopeStack(null, scope), metadata)

        fun createRootAndLookUpScopeName(scope: String, metadata: Int, grammar: Grammar): AttributedScopeStack {
            val attributes = grammar.scopeAttributes(scope)
            val path = ScopeStack(null, scope)
            val style = grammar.theme.match(path)
            return AttributedScopeStack(null, path, merge(metadata, attributes, style))
        }

        private fun push(target: AttributedScopeStack, scope: String, grammar: Grammar): AttributedScopeStack {
            val attributes = grammar.scopeAttributes(scope)
            val path = target.scopePath.push(scope)
            val style = grammar.theme.match(path)
            return AttributedScopeStack(target, path, merge(target.tokenAttributes, attributes, style))
        }

        fun merge(existing: Int, basic: BasicScopeAttributes, style: StyleAttributes?): Int =
            EncodedTokenAttributes.set(existing, basic.languageId, basic.tokenType, null, style?.fontStyle ?: FontStyle.NOT_SET, style?.foregroundId ?: 0, style?.backgroundId ?: 0)
    }
}

/**
 * Where a line's reading stands: the rules pushed, each with where it was entered and anchored, the end pattern it
 * waits for (its back-references resolved), and the scopes in force. Two states are equal when the same rules wait
 * for the same ends with the same scopes, which is when a line read anew stands as it did.
 */
class StateStack(
    val parent: StateStack?,
    val ruleId: Int,
    private var enterPos: Int,
    private var anchorPos: Int,
    val beginRuleCapturedEOL: Boolean,
    val endRule: String?,
    val nameScopesList: AttributedScopeStack?,
    val contentNameScopesList: AttributedScopeStack?,
) {
    val depth: Int = (parent?.depth ?: 0) + 1

    fun getEnterPos() = enterPos
    fun getAnchorPos() = anchorPos

    fun reset() {
        var element: StateStack? = this
        while (element != null) {
            element.enterPos = -1
            element.anchorPos = -1
            element = element.parent
        }
    }

    fun pop(): StateStack? = parent
    fun safePop(): StateStack = parent ?: this

    fun push(ruleId: Int, enterPos: Int, anchorPos: Int, beginRuleCapturedEOL: Boolean, endRule: String?, nameScopesList: AttributedScopeStack?, contentNameScopesList: AttributedScopeStack?) =
        StateStack(this, ruleId, enterPos, anchorPos, beginRuleCapturedEOL, endRule, nameScopesList, contentNameScopesList)

    fun getRule(grammar: Grammar): Rule = grammar.getRule(ruleId)

    fun withContentNameScopesList(list: AttributedScopeStack?): StateStack =
        if (contentNameScopesList === list) this else parent!!.push(ruleId, enterPos, anchorPos, beginRuleCapturedEOL, endRule, nameScopesList, list)

    fun withEndRule(end: String): StateStack =
        if (endRule == end) this else StateStack(parent, ruleId, enterPos, anchorPos, beginRuleCapturedEOL, end, nameScopesList, contentNameScopesList)

    fun hasSameRuleAs(other: StateStack): Boolean {
        var element: StateStack? = this
        while (element != null && element.enterPos == other.enterPos) {
            if (element.ruleId == other.ruleId) return true
            element = element.parent
        }
        return false
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StateStack) return false
        if (!structurallyEqual(this, other)) return false
        return contentNameScopesList == other.contentNameScopesList || (contentNameScopesList == null && other.contentNameScopesList == null)
    }

    override fun hashCode(): Int = depth * 31 + ruleId

    companion object {
        val NULL = StateStack(null, 0, 0, 0, false, null, null, null)

        private fun structurallyEqual(first: StateStack?, second: StateStack?): Boolean {
            var a = first
            var b = second
            while (true) {
                if (a === b) return true
                if (a == null || b == null) return false
                if (a.depth != b.depth || a.ruleId != b.ruleId || a.endRule != b.endRule) return false
                a = a.parent
                b = b.parent
            }
        }
    }
}

/** A line's tokens as they are made, merged where neighbours carry the same attributes. */
class LineTokens(lineText: String, private val withScopes: Boolean = false) {
    private val mergeEqual = !containsRtl(lineText)
    private val binary = IntArrayList()
    private var lastTokenEndIndex = 0

    /** Each token's start and its scopes, as `tokenizeLine` gives them, where [withScopes] asks for them. */
    private val scoped = ArrayList<Pair<Int, AttributedScopeStack?>>()

    fun produce(stack: StateStack, endIndex: Int) = produceFromScopes(stack.contentNameScopesList, endIndex)

    fun produceFromScopes(scopes: AttributedScopeStack?, endIndex: Int) {
        if (lastTokenEndIndex >= endIndex) return
        if (withScopes) {
            scoped += lastTokenEndIndex to scopes
            lastTokenEndIndex = endIndex
            return
        }
        val metadata = scopes?.tokenAttributes ?: 0
        if (mergeEqual && binary.size > 0 && binary[binary.size - 1] == metadata) {
            lastTokenEndIndex = endIndex
            return
        }
        binary.add(lastTokenEndIndex)
        binary.add(metadata)
        lastTokenEndIndex = endIndex
    }

    fun scopedResult(stack: StateStack, lineLength: Int): List<Pair<Int, AttributedScopeStack?>> {
        if (scoped.isNotEmpty() && scoped.last().first == lineLength - 1) scoped.removeAt(scoped.lastIndex)
        if (scoped.isEmpty()) scoped += 0 to stack.contentNameScopesList
        return scoped
    }

    fun binaryResult(stack: StateStack, lineLength: Int): IntArray {
        if (binary.size > 0 && binary[binary.size - 2] == lineLength - 1) binary.removeLast(2)
        if (binary.size == 0) {
            lastTokenEndIndex = -1
            produce(stack, lineLength)
            binary[binary.size - 2] = 0
        }
        return binary.toArray()
    }

    private companion object {
        val RTL = Regex("[־׀׃׆א-״؈؋؍؛-ي٭-ٯٱ-ەۥۦۮۯۺ-ܐܒ-ܯݍ-ޥޱ-ߪߴߵߺ߾-ࠕࠚࠤࠨ࠰-ࡘ࡞-ࢎࢠ-ࣉ‏יִײַ-ﬨשׁ-ﴽﵐ-ﷇﷰ-﷼ﹰ-ﻼ]|\uD802[\uDC00-\uDD1B\uDD20-\uDE00\uDE10-\uDE35\uDE40-\uDEE4\uDEEB-\uDF35\uDF40-\uDFFF]|\uD803[\uDC00-\uDD23\uDE80-\uDEA9\uDEAD-\uDF45\uDF51-\uDF81\uDF86-\uDFF6]|\uD83A[\uDC00-\uDCCF\uDD00-\uDD43\uDD4B-\uDFFF]|\uD83B[\uDC00-\uDEBB]")

        fun containsRtl(text: String): Boolean = text.any { it.code >= 0x5BE } && RTL.containsMatchIn(text)
    }
}

/** A growing list of ints. */
internal class IntArrayList {
    private var data = IntArray(16)
    var size = 0
        private set

    fun add(value: Int) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }

    operator fun get(index: Int): Int = data[index]
    operator fun set(index: Int, value: Int) {
        data[index] = value
    }

    fun removeLast(count: Int) {
        size -= count
    }

    fun toArray(): IntArray = data.copyOf(size)
}

/** Builds a grammar's rules from its raw description, as vscode-textmate's `RuleFactory`. */
internal object RuleFactory {
    private fun createCaptureRule(grammar: Grammar, name: String?, contentName: String?, retokenize: Int): CaptureRule =
        grammar.registerRule { id -> CaptureRule(id, name, contentName, retokenize) } as CaptureRule

    /** A rule to make: its description, in [grammar], with the [repository] its includes name rules of. */
    private class Asked(val desc: Any, val grammar: Grammar, val repository: Map<String, Any?>)

    fun compiledRuleId(desc: Any, grammar: Grammar, repository: Map<String, Any?>): Int =
        grammar.ruleIdOf(desc) ?: compiled(Asked(desc, grammar, repository))

    /**
     * Makes a rule and, first, every rule it holds. A large grammar's rules hold each other a thousand deep (C++'s), which
     * is more calls than a browser's stack takes, so the calls are kept on the heap ([DeepRecursiveFunction]).
     */
    @Suppress("UNCHECKED_CAST")
    private val compiled = DeepRecursiveFunction<Asked, Int> { asked ->
        val desc = asked.desc
        val grammar = asked.grammar
        val repository = asked.repository
        grammar.ruleIdOf(desc)?.let { return@DeepRecursiveFunction it }
        val rule = desc as Map<String, Any?>
        val id = grammar.reserveRule()
        grammar.setRuleId(desc, id)
        val name = rule["name"] as? String
        val contentName = rule["contentName"] as? String
        grammar.setRule(
            id,
            when {
                rule["match"].let { it != null && it != "" } -> MatchRule(id, name, rule["match"].toString(), compileCaptures(rule["captures"] as? Map<String, Any?>, grammar, repository))
                rule["begin"] == null -> {
                    val repo = (rule["repository"] as? Map<String, Any?>)?.let { LinkedHashMap(repository).apply { putAll(it) } } ?: repository
                    var patterns = rule["patterns"] as? List<Any?>
                    if (patterns == null && rule["include"] != null) patterns = listOf(mapOf("include" to rule["include"]))
                    IncludeOnlyRule(id, name, contentName, compilePatterns(patterns, grammar, repo))
                }
                rule["while"].let { it != null && it != "" } -> BeginWhileRule(
                    id, name, contentName, rule["begin"].toString(),
                    compileCaptures((rule["beginCaptures"] ?: rule["captures"]) as? Map<String, Any?>, grammar, repository),
                    rule["while"].toString(),
                    compileCaptures((rule["whileCaptures"] ?: rule["captures"]) as? Map<String, Any?>, grammar, repository),
                    compilePatterns(rule["patterns"] as? List<Any?>, grammar, repository),
                )
                else -> BeginEndRule(
                    id, name, contentName, rule["begin"].toString(),
                    compileCaptures((rule["beginCaptures"] ?: rule["captures"]) as? Map<String, Any?>, grammar, repository),
                    rule["end"]?.toString(),
                    compileCaptures((rule["endCaptures"] ?: rule["captures"]) as? Map<String, Any?>, grammar, repository),
                    rule["applyEndPatternLast"].let { it == true || it == 1.0 || it == "1" },
                    compilePatterns(rule["patterns"] as? List<Any?>, grammar, repository),
                )
            },
        )
        id
    }

    /** The id of the rule [desc] describes, made where it is not yet: within a rule being made. */
    private suspend fun DeepRecursiveScope<Asked, Int>.idOf(desc: Any, grammar: Grammar, repository: Map<String, Any?>): Int =
        grammar.ruleIdOf(desc) ?: callRecursive(Asked(desc, grammar, repository))

    @Suppress("UNCHECKED_CAST")
    private suspend fun DeepRecursiveScope<Asked, Int>.compileCaptures(captures: Map<String, Any?>?, grammar: Grammar, repository: Map<String, Any?>): List<CaptureRule?> {
        if (captures == null) return emptyList()
        var max = 0
        for (key in captures.keys) key.toIntOrNull()?.let { if (it > max) max = it }
        val out = MutableList<CaptureRule?>(max + 1) { null }
        // In the order JavaScript walks an object's number keys: rising.
        for ((key, value) in captures.entries.sortedBy { it.key.toIntOrNull() ?: Int.MAX_VALUE }) {
            val index = key.toIntOrNull() ?: continue
            val capture = value as? Map<String, Any?> ?: continue
            val retokenize = if (capture["patterns"] != null) idOf(capture, grammar, repository) else 0
            out[index] = createCaptureRule(grammar, capture["name"] as? String, capture["contentName"] as? String, retokenize)
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun DeepRecursiveScope<Asked, Int>.compilePatterns(patterns: List<Any?>?, grammar: Grammar, repository: Map<String, Any?>): CompiledPatterns {
        val out = ArrayList<Int>()
        if (patterns != null) for (item in patterns) {
            val pattern = item as? Map<String, Any?> ?: continue
            var ruleId = -1
            val include = pattern["include"] as? String
            if (include != null) {
                when {
                    include == "\$base" || include == "\$self" -> repository[include]?.let { ruleId = idOf(it, grammar, repository) }
                    include.startsWith("#") -> repository[include.substring(1)]?.let { ruleId = idOf(it, grammar, repository) }
                    else -> {
                        val hash = include.indexOf('#')
                        val scope = if (hash < 0) include else include.substring(0, hash)
                        val ruleName = if (hash < 0) null else include.substring(hash + 1)
                        val external = grammar.externalGrammar(scope, repository)
                        if (external != null) {
                            val externalRepository = external["repository"] as Map<String, Any?>
                            if (ruleName != null) {
                                externalRepository[ruleName]?.let { ruleId = idOf(it, grammar, externalRepository) }
                            } else {
                                ruleId = idOf(externalRepository["\$self"]!!, grammar, externalRepository)
                            }
                        }
                    }
                }
            } else {
                ruleId = idOf(pattern, grammar, repository)
            }
            if (ruleId != -1) {
                val rule = grammar.ruleOrNull(ruleId)
                val missing = when (rule) {
                    is IncludeOnlyRule -> rule.hasMissingPatterns && rule.patterns.isEmpty()
                    is BeginEndRule -> rule.hasMissingPatterns && rule.patterns.isEmpty()
                    is BeginWhileRule -> rule.hasMissingPatterns && rule.patterns.isEmpty()
                    else -> false
                }
                if (missing) continue
                out += ruleId
            }
        }
        return CompiledPatterns(out.toIntArray(), (patterns?.size ?: 0) != out.size)
    }
}

/** Scope selectors, as injections and themes write them (`L:source.js -comment`), made into tests of a scope list. */
object Matchers {
    class WithPriority(val matcher: (List<String>) -> Boolean, val priority: Int)

    private val TOKEN = Regex("""([LR]:|[\w.:][\w.:\-]*|[,|\-()])""")
    private fun isIdentifier(token: String?): Boolean = token != null && Regex("""[\w.:]+""").containsMatchIn(token)

    fun create(selector: String, matchesName: (List<String>, List<String>) -> Boolean): List<WithPriority> {
        val results = ArrayList<WithPriority>()
        val tokens = TOKEN.findAll(selector).map { it.value }.iterator()
        var token: String? = if (tokens.hasNext()) tokens.next() else null
        fun next() {
            token = if (tokens.hasNext()) tokens.next() else null
        }

        lateinit var parseConjunction: () -> ((List<String>) -> Boolean)
        fun parseOperand(): ((List<String>) -> Boolean)? {
            if (token == "-") {
                next()
                val expression = parseOperand()
                return { scopes -> expression != null && !expression(scopes) }
            }
            if (token == "(") {
                next()
                val expressions = ArrayList<(List<String>) -> Boolean>()
                var matcher: ((List<String>) -> Boolean)? = parseConjunction()
                while (matcher != null) {
                    expressions += matcher
                    if (token == "|" || token == ",") {
                        do next() while (token == "|" || token == ",")
                    } else {
                        break
                    }
                    matcher = parseConjunction()
                }
                if (token == ")") next()
                return { scopes -> expressions.any { it(scopes) } }
            }
            if (isIdentifier(token)) {
                val identifiers = ArrayList<String>()
                do {
                    identifiers += token!!
                    next()
                } while (isIdentifier(token))
                return { scopes -> matchesName(identifiers, scopes) }
            }
            return null
        }
        parseConjunction = {
            val matchers = ArrayList<(List<String>) -> Boolean>()
            var matcher = parseOperand()
            while (matcher != null) {
                matchers += matcher
                matcher = parseOperand()
            }
            val all: (List<String>) -> Boolean = { scopes -> matchers.all { it(scopes) } }
            all
        }

        while (token != null) {
            var priority = 0
            val current = token!!
            if (current.length == 2 && current[1] == ':') {
                priority = when (current[0]) {
                    'R' -> 1
                    'L' -> -1
                    else -> 0
                }
                next()
            }
            val matcher = parseConjunction()
            results += WithPriority(matcher, priority)
            if (token != ",") break
            next()
        }
        return results
    }
}

/** [value] as a key by identity, as a rule's description is: two equal descriptions in different places are two rules. */
private class Identity(val value: Any) {
    override fun equals(other: Any?): Boolean = other is Identity && other.value === value
    override fun hashCode(): Int = identityHash(value)
}
