package ditto.ide.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.Parser
import com.sunnychung.lib.multiplatform.kotlite.SemanticAnalyzer
import com.sunnychung.lib.multiplatform.kotlite.error.ParseException
import com.sunnychung.lib.multiplatform.kotlite.error.SemanticException
import com.sunnychung.lib.multiplatform.kotlite.lexer.Lexer
import com.sunnychung.lib.multiplatform.kotlite.model.ClassDefinition
import com.sunnychung.lib.multiplatform.kotlite.model.CustomFunctionDeclarationNode
import com.sunnychung.lib.multiplatform.kotlite.model.CustomFunctionDefinition
import com.sunnychung.lib.multiplatform.kotlite.model.ExecutionEnvironment
import com.sunnychung.lib.multiplatform.kotlite.model.ExtensionProperty
import com.sunnychung.lib.multiplatform.kotlite.model.FrontendLimits
import com.sunnychung.lib.multiplatform.kotlite.model.FunctionDeclarationNode
import com.sunnychung.lib.multiplatform.kotlite.model.GlobalProperty
import com.sunnychung.lib.multiplatform.kotlite.model.LibraryModule
import com.sunnychung.lib.multiplatform.kotlite.model.ProvidedClassDefinition
import com.sunnychung.lib.multiplatform.kotlite.model.SourcePosition
import com.sunnychung.lib.multiplatform.kotlite.stdlib.AllStdLibModules
import ditto.ide.CodeIntelligence
import ditto.ide.CodeOffer
import ditto.ide.CodeSymbolKind
import ditto.ide.code.CodeMark
import ditto.ide.code.Place
import ditto.ide.code.completionMatches

/**
 * In-process Kotlin/kotl editor intelligence powered directly by `kotl`'s multiplatform lexer, parser, semantic
 * analyzer, and standard library metadata. Works identically on Wasm, Native, and JVM without requiring a JVM K2
 * compiler process.
 */
class KotlIntelligence(
    private val filename: String = "script.kotl",
    private val extraModules: List<LibraryModule> = emptyList(),
) : CodeIntelligence {

    private data class MemberEntry(
        val name: String,
        val kind: CodeSymbolKind,
        val receiverType: String,
        val detail: String,
        val signature: String,
        val insert: String,
        val caretAt: Int,
    )

    private data class TopLevelEntry(
        val name: String,
        val kind: CodeSymbolKind,
        val detail: String,
        val signature: String,
        val insert: String,
        val caretAt: Int,
        val priority: Int,
    )

    private data class LocalDecl(
        val name: String,
        val kind: CodeSymbolKind,
        val typeName: String?,
        val detail: String,
        val signature: String,
        val insert: String,
        val caretAt: Int,
        val ownerClass: String? = null,
    )

    private val baseEnvironment: ExecutionEnvironment by lazy {
        ExecutionEnvironment().apply {
            install(AllStdLibModules {})
            for (module in extraModules) install(module)
        }
    }

    private class StdlibCatalog(
        val topLevel: List<TopLevelEntry>,
        val membersByType: Map<String, List<MemberEntry>>,
        val allMembers: List<MemberEntry>,
        val supertypes: Map<String, Set<String>>,
        val docsByName: Map<String, String>,
    )

    private val catalog: StdlibCatalog by lazy { buildCatalog() }

    override fun diagnose(text: String): List<CodeMark> {
        if (text.isBlank()) return emptyList()
        return try {
            val ast = Parser(Lexer(filename, text), limits(text.length)).script()
            val env = baseEnvironment.forProgram()
            SemanticAnalyzer(ast, env).analyze()
            emptyList()
        } catch (e: ParseException) {
            listOf(markFromPosition(text, e.position ?: SourcePosition.NONE, e.detail.ifBlank { e.message ?: "Syntax error" }))
        } catch (e: SemanticException) {
            listOf(markFromPosition(text, e.position, e.detail.ifBlank { e.message ?: "Semantic error" }))
        } catch (_: Throwable) {
            emptyList()
        }
    }

    override fun complete(text: String, wordStart: Int, offset: Int): List<CodeOffer> {
        val safeStart = wordStart.coerceIn(0, text.length)
        val safeOffset = offset.coerceIn(safeStart, text.length)
        val prefix = text.substring(safeStart, safeOffset)
        val afterDot = safeStart > 0 && text[safeStart - 1] == '.' && !(safeStart > 1 && text[safeStart - 2] == '.')
        val locals = extractBufferDeclarations(text, safeOffset)

        return if (afterDot) {
            completeMembers(text, safeStart - 1, prefix, locals)
        } else {
            completeTopLevel(prefix, locals)
        }
    }

    override fun documentation(text: String, offset: Int): String? {
        if (text.isEmpty()) return null
        val idx = offset.coerceIn(0, text.lastIndex)
        val probe = if (isWordChar(text[idx])) idx else if (idx > 0 && isWordChar(text[idx - 1])) idx - 1 else return null
        var start = probe
        while (start > 0 && isWordChar(text[start - 1])) start--
        var end = probe + 1
        while (end < text.length && isWordChar(text[end])) end++
        val word = text.substring(start, end)
        if (word.isEmpty()) return null

        val locals = extractBufferDeclarations(text, text.length)
        locals.firstOrNull { it.name == word }?.let { return it.signature }
        return catalog.docsByName[word]
    }

    private fun completeMembers(text: String, dotIndex: Int, prefix: String, locals: List<LocalDecl>): List<CodeOffer> {
        val receiverExpr = extractReceiverExpression(text, dotIndex)
        val receiverType = inferReceiverType(receiverExpr, locals)
        val candidates = ArrayList<Pair<Int, CodeOffer>>()
        val seen = HashSet<String>()

        fun addMember(name: String, kind: CodeSymbolKind, detail: String, insert: String, caretAt: Int, tier: Int) {
            if (prefix.isNotEmpty() && !completionMatches(name, prefix)) return
            val key = "$name|$detail"
            if (!seen.add(key)) return
            candidates += (tier * 100 + matchScore(name, prefix)) to CodeOffer(name, kind, detail, insert, caretAt)
        }

        if (receiverType != null) {
            val baseType = normalizeTypeName(receiverType)
            // User-defined class members first.
            for (decl in locals) {
                if (decl.ownerClass == baseType) {
                    addMember(decl.name, decl.kind, decl.detail, decl.insert, decl.caretAt, tier = 0)
                }
            }
            // Stdlib members & extensions for this type and its supertypes.
            val hierarchy = buildList {
                add(baseType)
                catalog.supertypes[baseType]?.let(::addAll)
                if (baseType != "Any") add("Any")
                add("*") // Generic <T> receiver extensions like let, also, apply, run, takeIf.
            }.distinct()
            for ((depth, typeName) in hierarchy.withIndex()) {
                val baseTier = if (typeName == "*" || typeName == "Any") 4 else minOf(2, depth)
                catalog.membersByType[typeName]?.forEach { member ->
                    val tier = if (prefix.isEmpty() && member.name in COMMON_MEMBERS && baseTier <= 2) 0 else baseTier
                    addMember(member.name, member.kind, member.detail, member.insert, member.caretAt, tier = tier)
                }
            }
        } else {
            // Unknown receiver type mid-edit: offer user class members + deduplicated stdlib members so dot completion stays helpful.
            for (decl in locals) {
                if (decl.ownerClass != null) {
                    addMember(decl.name, decl.kind, decl.detail, decl.insert, decl.caretAt, tier = 1)
                }
            }
            val byName = HashSet<String>()
            for (member in catalog.allMembers) {
                if (prefix.isNotEmpty() && !completionMatches(member.name, prefix)) continue
                if (!byName.add(member.name)) continue
                candidates += (200 + matchScore(member.name, prefix)) to CodeOffer(
                    member.name, member.kind, member.detail, member.insert, member.caretAt,
                )
            }
        }

        return candidates.sortedWith(compareBy<Pair<Int, CodeOffer>> { it.first }.thenBy { it.second.text }).map { it.second }.take(MAX_OFFERS)
    }

    private fun completeTopLevel(prefix: String, locals: List<LocalDecl>): List<CodeOffer> {
        val candidates = ArrayList<Pair<Int, CodeOffer>>()
        val seen = HashSet<String>()

        fun addOffer(offer: CodeOffer, tier: Int) {
            if (prefix.isNotEmpty() && !completionMatches(offer.text, prefix)) return
            val key = "${offer.text}|${offer.kind}|${offer.detail}"
            if (!seen.add(key)) return
            candidates += (tier * 100 + matchScore(offer.text, prefix)) to offer
        }

        // Local variables, parameters, user functions, and user classes in buffer.
        for (decl in locals) {
            if (decl.ownerClass != null) continue
            val tier = when (decl.kind) {
                CodeSymbolKind.LOCAL, CodeSymbolKind.PARAMETER -> 0
                CodeSymbolKind.FUNCTION, CodeSymbolKind.PROPERTY -> 1
                else -> 2
            }
            addOffer(CodeOffer(decl.name, decl.kind, decl.detail, decl.insert, decl.caretAt), tier)
        }

        // Stdlib top-level functions, global properties, and types.
        for (entry in catalog.topLevel) {
            addOffer(CodeOffer(entry.name, entry.kind, entry.detail, entry.insert, entry.caretAt), entry.priority)
        }

        // Language keywords.
        for (kw in KEYWORDS) {
            addOffer(CodeOffer(kw, CodeSymbolKind.KEYWORD, "keyword", kw, kw.length), tier = 5)
        }

        return candidates.sortedWith(compareBy<Pair<Int, CodeOffer>> { it.first }.thenBy { it.second.text }).map { it.second }.take(MAX_OFFERS)
    }

    private fun matchScore(label: String, prefix: String): Int {
        if (prefix.isEmpty()) return 20
        return when {
            label == prefix -> 0
            label.startsWith(prefix) -> 1
            label.startsWith(prefix, ignoreCase = true) -> 2
            else -> 10 + label.indexOf(prefix.first(), ignoreCase = true).coerceAtLeast(0)
        }
    }

    private fun buildCatalog(): StdlibCatalog {
        val topLevel = ArrayList<TopLevelEntry>()
        val membersByType = LinkedHashMap<String, MutableList<MemberEntry>>()
        val allMembers = ArrayList<MemberEntry>()
        val supertypes = LinkedHashMap<String, MutableSet<String>>()
        val docsByName = LinkedHashMap<String, String>()

        fun addSuper(sub: String, sup: String) {
            val s = normalizeTypeName(sub)
            val p = normalizeTypeName(sup)
            if (s != p && s.isNotEmpty() && p.isNotEmpty()) {
                supertypes.getOrPut(s) { LinkedHashSet() }.add(p)
            }
        }

        // Builtin primitive & collection hierarchy so List inherits Collection/Iterable, String inherits CharSequence, etc.
        addSuper("MutableList", "List")
        addSuper("List", "Collection")
        addSuper("Collection", "Iterable")
        addSuper("MutableSet", "Set")
        addSuper("Set", "Collection")
        addSuper("MutableMap", "Map")
        addSuper("IntRange", "IntProgression")
        addSuper("IntRange", "ClosedRange")
        addSuper("IntProgression", "Iterable")
        addSuper("LongRange", "LongProgression")
        addSuper("LongRange", "ClosedRange")
        addSuper("LongProgression", "Iterable")
        addSuper("String", "CharSequence")
        addSuper("String", "Comparable")
        addSuper("Int", "Comparable")
        addSuper("Long", "Comparable")
        addSuper("Double", "Comparable")
        addSuper("Char", "Comparable")
        addSuper("Byte", "Comparable")
        addSuper("Boolean", "Comparable")

        val modules = buildList {
            add(AllStdLibModules {})
            addAll(extraModules)
        }

        val seenTopLevel = HashSet<String>()
        val seenMember = HashSet<String>()

        fun addTop(entry: TopLevelEntry) {
            if (seenTopLevel.add("${entry.name}|${entry.detail}")) {
                topLevel += entry
            }
            if (entry.name !in docsByName) docsByName[entry.name] = entry.signature
        }

        fun addMem(entry: MemberEntry) {
            val typeKey = entry.receiverType
            if (seenMember.add("$typeKey|${entry.name}|${entry.detail}")) {
                membersByType.getOrPut(typeKey) { ArrayList() }.add(entry)
                allMembers += entry
            }
            if (entry.name !in docsByName) docsByName[entry.name] = entry.signature
        }

        // Standard primitive types always available in kotl.
        for (prim in listOf("String", "Int", "Long", "Double", "Boolean", "Char", "Byte", "Any", "Unit", "Nothing", "List", "MutableList", "Map", "MutableMap", "Set", "MutableSet", "Pair", "IntRange", "LongRange", "Regex")) {
            addTop(TopLevelEntry(prim, CodeSymbolKind.CLASS, "kotl", "class $prim", prim, prim.length, priority = 4))
        }
        // Standard String / collection properties built directly into the interpreter core.
        addMem(MemberEntry("length", CodeSymbolKind.PROPERTY, "String", "Int", "val String.length: Int", "length", "length".length))
        addMem(MemberEntry("size", CodeSymbolKind.PROPERTY, "Collection", "Int", "val Collection<T>.size: Int", "size", "size".length))
        addMem(MemberEntry("size", CodeSymbolKind.PROPERTY, "Map", "Int", "val Map<K, V>.size: Int", "size", "size".length))
        addMem(MemberEntry("indices", CodeSymbolKind.PROPERTY, "Collection", "IntRange", "val Collection<T>.indices: IntRange", "indices", "indices".length))
        addMem(MemberEntry("first", CodeSymbolKind.PROPERTY, "IntProgression", "Int", "val IntProgression.first: Int", "first", "first".length))
        addMem(MemberEntry("last", CodeSymbolKind.PROPERTY, "IntProgression", "Int", "val IntProgression.last: Int", "last", "last".length))
        addMem(MemberEntry("step", CodeSymbolKind.PROPERTY, "IntProgression", "Int", "val IntProgression.step: Int", "step", "step".length))
        addMem(MemberEntry("toString", CodeSymbolKind.FUNCTION, "Any", "() -> String", "fun Any.toString(): String", "toString()", "toString()".length))
        addMem(MemberEntry("equals", CodeSymbolKind.FUNCTION, "Any", "(other: Any?) -> Boolean", "fun Any.equals(other: Any?): Boolean", "equals()", "equals(".length))
        addMem(MemberEntry("hashCode", CodeSymbolKind.FUNCTION, "Any", "() -> Int", "fun Any.hashCode(): Int", "hashCode()", "hashCode()".length))

        for (module in modules) {
            for (fn in module.functions) {
                registerCustomFunction(fn, ::addTop, ::addMem)
            }
            for (prop in module.properties) {
                registerExtensionProperty(prop, ::addMem)
            }
            for (prop in module.globalProperties) {
                val detail = prop.type
                addTop(
                    TopLevelEntry(
                        name = prop.declaredName,
                        kind = CodeSymbolKind.PROPERTY,
                        detail = detail,
                        signature = "${if (prop.isMutable) "var" else "val"} ${prop.declaredName}: $detail",
                        insert = prop.declaredName,
                        caretAt = prop.declaredName.length,
                        priority = 3,
                    ),
                )
            }
            for (cls in module.classes) {
                registerProvidedClass(cls, ::addTop, ::addMem, ::addSuper)
            }
        }

        // Transitive closure of supertypes.
        val closedSupertypes = LinkedHashMap<String, Set<String>>()
        for (type in supertypes.keys) {
            val visited = LinkedHashSet<String>()
            val queue = ArrayDeque<String>()
            supertypes[type]?.forEach(queue::addLast)
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                if (visited.add(cur)) {
                    supertypes[cur]?.forEach(queue::addLast)
                }
            }
            closedSupertypes[type] = visited
        }

        return StdlibCatalog(topLevel, membersByType, allMembers, closedSupertypes, docsByName)
    }

    private fun registerCustomFunction(
        fn: CustomFunctionDefinition,
        addTop: (TopLevelEntry) -> Unit,
        addMem: (MemberEntry) -> Unit,
    ) {
        val name = fn.functionName
        if (name.isBlank() || name.startsWith("_")) return
        val params = fn.parameterTypes
        val paramSummary = params.joinToString(", ") { p ->
            val opt = if (p.defaultValueExpression != null) " = ..." else ""
            "${p.name}: ${p.type}$opt"
        }
        val ret = fn.returnType
        val detail = "($paramSummary) -> $ret"
        val (insert, caretAt) = functionInsert(name, params.map { it.type to (it.defaultValueExpression != null) })
        val recv = fn.receiverType
        if (recv.isNullOrBlank()) {
            val sig = "fun $name($paramSummary): $ret"
            addTop(TopLevelEntry(name, CodeSymbolKind.FUNCTION, detail, sig, insert, caretAt, priority = 2))
        } else {
            val baseRecv = normalizeReceiver(recv, fn.typeParameters.map { it.name }.toSet())
            val sig = "fun $recv.$name($paramSummary): $ret"
            addMem(MemberEntry(name, CodeSymbolKind.FUNCTION, baseRecv, detail, sig, insert, caretAt))
        }
    }

    private fun registerExtensionProperty(
        prop: ExtensionProperty,
        addMem: (MemberEntry) -> Unit,
    ) {
        val name = prop.declaredName
        if (name.isBlank()) return
        val recv = normalizeReceiver(prop.receiver, prop.typeParameters.map { it.name }.toSet())
        val sig = "val ${prop.receiver}.$name: ${prop.type}"
        addMem(MemberEntry(name, CodeSymbolKind.PROPERTY, recv, prop.type, sig, name, name.length))
    }

    private fun registerProvidedClass(
        cls: ProvidedClassDefinition,
        addTop: (TopLevelEntry) -> Unit,
        addMem: (MemberEntry) -> Unit,
        addSuper: (String, String) -> Unit,
    ) {
        val name = cls.name
        if (name.isBlank()) return
        cls.superInterfaceTypes.forEach { addSuper(name, it.name) }
        cls.superClass?.name?.let { addSuper(name, it) }

        addTop(TopLevelEntry(name, CodeSymbolKind.CLASS, "class", "class $name", name, name.length, priority = 4))
        val memberFns = buildList {
            runCatching { cls.memberFunctionsMap.values }.getOrNull()?.let(::addAll)
            addAll(cls.declarations.filterIsInstance<FunctionDeclarationNode>())
        }
        for (memberFn in memberFns) {
            val fnName = memberFn.name
            if (fnName.isBlank() || fnName.startsWith("_")) continue
            val params = memberFn.valueParameters
            val paramSummary = params.joinToString(", ") { p -> "${p.name}: ${p.type.nameWithNullable}" }
            val ret = memberFn.declaredReturnType?.nameWithNullable ?: memberFn.returnType.nameWithNullable
            val detail = "($paramSummary) -> $ret"
            val (insert, caretAt) = functionInsert(fnName, params.map { it.type.nameWithNullable to (it.defaultValue != null) })
            val sig = "fun $name.$fnName($paramSummary): $ret"
            addMem(MemberEntry(fnName, CodeSymbolKind.FUNCTION, normalizeTypeName(name), detail, sig, insert, caretAt))
        }
    }

    private fun functionInsert(name: String, params: List<Pair<String, Boolean>>): Pair<String, Int> {
        if (params.isEmpty()) return "$name()" to (name.length + 2)
        // Single required lambda parameter (e.g. map, filter, forEach, let, also) -> insert `name {  }` with caret inside.
        val required = params.filter { !it.second }
        if (params.size == 1 && params[0].first.contains("->")) {
            return "$name {  }" to (name.length + 3)
        }
        if (required.isEmpty()) {
            return "$name()" to (name.length + 2)
        }
        return "$name()" to (name.length + 1)
    }

    private fun normalizeReceiver(receiver: String, typeParamNames: Set<String>): String {
        val base = normalizeTypeName(receiver)
        return if (base in typeParamNames || base.length == 1 && base[0].isUpperCase()) "*" else base
    }

    private fun normalizeTypeName(raw: String): String =
        raw.trim().removeSuffix("?").substringBefore('<').substringAfterLast('.').trim()

    /**
     * Scans the buffer up to [caretOffset] (and top-level declarations anywhere in the buffer) to collect local
     * variables, parameters, loop variables, functions, and classes — works even while the buffer has syntax errors
     * mid-edit.
     */
    private fun extractBufferDeclarations(text: String, caretOffset: Int): List<LocalDecl> {
        val out = ArrayList<LocalDecl>()
        val lines = text.split('\n')
        var offset = 0
        var currentClass: String? = null
        var classBraceDepth = 0
        var braceDepth = 0

        for (rawLine in lines) {
            val lineStart = offset
            offset += rawLine.length + 1
            val line = stripLineComment(rawLine).trim()
            if (line.isEmpty()) continue

            val beforeCaret = lineStart <= caretOffset

            // Class / interface / object declarations.
            CLASS_REGEX.find(line)?.let { m ->
                val kindWord = m.groupValues[1]
                val name = m.groupValues[2]
                val kind = when (kindWord) {
                    "interface" -> CodeSymbolKind.INTERFACE
                    "object" -> CodeSymbolKind.OBJECT
                    else -> CodeSymbolKind.CLASS
                }
                out += LocalDecl(name, kind, name, kindWord, "$kindWord $name", name, name.length)
                if ('{' in line) {
                    currentClass = name
                    classBraceDepth = braceDepth + 1
                }
                // Primary constructor val/var properties.
                val ctorParams = m.groupValues[3]
                if (ctorParams.isNotBlank()) {
                    for (param in splitTopLevelParams(ctorParams)) {
                        val pm = CTOR_PROP_REGEX.find(param.trim()) ?: continue
                        val isProp = pm.groupValues[1].isNotEmpty()
                        val pName = pm.groupValues[2]
                        val pType = pm.groupValues[3].trim().ifEmpty { null }
                        if (isProp) {
                            out += LocalDecl(pName, CodeSymbolKind.PROPERTY, pType, pType ?: "", "val $name.$pName: ${pType ?: "Any"}", pName, pName.length, ownerClass = name)
                        }
                    }
                }
            }

            // Function declarations (top-level or class member).
            FUN_REGEX.find(line)?.let { m ->
                val receiver = m.groupValues[1].trim().ifEmpty { null }
                val name = m.groupValues[2]
                val paramsRaw = m.groupValues[3].trim()
                val retType = m.groupValues[4].trim().ifEmpty { inferExprType(m.groupValues[5].trim(), out) }
                val params = splitTopLevelParams(paramsRaw).mapNotNull { parseParam(it) }
                val paramSummary = params.joinToString(", ") { (n, t, def) -> "$n: $t${if (def) " = ..." else ""}" }
                val detail = "($paramSummary) -> ${retType ?: "Unit"}"
                val (insert, caretAt) = functionInsert(name, params.map { it.second to it.third })
                val owner = receiver?.let(::normalizeTypeName) ?: currentClass
                val sig = "fun ${if (receiver != null) "$receiver." else ""}$name($paramSummary): ${retType ?: "Unit"}"
                out += LocalDecl(name, CodeSymbolKind.FUNCTION, retType, detail, sig, insert, caretAt, ownerClass = owner)

                // If caret is inside this function's body/header, expose its parameters as locals.
                if (beforeCaret && caretOffset >= lineStart) {
                    for ((pName, pType, _) in params) {
                        out += LocalDecl(pName, CodeSymbolKind.PARAMETER, pType, pType, "$pName: $pType", pName, pName.length)
                    }
                }
            }

            // Property / local variable declarations.
            VAL_REGEX.find(line)?.let { m ->
                val kw = m.groupValues[1]
                val name = m.groupValues[2]
                val explicitType = m.groupValues[3].trim().ifEmpty { null }
                val initExpr = m.groupValues[4].trim()
                val typeName = explicitType ?: inferExprType(initExpr, out)
                val owner = if (currentClass != null && braceDepth == classBraceDepth) currentClass else null
                if (owner != null || beforeCaret) {
                    val kind = if (owner != null || braceDepth == 0) CodeSymbolKind.PROPERTY else CodeSymbolKind.LOCAL
                    val sig = "$kw $name${if (typeName != null) ": $typeName" else ""}"
                    out += LocalDecl(name, kind, typeName, typeName ?: kw, sig, name, name.length, ownerClass = owner)
                }
            }

            // For-loop variable declarations (`for (i in ...)`).
            if (beforeCaret) {
                FOR_REGEX.find(line)?.let { m ->
                    val name = m.groupValues[1]
                    val iterExpr = m.groupValues[2].trim()
                    val elemType = inferElementType(iterExpr, out)
                    out += LocalDecl(name, CodeSymbolKind.LOCAL, elemType, elemType ?: "val", "val $name: ${elemType ?: "Any"}", name, name.length)
                }
            }

            braceDepth += line.count { it == '{' } - line.count { it == '}' }
            if (currentClass != null && braceDepth < classBraceDepth) {
                currentClass = null
                classBraceDepth = 0
            }
        }
        return out
    }

    private fun extractReceiverExpression(text: String, dotIndex: Int): String {
        var i = dotIndex - 1
        while (i >= 0 && (text[i] == ' ' || text[i] == '\t')) i--
        if (i < 0) return ""
        val end = i + 1
        var paren = 0
        var bracket = 0
        var inString = false
        while (i >= 0) {
            val c = text[i]
            if (c == '"' && (i == 0 || text[i - 1] != '\\')) {
                inString = !inString
                i--
                continue
            }
            if (inString) {
                i--
                continue
            }
            when (c) {
                ')' -> paren++
                '(' -> if (paren > 0) paren-- else break
                ']' -> bracket++
                '[' -> if (bracket > 0) bracket-- else break
                else -> {
                    if (paren == 0 && bracket == 0 && !(isWordChar(c) || c == '.' || c == '?')) break
                }
            }
            i--
        }
        return text.substring(i + 1, end).trim()
    }

    private fun inferReceiverType(expr: String, locals: List<LocalDecl>): String? {
        if (expr.isEmpty()) return null
        // Parenthesized expression like `(1..5)` or `("hi")`.
        if (expr.startsWith("(") && expr.endsWith(")")) {
            return inferExprType(expr.substring(1, expr.length - 1).trim(), locals)
        }
        // Indexing like `names[i]` -> element type of `names` (or String if `listOf("...")`).
        if (expr.endsWith("]") && '[' in expr) {
            val target = expr.substringBefore('[').trim()
            val targetDecl = locals.lastOrNull { it.name == target && it.ownerClass == null }
            val t = targetDecl?.typeName
            if (t != null) {
                if (t == "String") return "Char"
                val inner = t.substringAfter('<', "").substringBeforeLast('>', "").trim()
                if (inner.isNotEmpty()) return normalizeTypeName(inner)
            }
        }
        return inferExprType(expr, locals)
    }

    private fun inferElementType(iterExpr: String, locals: List<LocalDecl>): String? {
        if (".." in iterExpr) return "Int"
        val t = inferExprType(iterExpr, locals) ?: return null
        if (t == "String") return "Char"
        if (t == "IntRange" || t == "IntProgression") return "Int"
        val inner = t.substringAfter('<', "").substringBeforeLast('>', "").trim()
        return inner.ifEmpty { null }
    }

    private fun inferExprType(expr: String, locals: List<LocalDecl>): String? {
        val e = expr.trim()
        if (e.isEmpty()) return null
        if (e.startsWith("(") && e.endsWith(")")) return inferExprType(e.substring(1, e.length - 1), locals)
        if (e.startsWith("\"") && e.endsWith("\"")) return "String"
        if (e.startsWith("'") && e.endsWith("'")) return "Char"
        if (e == "true" || e == "false") return "Boolean"
        if (".." in e) return "IntRange"
        if (INT_REGEX.matches(e)) return "Int"
        if (LONG_REGEX.matches(e)) return "Long"
        if (DOUBLE_REGEX.matches(e)) return "Double"

        // Well-known collection/stdlib constructors & chained transforms.
        if (e.startsWith("listOf(") || e.endsWith(").map") || ".map " in e || ".map{" in e || ".filter " in e || ".filter{" in e) {
            val firstArg = e.substringAfter("listOf(", "").substringBefore(',').substringBefore(')').trim()
            if (firstArg.startsWith("\"")) return "List<String>"
            if (INT_REGEX.matches(firstArg)) return "List<Int>"
            return "List"
        }
        if (e.startsWith("mutableListOf(")) return "MutableList"
        if (e.startsWith("mapOf(")) return "Map"
        if (e.startsWith("mutableMapOf(")) return "MutableMap"
        if (e.startsWith("setOf(")) return "Set"
        if (e.startsWith("mutableSetOf(")) return "MutableSet"
        if (e.startsWith("Regex(")) return "Regex"
        if (e.startsWith("Pair(")) return "Pair"
        if (e.contains(".joinToString(") || e.contains(".toString(") || e.contains(".trim(") || e.contains(".uppercase(") || e.contains(".lowercase(")) return "String"

        // Direct call to a local function or class constructor: `greet(...)` or `Point(...)`.
        if ('(' in e && !e.contains('.')) {
            val callee = e.substringBefore('(').trim()
            locals.lastOrNull { it.name == callee && it.ownerClass == null }?.typeName?.let { return it }
            if (callee.firstOrNull()?.isUpperCase() == true) return callee
        }

        // Plain identifier referring to a declared local/parameter/property or class.
        if (IDENT_REGEX.matches(e)) {
            locals.lastOrNull { it.name == e && it.ownerClass == null }?.typeName?.let { return it }
            if (e.first().isUpperCase()) return e
        }

        return null
    }

    private fun markFromPosition(text: String, pos: SourcePosition, message: String): CodeMark {
        val lines = text.split('\n')
        var lineIdx = (pos.lineNum - 1).coerceIn(0, maxOf(0, lines.lastIndex))
        var lineText = lines.getOrElse(lineIdx) { "" }
        var col = (pos.col - 1).coerceIn(0, lineText.length)
        val trimmed = message.trim()
        // When the parser skips trailing blank lines or starts the next line before noticing a missing delimiter
        // (e.g. `Expected ',' or ')'` at EOF after blank lines), anchor the mark at the end of the preceding code line.
        if (lineIdx > 0 && (lineText.isBlank() || (trimmed.startsWith("Expected ") && lineText.substring(0, col).isBlank()))) {
            var prev = lineIdx - 1
            while (prev > 0 && lines[prev].isBlank()) prev--
            if (lines[prev].isNotBlank()) {
                lineIdx = prev
                lineText = lines[prev]
                col = lineText.length
            }
        }
        var endCol = col
        if (endCol < lineText.length) {
            if (isWordChar(lineText[endCol])) {
                while (endCol < lineText.length && isWordChar(lineText[endCol])) endCol++
            } else {
                endCol = (col + 1).coerceAtMost(lineText.length)
            }
        }
        val startCol = if (col == lineText.length && col > 0) col - 1 else col
        return CodeMark(
            start = Place(lineIdx, startCol),
            end = Place(lineIdx, maxOf(startCol + 1, endCol).coerceAtMost(lineText.length)),
            error = true,
            message = trimmed,
        )
    }

    private fun stripLineComment(line: String): String {
        var inStr = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (c == '"' && (i == 0 || line[i - 1] != '\\')) inStr = !inStr
            else if (!inStr && c == '/' && i + 1 < line.length && line[i + 1] == '/') return line.substring(0, i)
            i++
        }
        return line
    }

    private fun splitTopLevelParams(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val result = ArrayList<String>()
        var depth = 0
        var start = 0
        for (i in raw.indices) {
            when (raw[i]) {
                '(', '<', '[' -> depth++
                ')', '>', ']' -> depth = (depth - 1).coerceAtLeast(0)
                ',' -> if (depth == 0) {
                    result += raw.substring(start, i)
                    start = i + 1
                }
            }
        }
        if (start < raw.length) result += raw.substring(start)
        return result
    }

    private fun parseParam(raw: String): Triple<String, String, Boolean>? {
        val trimmed = raw.trim().removePrefix("vararg ").trim()
        if (trimmed.isEmpty()) return null
        val colon = trimmed.indexOf(':')
        if (colon <= 0) return null
        val name = trimmed.substring(0, colon).trim()
        if (!IDENT_REGEX.matches(name)) return null
        val rest = trimmed.substring(colon + 1).trim()
        val hasDefault = '=' in rest
        val type = rest.substringBefore('=').trim().ifEmpty { "Any" }
        return Triple(name, type, hasDefault)
    }

    private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_'

    companion object {
        /**
         * What of a text of [chars] kotl reads: its parser recurses a level at a time, which natively ends the program where the stack
         * runs out, and tries some nested types twice a level. Past these the text is not checked.
         */
        private fun limits(chars: Int) = FrontendLimits.unlimited().narrow {
            maxNestingDepth = 64
            maxAstNodes = 10_000 + 20 * minOf(chars, 10_000_000)
        }

        private const val MAX_OFFERS = 200
        private val COMMON_MEMBERS = setOf(
            "size", "length", "isEmpty", "isNotEmpty", "first", "last", "firstOrNull", "lastOrNull",
            "map", "filter", "forEach", "forEachIndexed", "joinToString", "count", "any", "all", "none",
            "find", "contains", "indexOf", "sorted", "sortedBy", "reversed", "take", "drop", "sum", "sumOf",
            "groupBy", "associateBy", "flatMap", "distinct", "toList", "toMutableList", "toSet",
            "get", "add", "remove", "clear", "put", "keys", "values", "entries",
            "trim", "split", "uppercase", "lowercase", "replace", "startsWith", "endsWith", "substring",
            "let", "also", "apply", "run",
        )
        private val IDENT_REGEX = Regex("""^[A-Za-z_][A-Za-z0-9_]*$""")
        private val INT_REGEX = Regex("""^-?\d+$""")
        private val LONG_REGEX = Regex("""^-?\d+[lL]$""")
        private val DOUBLE_REGEX = Regex("""^-?\d+\.\d+$""")
        private val CLASS_REGEX = Regex("""^(?:(?:data|open|abstract|sealed|enum|private|internal|public)\s+)*(class|interface|object)\s+([A-Za-z_][A-Za-z0-9_]*)(?:\s*\(([^)]*)\))?""")
        private val CTOR_PROP_REGEX = Regex("""^(?:(?:private|public|internal|override)\s+)*(val|var)?\s*([A-Za-z_][A-Za-z0-9_]*)\s*:\s*([^=]+)""")
        private val FUN_REGEX = Regex("""^(?:(?:private|public|internal|override|open|infix|operator|inline)\s+)*fun\s+(?:<[^>]+>\s+)?(?:([A-Za-z_][A-Za-z0-9_<>?]*)\.)?([A-Za-z_][A-Za-z0-9_]*)\s*\(([^)]*)\)(?:\s*:\s*([A-Za-z_][A-Za-z0-9_<>?]*))?(?:\s*=\s*(.*))?""")
        private val VAL_REGEX = Regex("""^(?:(?:private|public|internal|override|const)\s+)*(val|var)\s+([A-Za-z_][A-Za-z0-9_]*)(?:\s*:\s*([A-Za-z_][A-Za-z0-9_<>?,\s]*))?(?:\s*=\s*(.*))?""")
        private val FOR_REGEX = Regex("""^for\s*\(\s*([A-Za-z_][A-Za-z0-9_]*)\s+in\s+([^)]+)\)""")

        private val KEYWORDS = listOf(
            "fun", "val", "var", "if", "else", "when", "for", "while", "do", "return", "break", "continue",
            "class", "data", "interface", "object", "enum", "true", "false", "null", "in", "is", "as",
            "try", "catch", "finally", "throw", "this", "super", "override", "open", "private", "companion",
            "init", "constructor", "typealias",
        )
    }
}
