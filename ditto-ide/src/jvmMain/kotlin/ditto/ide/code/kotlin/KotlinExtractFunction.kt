package ditto.ide.code.kotlin

import ditto.ide.code.kotlin.KotlinIntentions.Change
import ditto.ide.code.kotlin.KotlinIntentions.Edit
import ditto.ide.code.kotlin.KotlinIntentions.importEdits
import ditto.ide.code.kotlin.KotlinIntentions.indentOf
import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirTypeParameterSymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.fir.types.ConeErrorType
import org.jetbrains.kotlin.fir.types.ConeFlexibleType
import org.jetbrains.kotlin.fir.types.ConeIntersectionType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.ConeTypeParameterType
import org.jetbrains.kotlin.fir.types.isNothing
import org.jetbrains.kotlin.fir.types.isUnit
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.psi.*
import org.jetbrains.kotlin.psi.psiUtil.getParentOfTypeAndBranch
import org.jetbrains.kotlin.psi.psiUtil.getQualifiedExpressionForSelector
import org.jetbrains.kotlin.psi.psiUtil.getStrictParentOfType
import org.jetbrains.kotlin.psi.psiUtil.parents
import org.jetbrains.kotlin.psi.psiUtil.parentsWithSelf

/**
 * Extract function (IntelliJ's Refactor > Extract > Function, Ctrl+Alt+M) for Kotlin, a port of the K2 Kotlin plugin's
 * (IntelliJ IDEA 2025.3, Apache 2.0: `KotlinFirExtractFunctionHandler`, `ExtractionData`, `ExtractionDataAnalyzer`,
 * `AbstractExtractionDataAnalyzer`, `inferParametersInfo`, `ControlFlowBuilder`, `OutputValueBoxer`,
 * `ExtractFunctionGenerator`, the Analysis API's `computeExitPointSnapshot`): the statements or the expression
 * selected, the declaration they go beside ([Selection.sibling]), what they read that is not there ([parameters]), what
 * they give back (their value, a `return`, a `break`, the variables they change or declare for code after them), and
 * the text the function and its call make, as one change. IntelliJ copies the code beside its new place and sees which
 * references break; this does the same, by analysing the text with the code copied there. IntelliJ edits its tree and
 * reformats the declaration; this writes the same text as edits, laid out as that formatter lays it.
 */
object KotlinExtractFunction {
    /**
     * IntelliJ's `ExtractionOptions` and `ExtractionGeneratorOptions` as its refactoring runs it, the name taken where none is suggested, and
     * whether the same code elsewhere is called in place of too (the duplicates IntelliJ offers to replace).
     */
    class Options(
        val defaultName: String = "extracted",
        val inferUnitTypeForUnusedValues: Boolean = true,
        val enableListBoxing: Boolean = false,
        val captureLocalFunctions: Boolean = false,
        val allowExpressionBody: Boolean = true,
        val processDuplicates: Boolean = false,
    )

    /**
     * The code to extract: its [elements] (statements of one block, or one expression), where they are, and the
     * declaration the function is written beside; or a part of a string ([substring], its string the element), which
     * is extracted as a string (or the literal it reads as) of its own, as found again with [siblingAt] and [target].
     */
    class Selection internal constructor(
        val range: IntRange, internal val elements: List<KtExpression>, internal val sibling: KtElement, internal val insertBefore: Boolean,
        internal val substring: KotlinIntroduceVariable.Substring? = null, internal val siblingAt: Int? = null, internal val target: Int = 0,
    )

    /** What [find] found, or [why] there is nothing to extract. */
    class Found(val selection: Selection?, val why: String?, val targets: List<String> = emptyList())

    /**
     * The function extracted: the [change] that makes it, where its name is in the declaration ([declared], in the text
     * made) and in each call ([calls]), where the caret goes, the names suggested for it, the first the one written, and
     * what it breaks ([conflicts], IntelliJ's messages: what the code reads that the function cannot), which the person
     * sees before it is made.
     */
    class Extracted(
        val change: Change, val declared: IntRange, val calls: List<IntRange>, val caret: Int, val name: String, val suggestions: List<String>,
        val conflicts: List<String> = emptyList(),
    )

    /**
     * What [extract] came to: the function [extracted], or why it cannot be ([why], IntelliJ's messages, each a line), and
     * the text the function makes as the analysis read it ([made]), for whoever checks it, so it is not read twice.
     */
    class Result(val extracted: Extracted?, val why: List<String>, val made: KotlinAnalysis.Resolved? = null)

    const val NO_EXPRESSION = "Cannot perform refactoring without an expression"
    const val NO_CONTAINER = "Cannot refactor in this place"
    const val NOT_APPLICABLE = "Refactoring is not applicable to this code fragment"
    const val SUPER_CALL = "Cannot extract super-call"
    const val MULTIPLE_EXIT_POINTS = "Selected code fragment has multiple exit points"
    const val OUTPUT_AND_EXIT_POINT = "Selected code fragment has output values as well as alternative exit points"
    const val MULTIPLE_OUTPUT = "Selected code fragment has more than 3 output values:"
    const val USED_OUTSIDE = "Following declarations are used outside of selected code fragment:"
    const val OUT_OF_SCOPE = "Following declarations won't be available outside of extracted function body:"
    const val NOT_DENOTABLE = "Cannot extract method since following types are not denotable in the target scope:"
    const val ERROR_TYPES = "Cannot generate function with erroneous return type"

    // --- What is selected -----------------------------------------------------------------------------------------

    /**
     * What a caret at [offset] with no selection offers to extract (`selectElementsWithTargetParent`'s single element):
     * the expressions round it, innermost first ([KotlinIntroduceVariable.around]); where there are none, the property
     * whose name it is on; else its line.
     */
    fun atCaret(resolved: KotlinAnalysis.Resolved, offset: Int): List<IntRange> {
        KotlinIntroduceVariable.around(resolved, offset).takeIf { it.isNotEmpty() }?.let { return it }
        resolved.file.findElementAt(offset)?.getParentOfTypeAndBranch<KtProperty> { nameIdentifier }?.let { return listOf(it.textRange.startOffset until it.textRange.endOffset) }
        val text = resolved.file.text
        val start = text.lastIndexOf('\n', offset - 1) + 1
        val end = text.indexOf('\n', offset).let { if (it < 0) text.length else it + 1 }
        return listOf(start until end)
    }

    /**
     * The code the selection from [start] to [end] holds (`selectElements`, `findElements(EXPRESSION)`): one expression,
     * or whole statements of one block; [sibling], where given, is the offset of the declaration to write the function
     * beside (IntelliJ's test directive `// SIBLING:`), else the [target]th container's (`getExtractionContainers`:
     * the innermost, then, for a top-level class's body, the file), each named in [Found.targets].
     */
    fun find(resolved: KotlinAnalysis.Resolved, start: Int, end: Int, sibling: Int? = null, target: Int = 0): Found {
        val file = resolved.file
        // Code, or what a selection inside a string is: the string, the expression of a `$x` or `${x}`, or a part of it.
        val code = elementsIn(file, start, end)
        val part = if (code == null) KotlinIntroduceVariable.stringPart(file, start, end) else null
        val (elements, outer) = code ?: part?.let { listOf(it.expression) to (it.substring?.let { s -> s.contentStart until s.contentEnd } ?: it.range) }
            ?: return Found(null, NO_EXPRESSION)
        // An operator's sign, a destructuring entry's name, or a class's or package's name qualifying something.
        elements.singleOrNull()?.let { e ->
            // A class with a companion object names it, a value.
            val companion = (resolved.references[e] as? org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol)?.resolvedCompanionObjectSymbol != null
            if (e is KtOperationReferenceExpression || e is KtDestructuringDeclarationEntry || !companion && KotlinIntroduceVariable.nonExtractableQualifier(resolved, e)) return Found(null, NO_EXPRESSION)
        }
        if (elements.any { it is KtConstructor<*> || it is KtParameter || it is KtTypeAlias || it is KtPropertyAccessor || it is KtFunction && !it.isLocal && it.parent?.parent !is KtScript }) {
            return Found(null, NOT_APPLICABLE)
        }
        // A block, or a whole script, selected: its statements.
        val block = elements.singleOrNull().let { it as? KtBlockExpression ?: (it as? KtScript)?.blockExpression }
        val adjusted = block?.statements?.takeIf { it.isNotEmpty() } ?: elements
        val parent = PsiTreeUtil.findCommonParent(adjusted) ?: return Found(null, NO_CONTAINER)
        val innermost = extractionContainer(parent, adjusted.size == 1) ?: return Found(null, NO_CONTAINER)
        val containers = listOfNotNull(innermost, (innermost as? KtClassBody)?.parent?.parent as? KtFile)
        val container = containers.getOrNull(target) ?: return Found(null, NO_CONTAINER)
        val targets = containers.map(::containerLabel)
        // The comment's declaration, or the element after it (`findElementByCommentPrefix`).
        val explicit = sibling?.let { at ->
            val comment = file.findElementAt(at) ?: return@let null
            val marked = comment.parent as? KtDeclaration
                ?: PsiTreeUtil.skipSiblingsForward(comment, PsiWhiteSpace::class.java, PsiComment::class.java, KtPackageDirective::class.java)
            marked?.parentsWithSelf?.firstOrNull { it is KtElement && (it.parent is KtFile || it.parent is KtClassBody || it.parent is KtBlockExpression) } as? KtElement
        }
        val beside = explicit ?: (if (parent === container) adjusted.first() else parent.parentsWithSelf.firstOrNull { it.parent === container } as? KtElement)
            ?: return Found(null, NO_CONTAINER)
        if (PsiTreeUtil.getParentOfType(parent, KtDeclarationWithBody::class.java, KtClassOrObject::class.java, KtScript::class.java) == null &&
            PsiTreeUtil.getParentOfType(parent, KtProperty::class.java, false) == null
        ) return Found(null, NO_CONTAINER)
        val insertBefore = beside.getStrictParentOfType<KtDeclaration>()?.let { it is KtDeclarationWithBody || it is KtAnonymousInitializer } ?: false
        // The comments the selection starts or ends with go with the code (`PsiChildRange` of the elements found).
        val range = if (adjusted === elements) outer else adjusted.first().textRange.startOffset until adjusted.last().textRange.endOffset
        return Found(Selection(range, adjusted, beside, insertBefore, part?.substring, sibling, target), null, targets)
    }

    /** `findElements(EXPRESSION)`: the selection less the blanks and comments at its ends, as one expression, or as the statements of one block it covers whole. */
    private fun elementsIn(file: KtFile, selectionStart: Int, selectionEnd: Int): Pair<List<KtExpression>, IntRange>? {
        val text = file.text
        var start = selectionStart
        var end = selectionEnd
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        val outer = start until end
        // Blanks and comments at either end are not part of it.
        while (true) {
            while (start < end && text[start].isWhitespace()) start++
            val comment = file.findElementAt(start) as? PsiComment
            if (comment != null && comment.textRange.startOffset == start && comment.textRange.endOffset <= end) start = comment.textRange.endOffset else break
        }
        while (true) {
            while (end > start && text[end - 1].isWhitespace()) end--
            val comment = if (end > 0) file.findElementAt(end - 1) as? PsiComment else null
            if (comment != null && comment.textRange.endOffset == end && comment.textRange.startOffset >= start) end = comment.textRange.startOffset else break
        }
        if (start >= end) return null
        val first = file.findElementAt(start) ?: return null
        val last = file.findElementAt(end - 1) ?: return null
        // One expression covering the selection exactly (the outermost such).
        val parent = PsiTreeUtil.findCommonParent(first, last) ?: return null
        val exact = parent.parentsWithSelf.takeWhile { it.textRange.startOffset == start && it.textRange.endOffset == end }.lastOrNull { it is KtExpression && (it !is KtBlockExpression || it.parent !is KtDeclarationWithBody) }
        if (exact != null) {
            val expression = exact as KtExpression
            // A name that is only part of a call or a qualified expression is no expression of its own.
            if (expression is KtSimpleNameExpression && (expression.parent is KtCallExpression && (expression.parent as KtCallExpression).calleeExpression === expression)) {
                return null
            }
            return listOf(expression) to (expression.textRange.startOffset until expression.textRange.endOffset)
        }
        // Statements of one block (or of the file, or a class body), whole.
        var a: PsiElement = first
        while (a.parent != null && a.parent !== parent) a = a.parent
        var b: PsiElement = last
        while (b.parent != null && b.parent !== parent) b = b.parent
        if (a === parent || b === parent) {
            // The selection is inside one leaf or covers the parent whole.
            val whole = parent.parentsWithSelf.firstOrNull { it is KtExpression } as? KtExpression ?: return null
            if (whole is KtBlockExpression && whole.textRange.startOffset == start && whole.textRange.endOffset == end) return listOf<KtExpression>(whole) to (start until end)
            return null
        }
        if (a.textRange.startOffset != start || b.textRange.endOffset != end) return null
        if (parent !is KtBlockExpression && parent !is KtFile && parent !is KtClassBody && parent !is KtScript) return null
        val out = ArrayList<KtExpression>()
        var e: PsiElement? = a
        while (e != null) {
            when (e) {
                is PsiWhiteSpace, is PsiComment -> {}
                is KtExpression -> out += e
                else -> if (e.text.isNotBlank() && e.text != ";") return null
            }
            if (e === b) break
            e = e.nextSibling
        }
        return out.takeIf { it.isNotEmpty() }?.let { it to outer }
    }

    /** `getExtractionContainers(strict, false)`: the class body or file of the declaration the code is in (that declaration itself where the code is a class's or a file's). */
    /** A container as the list of where to put the function names it: its class, or the file. */
    private fun containerLabel(container: KtElement): String = when (container) {
        is KtClassBody -> (container.parent as? KtClassOrObject)?.let { c ->
            val kind = when {
                c is KtObjectDeclaration && c.isCompanion() -> "companion object"
                c is KtObjectDeclaration -> "object"
                (c as KtClass).isInterface() -> "interface"
                c.isEnum() -> "enum class"
                else -> "class"
            }
            "$kind ${c.name ?: ""}".trim()
        } ?: "class body"
        is KtFile -> "file ${container.name}"
        else -> (container.parent as? KtNamedDeclaration)?.name?.let { "function $it" } ?: "block"
    }

    private fun extractionContainer(element: PsiElement, strict: Boolean): KtElement? {
        fun enclosing(e: PsiElement, strict: Boolean): PsiElement? = (if (strict) e.parents else e.parentsWithSelf).firstOrNull {
            (it is KtDeclarationWithBody && it !is KtFunctionLiteral && !(it is KtNamedFunction && it.name == null)) ||
                it is KtAnonymousInitializer || it is KtClassBody || it is KtFile || it is KtScript
        }
        var declaration = enclosing(element, strict) ?: return null
        if (declaration is KtDeclarationWithBody || declaration is KtAnonymousInitializer) declaration = enclosing(declaration, true) ?: return null
        return when (declaration) {
            is KtScript -> declaration.blockExpression
            // A local function's code goes in the block of the function around it (`getExtractionContainers`).
            is KtDeclarationWithBody -> declaration.bodyExpression as? KtBlockExpression
            is KtAnonymousInitializer -> declaration.body as? KtBlockExpression
            else -> declaration as? KtElement
        }
    }

    // --- Extracting it --------------------------------------------------------------------------------------------

    /**
     * The function [selection] extracts, or why it cannot be: [analyse] analyses a text of the file (its code copied
     * beside the place the function goes, as IntelliJ analyses it there), and the function is named [Options.defaultName]
     * where no name is suggested by what it returns.
     */
    fun extract(resolved: KotlinAnalysis.Resolved, selection: Selection, analyse: (String) -> KotlinAnalysis.Resolved?, options: Options = Options()): Result =
        if (selection.substring != null) extractSubstring(resolved, selection.substring, selection, analyse, options)
        else KotlinExtraction(resolved, selection, analyse, options).run()

    /**
     * A part of a string extracted (`ExtractableSubstringInfo.createExpression`): the part, and each part of a string
     * in the file that reads as it does (`K2SemanticMatcher`'s substrings), written as an entry of its own (`${"cd"}`),
     * whose expression is extracted as any other; the parts the function is not called in keep their text.
     */
    private fun extractSubstring(
        resolved: KotlinAnalysis.Resolved, substring: KotlinIntroduceVariable.Substring, selection: Selection,
        analyse: (String) -> KotlinAnalysis.Resolved?, options: Options,
    ): Result {
        val text = resolved.file.text
        val parts = (if (options.processDuplicates) KotlinIntroduceVariable.substringOccurrences(resolved, substring, resolved.file) else emptyList())
            .filter { it.template !== substring.template } + substring
        val written = parts.sortedBy { it.contentStart }.map { p ->
            val dollar = p.template.interpolationPrefix?.text ?: "$"
            Part(p.contentStart, p.contentEnd, dollar + "{" + p.asCode + "}")
        }
        val code = StringBuilder()
        var from = 0
        for (p in written) {
            code.append(text, from, p.start)
            p.at = code.length
            code.append(p.entry)
            from = p.end
        }
        code.append(text, from, text.length)
        val rewritten = analyse(code.toString()) ?: return Result(null, listOf(NO_CONTAINER))
        val own = written.first { it.start == substring.contentStart }
        val opener = own.entry.indexOf('{') + 1
        val found = find(rewritten, own.at + opener, own.at + own.entry.length - 1, selection.siblingAt?.let { toWritten(written, it) }, selection.target)
        val inner = found.selection ?: return Result(null, listOfNotNull(found.why))
        val result = KotlinExtraction(rewritten, inner, analyse, options).run()
        val made = result.extracted ?: return result
        // The edits back on the file's own text: those in an entry make the part's text; an entry no edit is in is the part again.
        val edits = ArrayList<Edit>()
        val inside = HashMap<Part, MutableList<Edit>>()
        for (e in made.change.edits) {
            val part = written.firstOrNull { e.start < it.at + it.entry.length && it.at < e.end || e.start == e.end && e.start > it.at && e.start < it.at + it.entry.length }
            if (part == null) {
                edits += Edit(fromWritten(written, e.start), fromWritten(written, e.end), e.text)
            } else {
                if (e.start < part.at || e.end > part.at + part.entry.length) return Result(null, listOf(NO_EXPRESSION))
                inside.getOrPut(part) { ArrayList() } += Edit(e.start - part.at, e.end - part.at, e.text)
            }
        }
        for ((part, partEdits) in inside) edits += Edit(part.start, part.end, KotlinIntentions.apply(part.entry, Change(partEdits)))
        edits.sortBy { it.start }
        // Where the text made by the rewritten one is in the text made, the parts kept as they were.
        val kept = written.filter { it !in inside }.map { p -> afterEdits(made.change.edits, p.at) to p.longer }
        fun back(o: Int) = o - kept.filter { it.first < o }.sumOf { it.second }
        fun back(r: IntRange) = back(r.first)..back(r.last)
        val change = Change(edits, made.change.caret?.let(::back), made.change.anchor?.let { fromWritten(written, it) }, made.change.end?.let(::back))
        val extracted = Extracted(change, back(made.declared), made.calls.map(::back), back(made.caret), made.name, made.suggestions, made.conflicts)
        val tree = if (kept.isEmpty()) result.made else analyse(KotlinIntentions.apply(text, change))
        return Result(extracted, result.why, tree)
    }

    /** A part of a string written as an entry of its own: where the part is in the file's text, and where its [entry] is ([at]) in the text written. */
    private class Part(val start: Int, val end: Int, val entry: String) {
        var at = 0
        val longer get() = entry.length - (end - start)
    }

    /** An offset of the file's text in the text with the parts written as entries. */
    private fun toWritten(written: List<Part>, offset: Int): Int = offset + written.filter { it.end <= offset }.sumOf { it.longer }

    /** An offset of the text with the parts written as entries in the file's text: one inside an entry, its part's start. */
    private fun fromWritten(written: List<Part>, offset: Int): Int {
        written.firstOrNull { offset > it.at && offset < it.at + it.entry.length }?.let { return it.start }
        return offset - written.filter { it.at + it.entry.length <= offset }.sumOf { it.longer }
    }

    /** Where [offset] of a text is after [edits] to it. */
    private fun afterEdits(edits: List<Edit>, offset: Int): Int = offset + edits.filter { it.end <= offset }.sumOf { it.text.length - (it.end - it.start) }
}
