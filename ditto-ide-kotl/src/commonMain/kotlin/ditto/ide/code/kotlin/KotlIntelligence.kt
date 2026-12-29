package ditto.ide.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.Parser
import com.sunnychung.lib.multiplatform.kotlite.SemanticAnalyzer
import com.sunnychung.lib.multiplatform.kotlite.error.ExecutionLimitException
import com.sunnychung.lib.multiplatform.kotlite.error.ParseException
import com.sunnychung.lib.multiplatform.kotlite.error.SemanticException
import com.sunnychung.lib.multiplatform.kotlite.error.TypeMismatchException
import com.sunnychung.lib.multiplatform.kotlite.lexer.Lexer
import com.sunnychung.lib.multiplatform.kotlite.model.ASTNode
import com.sunnychung.lib.multiplatform.kotlite.model.AsOpNode
import com.sunnychung.lib.multiplatform.kotlite.model.AssignmentNode
import com.sunnychung.lib.multiplatform.kotlite.model.BinaryOpNode
import com.sunnychung.lib.multiplatform.kotlite.model.BlockNode
import com.sunnychung.lib.multiplatform.kotlite.model.ClassDeclarationNode
import com.sunnychung.lib.multiplatform.kotlite.model.ClassDefinition
import com.sunnychung.lib.multiplatform.kotlite.model.CustomFunctionDeclarationNode
import com.sunnychung.lib.multiplatform.kotlite.model.CustomFunctionDefinition
import com.sunnychung.lib.multiplatform.kotlite.model.DeclarationsNode
import com.sunnychung.lib.multiplatform.kotlite.model.DestructuringDeclarationNode
import com.sunnychung.lib.multiplatform.kotlite.model.DoWhileNode
import com.sunnychung.lib.multiplatform.kotlite.model.ElvisOpNode
import com.sunnychung.lib.multiplatform.kotlite.model.ExecutionEnvironment
import com.sunnychung.lib.multiplatform.kotlite.model.ExtensionProperty
import com.sunnychung.lib.multiplatform.kotlite.model.ForNode
import com.sunnychung.lib.multiplatform.kotlite.model.FrontendLimits
import com.sunnychung.lib.multiplatform.kotlite.model.FunctionBodyFormat
import com.sunnychung.lib.multiplatform.kotlite.model.FunctionCallNode
import com.sunnychung.lib.multiplatform.kotlite.model.FunctionDeclarationNode
import com.sunnychung.lib.multiplatform.kotlite.model.GlobalProperty
import com.sunnychung.lib.multiplatform.kotlite.model.IfNode
import com.sunnychung.lib.multiplatform.kotlite.model.IndexOpNode
import com.sunnychung.lib.multiplatform.kotlite.model.InfixFunctionCallNode
import com.sunnychung.lib.multiplatform.kotlite.model.LibraryModule
import com.sunnychung.lib.multiplatform.kotlite.model.NavigationNode
import com.sunnychung.lib.multiplatform.kotlite.model.PropertyDeclarationNode
import com.sunnychung.lib.multiplatform.kotlite.model.ProvidedClassDefinition
import com.sunnychung.lib.multiplatform.kotlite.model.ReturnNode
import com.sunnychung.lib.multiplatform.kotlite.model.ScriptNode
import com.sunnychung.lib.multiplatform.kotlite.model.SourcePosition
import com.sunnychung.lib.multiplatform.kotlite.model.TryNode
import com.sunnychung.lib.multiplatform.kotlite.model.TypeAliasDeclarationNode
import com.sunnychung.lib.multiplatform.kotlite.model.UnaryOpNode
import com.sunnychung.lib.multiplatform.kotlite.model.WhenNode
import com.sunnychung.lib.multiplatform.kotlite.model.WhileNode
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

    private sealed interface CheckOutcome {
        data object Ok : CheckOutcome
        data object Stop : CheckOutcome
        data class SyntaxError(val position: SourcePosition, val message: String) : CheckOutcome
        data class SemanticError(
            val ast: ScriptNode,
            val position: SourcePosition,
            val message: String,
            val isTypeMismatch: Boolean,
        ) : CheckOutcome
    }

    private data class StatementSpan(
        val node: ASTNode,
        val startOffset: Int,
        val endOffset: Int,
        val enclosingFunctionStart: Int? = null,
    )

    override fun diagnose(text: String): List<CodeMark> {
        if (text.isBlank()) return emptyList()
        val frontendLimits = limits(text.length)
        val first = checkOnce(text, frontendLimits)
        if (first is CheckOutcome.Ok || first is CheckOutcome.Stop) return emptyList()

        val lines = text.split('\n')
        val lineStarts = IntArray(lines.size)
        var acc = 0
        for (i in lines.indices) {
            lineStarts[i] = acc
            acc += lines[i].length + 1
        }

        val working = text.toCharArray()
        val marks = ArrayList<CodeMark>()
        val seenKeys = HashSet<String>()
        val failedDecls = HashSet<String>()
        val maskedReturnFnStarts = HashSet<Int>()
        val maxPasses = if (text.length > LARGE_TEXT_RECOVERY_THRESHOLD) LARGE_TEXT_RECOVERY_PASSES else MAX_RECOVERY_PASSES

        var outcome: CheckOutcome = first
        for (pass in 0 until maxPasses) {
            when (outcome) {
                is CheckOutcome.Ok, is CheckOutcome.Stop -> break
                is CheckOutcome.SyntaxError -> {
                    val mark = markFromPosition(text, lines, lineStarts, outcome.position, outcome.message, isSemantic = false)
                    val key = "${mark.start.line}:${mark.start.column}:${mark.end.column}:${mark.message}"
                    if (seenKeys.add(key)) marks += mark
                    if (marks.size >= MAX_DIAGNOSTICS) break

                    val errLine = mark.start.line.coerceIn(0, lines.lastIndex)
                    val lineToMask = pickSyntaxMaskLine(working, lines, lineStarts, errLine, mark.start.column)
                    if (!maskLine(working, lines, lineStarts, lineToMask, failedDecls)) {
                        if (lineToMask == errLine || !maskLine(working, lines, lineStarts, errLine, failedDecls)) break
                    }
                }
                is CheckOutcome.SemanticError -> {
                    val errorOffset = offsetOf(lines, lineStarts, outcome.position)
                    val exprEnd = if (outcome.isTypeMismatch) findExpressionEndOffset(outcome.ast, errorOffset, text, lines, lineStarts) else null
                    val mark = markFromPosition(text, lines, lineStarts, outcome.position, outcome.message, isSemantic = true, exprEndOffset = exprEnd)
                    val isCascade = isCascadeDiagnostic(outcome.message, outcome.position, failedDecls, maskedReturnFnStarts)
                    if (!isCascade) {
                        val key = "${mark.start.line}:${mark.start.column}:${mark.end.column}:${mark.message}"
                        if (seenKeys.add(key)) marks += mark
                        if (marks.size >= MAX_DIAGNOSTICS) break
                    }

                    val masked = maskEnclosingSemanticStatement(
                        working = working,
                        ast = outcome.ast,
                        errorOffset = errorOffset,
                        failedDecls = failedDecls,
                        maskedReturnFnStarts = maskedReturnFnStarts,
                    )
                    if (!masked) {
                        val errLine = mark.start.line.coerceIn(0, lines.lastIndex)
                        if (!maskLine(working, lines, lineStarts, errLine, failedDecls)) break
                    }
                }
            }
            outcome = checkOnce(working.concatToString(), frontendLimits)
        }

        return marks.sortedWith(
            compareBy<CodeMark> { it.start.line }.thenBy { it.start.column }.thenBy { it.end.line }.thenBy { it.end.column },
        )
    }

    private fun checkOnce(source: String, frontendLimits: FrontendLimits): CheckOutcome {
        if (source.isBlank()) return CheckOutcome.Ok
        val ast = try {
            Parser(Lexer(filename, source), frontendLimits).script()
        } catch (_: ExecutionLimitException) {
            return CheckOutcome.Stop
        } catch (e: ParseException) {
            return CheckOutcome.SyntaxError(e.position ?: SourcePosition.NONE, cleanMessage(e.detail.ifBlank { e.message ?: "Syntax error" }))
        } catch (_: Throwable) {
            return CheckOutcome.Stop
        }
        return try {
            val env = baseEnvironment.forProgram()
            SemanticAnalyzer(ast, env).analyze()
            CheckOutcome.Ok
        } catch (_: ExecutionLimitException) {
            CheckOutcome.Stop
        } catch (e: SemanticException) {
            CheckOutcome.SemanticError(
                ast = ast,
                position = e.position,
                message = cleanMessage(e.detail.ifBlank { e.message ?: "Semantic error" }),
                isTypeMismatch = e is TypeMismatchException,
            )
        } catch (_: Throwable) {
            CheckOutcome.Stop
        }
    }

    private fun cleanMessage(raw: String): String = raw.replace(PLACE_SUFFIX, "").trim()

    private fun offsetOf(lines: List<String>, lineStarts: IntArray, pos: SourcePosition): Int {
        if (pos.index > 0) return pos.index.coerceIn(0, (lineStarts.lastOrNull() ?: 0) + (lines.lastOrNull()?.length ?: 0))
        val lineIdx = (pos.lineNum - 1).coerceIn(0, maxOf(0, lines.lastIndex))
        val col = (pos.col - 1).coerceIn(0, lines.getOrElse(lineIdx) { "" }.length)
        return lineStarts[lineIdx] + col
    }

    private fun isCascadeDiagnostic(
        message: String,
        pos: SourcePosition,
        failedDecls: Set<String>,
        maskedReturnFnStarts: Set<Int>,
    ): Boolean {
        if (failedDecls.isNotEmpty()) {
            CASCADE_NAME_REGEX.find(message)?.let { m ->
                val symbol = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }
                if (symbol != null && symbol in failedDecls) return true
            }
        }
        if (maskedReturnFnStarts.isNotEmpty() && pos.index in maskedReturnFnStarts && ("return" in message.lowercase())) {
            return true
        }
        return false
    }

    private fun pickSyntaxMaskLine(
        working: CharArray,
        lines: List<String>,
        lineStarts: IntArray,
        errLine: Int,
        errCol: Int,
    ): Int {
        if (errLine > 0) {
            val lineText = currentLineText(working, lines, lineStarts, errLine)
            val beforeError = lineText.substring(0, errCol.coerceIn(0, lineText.length))
            if (beforeError.isBlank()) {
                var prev = errLine - 1
                while (prev >= 0 && currentLineText(working, lines, lineStarts, prev).isBlank()) prev--
                if (prev >= 0 && looksIncompleteLine(currentLineText(working, lines, lineStarts, prev))) {
                    return prev
                }
            }
        }
        return errLine
    }

    private fun looksIncompleteLine(raw: String): Boolean {
        val trimmed = stripLineComment(raw).trimEnd()
        if (trimmed.isEmpty()) return false
        val last = trimmed.last()
        if (last in charArrayOf('=', '(', '[', ',', '.', '+', '-', '*', '/', '%', ':', '&', '|', '?', '<', '>')) return true
        var parens = 0
        var brackets = 0
        var inString = false
        for (i in trimmed.indices) {
            val c = trimmed[i]
            if (c == '"' && (i == 0 || trimmed[i - 1] != '\\')) inString = !inString
            if (inString) continue
            when (c) {
                '(' -> parens++
                ')' -> parens--
                '[' -> brackets++
                ']' -> brackets--
            }
        }
        return parens > 0 || brackets > 0
    }

    private fun currentLineText(working: CharArray, lines: List<String>, lineStarts: IntArray, lineIdx: Int): String {
        val start = lineStarts[lineIdx]
        val end = (start + lines[lineIdx].length).coerceAtMost(working.size)
        return working.concatToString(start, end)
    }

    private fun maskLine(
        working: CharArray,
        lines: List<String>,
        lineStarts: IntArray,
        lineIdx: Int,
        failedDecls: MutableSet<String>,
    ): Boolean {
        if (lineIdx !in lines.indices) return false
        val start = lineStarts[lineIdx]
        val end = (start + lines[lineIdx].length).coerceAtMost(working.size)
        val content = working.concatToString(start, end)
        if (content.isBlank()) return false
        recordDeclaredNamesFromLine(content, failedDecls)
        return blankRange(working, start, end)
    }

    private fun recordDeclaredNamesFromLine(rawLine: String, failedDecls: MutableSet<String>) {
        val line = stripLineComment(rawLine).trim()
        if (line.isEmpty()) return
        VAL_REGEX.find(line)?.let { failedDecls += it.groupValues[2] }
        FUN_REGEX.find(line)?.let { failedDecls += it.groupValues[2] }
        CLASS_REGEX.find(line)?.let { failedDecls += it.groupValues[2] }
    }

    private fun maskEnclosingSemanticStatement(
        working: CharArray,
        ast: ScriptNode,
        errorOffset: Int,
        failedDecls: MutableSet<String>,
        maskedReturnFnStarts: MutableSet<Int>,
    ): Boolean {
        val candidates = ArrayList<StatementSpan>()
        collectRemovableStatements(working, ast.nodes, 0, working.size, null, candidates)
        // Pick the innermost removable statement containing errorOffset that still has non-whitespace characters.
        val target = candidates
            .filter { errorOffset in it.startOffset..it.endOffset && hasNonWhitespace(working, it.startOffset, it.endOffset) }
            .minByOrNull { it.endOffset - it.startOffset }
            ?: candidates
                .filter { hasNonWhitespace(working, it.startOffset, it.endOffset) }
                .minByOrNull { minOf(kotlin.math.abs(errorOffset - it.startOffset), kotlin.math.abs(errorOffset - it.endOffset)) }
            ?: return false

        recordDeclaredNamesFromNode(target.node, failedDecls)
        if (target.node is ReturnNode && target.enclosingFunctionStart != null) {
            maskedReturnFnStarts += target.enclosingFunctionStart
        }
        return blankRange(working, target.startOffset, target.endOffset)
    }

    private fun collectRemovableStatements(
        working: CharArray,
        nodes: List<ASTNode>,
        containerStart: Int,
        containerEnd: Int,
        enclosingFunctionStart: Int?,
        out: MutableList<StatementSpan>,
    ) {
        if (nodes.isEmpty()) return
        val starts = IntArray(nodes.size) { i ->
            val raw = leftmostStart(nodes[i]).coerceIn(containerStart, containerEnd)
            val prevEnd = if (i == 0) containerStart else leftmostStart(nodes[i - 1]).coerceIn(containerStart, raw)
            expandStartAcrossModifiers(working, raw, prevEnd)
        }
        for (i in nodes.indices) {
            val node = nodes[i]
            val start = starts[i]
            val end = if (i + 1 < nodes.size) starts[i + 1] else containerEnd
            if (end <= start) continue
            out += StatementSpan(node, start, end, enclosingFunctionStart)
            descendIntoNode(working, node, start, end, enclosingFunctionStart, out)
        }
    }

    private fun descendIntoNode(
        working: CharArray,
        node: ASTNode,
        start: Int,
        end: Int,
        enclosingFunctionStart: Int?,
        out: MutableList<StatementSpan>,
    ) {
        when (node) {
            is FunctionDeclarationNode -> {
                val body = node.body ?: return
                if (body.format == FunctionBodyFormat.Block) {
                    val range = findBracedRange(working, body.position.index.coerceIn(start, end), end) ?: return
                    collectRemovableStatements(working, body.statements, range.first + 1, range.second, node.position.index, out)
                }
            }
            is ClassDeclarationNode -> {
                val braceOpen = findFirstCharOutsideStrings(working, '{', start, end) ?: return
                val range = findBracedRange(working, braceOpen, end) ?: return
                collectRemovableStatements(working, node.declarations, range.first + 1, range.second, null, out)
            }
            is BlockNode -> {
                if (node.format == FunctionBodyFormat.Block) {
                    val range = findBracedRange(working, node.position.index.coerceIn(start, end), end) ?: return
                    collectRemovableStatements(working, node.statements, range.first + 1, range.second, enclosingFunctionStart, out)
                }
            }
            is IfNode -> {
                descendIfBlock(working, node.trueBlock, start, end, enclosingFunctionStart, out)
                descendIfBlock(working, node.falseBlock, start, end, enclosingFunctionStart, out)
            }
            is ForNode -> descendIfBlock(working, node.body, start, end, enclosingFunctionStart, out)
            is WhileNode -> descendIfBlock(working, node.body, start, end, enclosingFunctionStart, out)
            is DoWhileNode -> descendIfBlock(working, node.body, start, end, enclosingFunctionStart, out)
            is TryNode -> {
                descendIfBlock(working, node.mainBlock, start, end, enclosingFunctionStart, out)
                node.catchBlocks.forEach { descendIfBlock(working, it.block, start, end, enclosingFunctionStart, out) }
                descendIfBlock(working, node.finallyBlock, start, end, enclosingFunctionStart, out)
            }
            is WhenNode -> {
                node.entries.forEach { entry ->
                    descendIfBlock(working, entry.body, start, end, enclosingFunctionStart, out)
                }
            }
            is DeclarationsNode -> {
                collectRemovableStatements(working, node.nodes, start, end, enclosingFunctionStart, out)
            }
            else -> Unit
        }
    }

    private fun descendIfBlock(
        working: CharArray,
        block: BlockNode?,
        parentStart: Int,
        parentEnd: Int,
        enclosingFunctionStart: Int?,
        out: MutableList<StatementSpan>,
    ) {
        if (block == null || block.format != FunctionBodyFormat.Block) return
        val range = findBracedRange(working, block.position.index.coerceIn(parentStart, parentEnd), parentEnd) ?: return
        collectRemovableStatements(working, block.statements, range.first + 1, range.second, enclosingFunctionStart, out)
    }

    private fun leftmostStart(node: ASTNode): Int {
        var best = node.position.index
        fun check(child: ASTNode?) {
            if (child == null) return
            val s = leftmostStart(child)
            if (s < best) best = s
        }
        when (node) {
            is FunctionCallNode -> check(node.function)
            is BinaryOpNode -> check(node.node1)
            is InfixFunctionCallNode -> check(node.node1)
            is NavigationNode -> check(node.subject)
            is IndexOpNode -> check(node.subject)
            is AssignmentNode -> check(node.subject)
            is ElvisOpNode -> check(node.primaryNode)
            is AsOpNode -> check(node.expression)
            is UnaryOpNode -> check(node.node)
            else -> Unit
        }
        return best
    }

    private fun rightmostStart(node: ASTNode): Int {
        var best = node.position.index
        fun check(child: ASTNode?) {
            if (child == null) return
            val s = rightmostStart(child)
            if (s > best) best = s
        }
        when (node) {
            is BinaryOpNode -> check(node.node2)
            is InfixFunctionCallNode -> check(node.node2)
            is ElvisOpNode -> check(node.fallbackNode)
            is UnaryOpNode -> check(node.node)
            is AsOpNode -> check(node.type)
            is FunctionCallNode -> node.arguments.lastOrNull()?.let { check(it.value) }
            is IndexOpNode -> node.arguments.lastOrNull()?.let(::check)
            else -> Unit
        }
        return best
    }

    /**
     * For a type-mismatch error pointing to the start of a compound expression (e.g. `val x: Int = ("a" + "b")`),
     * finds the full end offset of that expression so the mark spans the whole mismatched expression.
     */
    private fun findExpressionEndOffset(
        ast: ScriptNode,
        errorOffset: Int,
        text: String,
        lines: List<String>,
        lineStarts: IntArray,
    ): Int? {
        var bestEnd: Int? = null
        fun considerExpr(expr: ASTNode?) {
            if (expr == null) return
            if (leftmostStart(expr) == errorOffset) {
                val tailStart = rightmostStart(expr).coerceIn(0, text.length)
                // Map tailStart back to line/col to extend across the final token of the expression.
                val lineIdx = lineIndexForOffset(lineStarts, tailStart)
                val col = (tailStart - lineStarts[lineIdx]).coerceIn(0, lines[lineIdx].length)
                val endOffset = lineStarts[lineIdx] + tokenSpanEnd(lines[lineIdx], col, isSemantic = true)
                if (bestEnd == null || endOffset > bestEnd!!) bestEnd = endOffset
            }
        }
        fun walk(node: ASTNode?) {
            if (node == null) return
            when (node) {
                is ScriptNode -> node.nodes.forEach(::walk)
                is BlockNode -> node.statements.forEach(::walk)
                is DeclarationsNode -> node.nodes.forEach(::walk)
                is PropertyDeclarationNode -> {
                    considerExpr(node.initialValue)
                    walk(node.initialValue)
                }
                is ReturnNode -> {
                    considerExpr(node.value)
                    walk(node.value)
                }
                is AssignmentNode -> {
                    considerExpr(node.value)
                    walk(node.value)
                }
                is FunctionDeclarationNode -> walk(node.body)
                is ClassDeclarationNode -> node.declarations.forEach(::walk)
                is FunctionCallNode -> {
                    node.arguments.forEach {
                        considerExpr(it.value)
                        walk(it.value)
                    }
                    walk(node.function)
                }
                is IfNode -> {
                    walk(node.condition)
                    walk(node.trueBlock)
                    walk(node.falseBlock)
                }
                is ForNode -> walk(node.body)
                is WhileNode -> walk(node.body)
                is DoWhileNode -> walk(node.body)
                is TryNode -> {
                    walk(node.mainBlock)
                    node.catchBlocks.forEach { walk(it.block) }
                    walk(node.finallyBlock)
                }
                is WhenNode -> node.entries.forEach { walk(it.body) }
                else -> Unit
            }
        }
        walk(ast)
        return bestEnd
    }

    private fun lineIndexForOffset(lineStarts: IntArray, offset: Int): Int {
        var low = 0
        var high = lineStarts.lastIndex
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (lineStarts[mid] <= offset) low = mid else high = mid - 1
        }
        return low
    }

    private fun expandStartAcrossModifiers(working: CharArray, pos: Int, floor: Int): Int {
        var cur = pos
        while (cur > floor) {
            var i = cur - 1
            while (i >= floor && (working[i] == ' ' || working[i] == '\t')) i--
            if (i < floor || !isWordChar(working[i])) break
            val wordEnd = i + 1
            while (i >= floor && isWordChar(working[i])) i--
            val wordStart = i + 1
            val word = working.concatToString(wordStart, wordEnd)
            if (word in DECL_MODIFIERS) {
                cur = wordStart
            } else {
                break
            }
        }
        return cur
    }

    private fun findFirstCharOutsideStrings(working: CharArray, target: Char, from: Int, to: Int): Int? {
        var i = from
        var inStr = false
        var inChar = false
        var inLineComment = false
        var inBlockComment = false
        while (i < to) {
            val c = working[i]
            val next = if (i + 1 < to) working[i + 1] else '\u0000'
            if (inLineComment) {
                if (c == '\n') inLineComment = false
                i++
                continue
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false
                    i += 2
                    continue
                }
                i++
                continue
            }
            if (inStr) {
                if (c == '\\') {
                    i += 2
                    continue
                }
                if (c == '"') inStr = false
                i++
                continue
            }
            if (inChar) {
                if (c == '\\') {
                    i += 2
                    continue
                }
                if (c == '\'') inChar = false
                i++
                continue
            }
            if (c == '/' && next == '/') {
                inLineComment = true
                i += 2
                continue
            }
            if (c == '/' && next == '*') {
                inBlockComment = true
                i += 2
                continue
            }
            if (c == '"') {
                inStr = true
                i++
                continue
            }
            if (c == '\'') {
                inChar = true
                i++
                continue
            }
            if (c == target) return i
            i++
        }
        return null
    }

    private fun findBracedRange(working: CharArray, from: Int, limit: Int): Pair<Int, Int>? {
        val open = findFirstCharOutsideStrings(working, '{', from, limit) ?: return null
        var depth = 0
        var i = open
        var inStr = false
        var inChar = false
        var inLineComment = false
        var inBlockComment = false
        while (i < limit) {
            val c = working[i]
            val next = if (i + 1 < limit) working[i + 1] else '\u0000'
            if (inLineComment) {
                if (c == '\n') inLineComment = false
                i++
                continue
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false
                    i += 2
                    continue
                }
                i++
                continue
            }
            if (inStr) {
                if (c == '\\') {
                    i += 2
                    continue
                }
                if (c == '"') inStr = false
                i++
                continue
            }
            if (inChar) {
                if (c == '\\') {
                    i += 2
                    continue
                }
                if (c == '\'') inChar = false
                i++
                continue
            }
            if (c == '/' && next == '/') {
                inLineComment = true
                i += 2
                continue
            }
            if (c == '/' && next == '*') {
                inBlockComment = true
                i += 2
                continue
            }
            if (c == '"') {
                inStr = true
                i++
                continue
            }
            if (c == '\'') {
                inChar = true
                i++
                continue
            }
            if (c == '{') depth++
            else if (c == '}') {
                depth--
                if (depth == 0) return open to i
            }
            i++
        }
        return null
    }

    private fun recordDeclaredNamesFromNode(node: ASTNode, failedDecls: MutableSet<String>) {
        when (node) {
            is PropertyDeclarationNode -> failedDecls += node.name
            is FunctionDeclarationNode -> failedDecls += node.name
            is ClassDeclarationNode -> failedDecls += node.name
            is TypeAliasDeclarationNode -> failedDecls += node.name
            is DestructuringDeclarationNode -> node.parts.forEach { failedDecls += it.name }
            is DeclarationsNode -> node.nodes.forEach { recordDeclaredNamesFromNode(it, failedDecls) }
            else -> Unit
        }
    }

    private fun hasNonWhitespace(working: CharArray, start: Int, end: Int): Boolean {
        for (i in start.coerceAtLeast(0) until end.coerceAtMost(working.size)) {
            if (!working[i].isWhitespace()) return true
        }
        return false
    }

    private fun blankRange(working: CharArray, start: Int, end: Int): Boolean {
        var changed = false
        for (i in start.coerceAtLeast(0) until end.coerceAtMost(working.size)) {
            val c = working[i]
            if (c != '\n' && c != '\r' && c != ' ') {
                working[i] = ' '
                changed = true
            }
        }
        return changed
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

    private fun markFromPosition(
        text: String,
        lines: List<String>,
        lineStarts: IntArray,
        pos: SourcePosition,
        message: String,
        isSemantic: Boolean,
        exprEndOffset: Int? = null,
    ): CodeMark {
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
        var startCol = if (col == lineText.length && col > 0) col - 1 else col
        var endCol = if (col == lineText.length) {
            lineText.length
        } else {
            val tokenEnd = tokenSpanEnd(lineText, col, isSemantic)
            val exprEndCol = exprEndOffset?.let { (it - lineStarts[lineIdx]).coerceIn(tokenEnd, lineText.length) }
            maxOf(tokenEnd, exprEndCol ?: tokenEnd)
        }
        // If a semantic mismatch highlights an expression immediately wrapped in matching `(...)` on this line, include the parens.
        if (isSemantic && exprEndOffset != null) {
            while (startCol > 0 && endCol < lineText.length && lineText[startCol - 1] == '(' && lineText[endCol] == ')') {
                startCol--
                endCol++
            }
        }
        return CodeMark(
            start = Place(lineIdx, startCol),
            end = Place(lineIdx, maxOf(startCol + 1, endCol).coerceAtMost(lineText.length)),
            error = true,
            message = trimmed,
        )
    }

    /**
     * Computes the end column (exclusive) of the token, literal, or parenthesized expression starting at [col] on [line].
     */
    private fun tokenSpanEnd(line: String, col: Int, isSemantic: Boolean): Int {
        if (col >= line.length) return line.length
        val c = line[col]

        // Triple-quoted string literal `"""..."""`.
        if (c == '"' && col + 2 < line.length && line[col + 1] == '"' && line[col + 2] == '"') {
            val close = line.indexOf("\"\"\"", col + 3)
            return if (close >= 0) close + 3 else line.length
        }

        // Double-quoted string literal `"..."` (respecting escapes and `${...}` template braces).
        if (c == '"') {
            var i = col + 1
            var braceDepth = 0
            while (i < line.length) {
                val ch = line[i]
                if (ch == '\\' && braceDepth == 0) {
                    i += 2
                    continue
                }
                if (ch == '$' && i + 1 < line.length && line[i + 1] == '{') {
                    braceDepth++
                    i += 2
                    continue
                }
                if (braceDepth > 0) {
                    if (ch == '{') braceDepth++
                    else if (ch == '}') braceDepth--
                    i++
                    continue
                }
                if (ch == '"') return i + 1
                i++
            }
            return line.length
        }

        // Character literal `'...'`.
        if (c == '\'') {
            var i = col + 1
            while (i < line.length) {
                if (line[i] == '\\') {
                    i += 2
                    continue
                }
                if (line[i] == '\'') return i + 1
                i++
            }
            return line.length
        }

        // Backtick-quoted identifier `` `...` ``.
        if (c == '`') {
            val close = line.indexOf('`', col + 1)
            return if (close >= 0) close + 1 else line.length
        }

        // Numeric literal (`123`, `3.14`, `0xFF_00`, `1_000L`, `1.5e-2f`).
        if (c.isDigit()) {
            return scanNumberEnd(line, col)
        }

        // Identifier or keyword.
        if (isWordChar(c)) {
            var end = col + 1
            while (end < line.length && isWordChar(line[end])) end++
            return end
        }

        // Parenthesized expression on a semantic error (e.g. `val x: Int = ("a" + "b")`).
        if (isSemantic && c == '(') {
            val close = findMatchingParenOnLine(line, col)
            if (close > col) return close + 1
        }

        // Member navigation `.member` or `?.member` (highlight the whole access, not only `.`).
        if (c == '.' && (col + 1 >= line.length || line[col + 1] != '.')) {
            val memberEnd = scanFollowingIdentifierEnd(line, col + 1)
            if (memberEnd > col + 1) return memberEnd
        }
        if (c == '?' && col + 1 < line.length && line[col + 1] == '.') {
            val memberEnd = scanFollowingIdentifierEnd(line, col + 2)
            return if (memberEnd > col + 2) memberEnd else col + 2
        }

        // Multi-character Kotlin operators (`===`, `!==`, `..<`, `==`, `!=`, `<=`, `>=`, `&&`, `||`, `+=`, `?:`, `!!`, `->`, `::`, `..`, ...).
        for (op in MULTI_CHAR_OPERATORS) {
            if (line.startsWith(op, col)) return col + op.length
        }

        return (col + 1).coerceAtMost(line.length)
    }

    private fun scanNumberEnd(line: String, start: Int): Int {
        var i = start
        if (line[i] == '0' && i + 1 < line.length && (line[i + 1] == 'x' || line[i + 1] == 'X' || line[i + 1] == 'b' || line[i + 1] == 'B')) {
            i += 2
            while (i < line.length && (line[i].isDigit() || line[i] in 'a'..'f' || line[i] in 'A'..'F' || line[i] == '_')) i++
        } else {
            while (i < line.length && (line[i].isDigit() || line[i] == '_')) i++
            if (i + 1 < line.length && line[i] == '.' && line[i + 1].isDigit()) {
                i++
                while (i < line.length && (line[i].isDigit() || line[i] == '_')) i++
            }
            if (i < line.length && (line[i] == 'e' || line[i] == 'E')) {
                var j = i + 1
                if (j < line.length && (line[j] == '+' || line[j] == '-')) j++
                if (j < line.length && line[j].isDigit()) {
                    i = j
                    while (i < line.length && (line[i].isDigit() || line[i] == '_')) i++
                }
            }
        }
        while (i < line.length && line[i] in charArrayOf('u', 'U', 'l', 'L', 'f', 'F')) i++
        return i
    }

    private fun scanFollowingIdentifierEnd(line: String, from: Int): Int {
        var i = from
        while (i < line.length && (line[i] == ' ' || line[i] == '\t')) i++
        if (i >= line.length || !(line[i].isLetter() || line[i] == '_')) return from
        while (i < line.length && isWordChar(line[i])) i++
        return i
    }

    private fun findMatchingParenOnLine(line: String, openCol: Int): Int {
        var depth = 0
        var inStr = false
        var inChar = false
        var i = openCol
        while (i < line.length) {
            val ch = line[i]
            if (inStr) {
                if (ch == '\\') {
                    i += 2
                    continue
                }
                if (ch == '"') inStr = false
                i++
                continue
            }
            if (inChar) {
                if (ch == '\\') {
                    i += 2
                    continue
                }
                if (ch == '\'') inChar = false
                i++
                continue
            }
            when (ch) {
                '"' -> inStr = true
                '\'' -> inChar = true
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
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
        private const val MAX_DIAGNOSTICS = 20
        private const val MAX_RECOVERY_PASSES = 24
        private const val LARGE_TEXT_RECOVERY_THRESHOLD = 50_000
        private const val LARGE_TEXT_RECOVERY_PASSES = 4
        private val PLACE_SUFFIX = Regex("""\s+at \[[^\]]*:\d+:\d+]$""")
        private val CASCADE_NAME_REGEX = Regex(
            """(?:^|Function or class )`([A-Za-z_][A-Za-z0-9_]*)` is not declared|(?:Super class|Class|Unknown type) `([A-Za-z_][A-Za-z0-9_]*)` not found""",
        )
        private val DECL_MODIFIERS = setOf(
            "private", "protected", "internal", "public", "open", "final", "abstract", "override",
            "sealed", "data", "enum", "inner", "value", "inline", "infix", "operator", "tailrec",
            "const", "lateinit", "vararg", "suspend", "companion",
        )
        private val MULTI_CHAR_OPERATORS = listOf(
            "===", "!==", "..<",
            "==", "!=", "<=", ">=", "&&", "||", "+=", "-=", "*=", "/=", "%=",
            "++", "--", "?:", "?.", "!!", "..", "->", "::",
        )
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
