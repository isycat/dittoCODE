@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtConstantExpression
import org.jetbrains.kotlin.psi.KtDestructuringDeclarationEntry
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtReturnExpression
import org.jetbrains.kotlin.psi.KtSimpleNameStringTemplateEntry
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.psi.KtThisExpression
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.KtValueArgumentName
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * Putting a component back where it is called: the call gives way to what the component's function does, each
 * parameter read as what this call gave it, or its default. The reverse of [InterfaceExtract]; the function stays,
 * for the other places that call it.
 */
object InterfaceInline {
    /** What was worked out: the edits to make, or [why] there are none. */
    class Inlined(val written: InterfaceEdits.Written?, val why: String?)

    /**
     * The edits that put, in place of the call written as the [length] characters from [start] of [resolved]'s
     * file, what the function it calls does. The function is one of the module's sources, in any of its files.
     */
    fun inline(resolved: KotlinAnalysis.Resolved, start: Int, length: Int): Inlined {
        fun no(why: String) = Inlined(null, why)
        val file = resolved.file
        val text = file.text
        val call = InterfaceEdits.callAt(file, start, length) ?: return no("no call is written there")
        val callee = call.calleeExpression as? KtNameReferenceExpression ?: return no("no call of a function is written there")
        val name = callee.getReferencedName()
        val rawFunction = ((resolved.references[callee] as? FirNamedFunctionSymbol)?.source as? KtPsiSourceElement)?.psi as? KtNamedFunction
            ?: return no("$name is not written in the project's code")
        val function = fullFunction(rawFunction)
        if (call.parent !is KtBlockExpression) return no("the call is not on a line of its own inside braces")
        val body = function.bodyExpression ?: return no("$name does nothing")
        val statements = if (body is KtBlockExpression) body.statements else listOf(body)
        if (statements.isEmpty()) return no("$name does nothing")
        if (body.collectDescendantsOfType<KtReturnExpression>().isNotEmpty()) return no("$name returns from its middle")
        if (function.typeParameters.isNotEmpty()) return no("$name is written for more than one type")

        // What each parameter is given: by this call, or its default.
        val parameters = function.valueParameters
        if (parameters.any { it.isVarArg }) return no("$name takes any number of values")
        val given = HashMap<String, KtExpression>()
        var place = 0
        for (argument in call.valueArgumentList?.arguments.orEmpty()) {
            val expression = argument.getArgumentExpression() ?: return no("the call is not whole")
            val named = argument.getArgumentName()?.asName?.asString()
            val parameter = named ?: parameters.getOrNull(place++)?.name ?: return no("the call gives $name more than it takes")
            given[parameter] = expression
        }
        call.lambdaArguments.firstOrNull()?.getLambdaExpression()?.let { lambda ->
            given[parameters.lastOrNull()?.name ?: return no("the call gives $name more than it takes")] = lambda
        }
        for (parameter in parameters) {
            val parameterName = parameter.name ?: return no("$name is not whole")
            if (parameterName !in given) given[parameterName] = parameter.defaultValue ?: return no("the call does not give $name its $parameterName")
        }
        // A name the function gives to something else inside would be read as that.
        val declared = body.collectDescendantsOfType<KtNamedDeclaration> { it is KtProperty || it is KtParameter || it is KtDestructuringDeclarationEntry || it is KtNamedFunction }
        declared.firstOrNull { it.name in given }?.let { return no("$name names something else ${it.name} inside") }

        // Each place the function reads a parameter, and what stands there instead.
        val edits = ArrayList<KotlinEdit>()
        val before = ArrayList<String>()
        val bodyText = function.containingFile.text
        // From where the first line of what it does begins, where it has a line of its own.
        val first = statements.first().textRange.startOffset
        val from = (bodyText.lastIndexOf('\n', first - 1) + 1).takeIf { bodyText.substring(it, first).isBlank() } ?: first
        val bodyIndent = indentAt(bodyText, first)
        val references = body.collectDescendantsOfType<KtNameReferenceExpression> { reference ->
            reference.getReferencedName() in given && reference.parent !is KtValueArgumentName &&
                (reference.parent as? KtQualifiedExpression)?.selectorExpression !== reference &&
                ((reference.parent as? KtCallExpression)?.parent as? KtQualifiedExpression)?.selectorExpression !== reference.parent
        }.groupBy { it.getReferencedName() }
        for ((parameter, value) in given) {
            val uses = references[parameter].orEmpty()
            if (uses.isEmpty()) continue
            val lambda = value as? KtLambdaExpression
            // Content given in braces, called with nothing: what it holds stands where it was called.
            val called = uses.map { it.parent as? KtCallExpression }
            val unfolds = lambda != null && lambda.valueParameters.isEmpty() && uses.size == 1 &&
                called.all { it != null && it.calleeExpression === uses[0] && it.valueArguments.isEmpty() && it.parent is KtBlockExpression }
            when {
                unfolds -> {
                    val held = lambda!!.bodyExpression?.statements.orEmpty()
                    val at = called[0]!!
                    val replacement = if (held.isEmpty()) "" else {
                        val source = value.containingFile.text
                        val first = held.first().textRange.startOffset
                        reindented(source.substring(first, held.last().textRange.endOffset), indentAt(source, first), indentAt(bodyText, at.textRange.startOffset))
                    }
                    edits += if (replacement.isEmpty()) lineOf(bodyText, at) else KotlinEdit(at.textRange.startOffset, at.textRange.endOffset, replacement)
                }
                // Content given in braces and handed on whole stands where it is handed on.
                lambda != null && uses.size == 1 && uses[0].parent is KtValueArgument -> {
                    val source = value.containingFile.text
                    val use = uses[0]
                    edits += KotlinEdit(
                        use.textRange.startOffset, use.textRange.endOffset,
                        reindented(value.text, indentAt(source, value.textRange.startOffset), indentAt(bodyText, use.textRange.startOffset)),
                    )
                }
                lambda == null && (simple(value) || uses.size == 1) -> for (use in uses) {
                    val entry = use.parent as? KtSimpleNameStringTemplateEntry
                    edits += when {
                        // `$label` in a string: a string given reads on as text, a name as `$name`, anything else in `${}`.
                        entry != null -> KotlinEdit(entry.textRange.startOffset, entry.textRange.endOffset, plain(value) ?: if (value is KtNameReferenceExpression) "$" + value.text else "\${${value.text}}")
                        else -> KotlinEdit(use.textRange.startOffset, use.textRange.endOffset, if (simple(value) || whole(use)) value.text else "(${value.text})")
                    }
                }
                else -> {
                    // Read more than once, or content called with something: worked out once, under the parameter's name.
                    if (taken(call, parameter)) return no("$name reads its $parameter more than once, and the name $parameter is taken here")
                    val type = if (lambda != null) parameters.first { it.name == parameter }.typeReference?.text?.let { ": $it" }.orEmpty() else ""
                    before += "val $parameter$type = ${value.text}"
                }
            }
        }
        // What the function names at its top would hide the same name here from what follows the call.
        for (own in statements.filterIsInstance<KtNamedDeclaration>()) {
            val ownName = own.name ?: continue
            if (taken(call, ownName)) return no("$name names a $ownName of its own, and the name is taken here")
        }
        val to = statements.last().textRange.endOffset
        val inside = edits.sortedByDescending { it.start }.fold(StringBuilder(bodyText.substring(from, to))) { out, edit -> out.replace(edit.start - from, edit.end - from, edit.text) }.toString()
        val indent = indentAt(text, call.textRange.startOffset)
        val written = (before + inside.trimEnd().lines().map { it.removePrefix(bodyIndent).trimEnd() }).joinToString("\n") { if (it.isEmpty()) it else indent + it }.removePrefix(indent)
        if (written.isBlank()) return no("$name shows nothing as it is called here")

        // What the function's file imports for it, where this file does not.
        val imports = LinkedHashSet<FqName>()
        val source = function.containingKtFile
        if (source !== file) {
            val names = Regex("[A-Za-z_][A-Za-z0-9_]*").findAll(inside).mapTo(HashSet()) { it.value }
            val have = file.importDirectives.mapNotNullTo(HashSet()) { it.importedFqName?.takeIf { _ -> !it.isAllUnder && it.aliasName == null } }
            for (directive in source.importDirectives) {
                val imported = directive.importedFqName ?: continue
                if (directive.isAllUnder || directive.aliasName != null || imported in have) continue
                if (imported.shortName().asString() in names) imports += imported
            }
        }
        val importing = KotlinIntentions.importEdits(file, imports)
        val at = call.textRange.startOffset + importing.filter { it.end <= call.textRange.startOffset }.sumOf { it.text.length - (it.end - it.start) }
        val change = KotlinChange(importing + KotlinEdit(call.textRange.startOffset, call.textRange.endOffset, written), at + written.length)
        return Inlined(InterfaceEdits.Written(change, at, written.length), null)
    }

    private fun fullFunction(function: KtNamedFunction): KtNamedFunction {
        val fullText = function.containingKtFile.getUserData(KotlinAnalysis.FULL_SOURCE_TEXT) ?: return function
        val reparsed = KtPsiFactory(function.project, markGenerated = false).createFile(function.containingKtFile.name, fullText)
        val start = function.textRange.startOffset
        val leaf = reparsed.findElementAt(start) ?: return function
        return generateSequence<PsiElement>(leaf) { it.parent }
            .filterIsInstance<KtNamedFunction>()
            .firstOrNull { it.textRange.startOffset == start }
            ?: function
    }

    /** Whether [value] reads the same however often and wherever it is written: a name, a literal, a chain of names. */
    private fun simple(value: KtExpression): Boolean = when (value) {
        is KtNameReferenceExpression, is KtConstantExpression, is KtThisExpression -> true
        is KtStringTemplateExpression -> value.entries.none { it.expression != null }
        is KtDotQualifiedExpression -> simple(value.receiverExpression) && value.selectorExpression is KtNameReferenceExpression
        else -> false
    }

    /** What [value] says where it is a string with nothing worked out in it, as it is written between its quotes. */
    private fun plain(value: KtExpression): String? =
        (value as? KtStringTemplateExpression)?.takeIf { simple(it) && !it.text.startsWith("\"\"\"") }?.text?.removeSurrounding("\"")

    /** Whether what stands in place of [use] is read whole whatever it is: a value given to a call, or one in brackets. */
    private fun whole(use: KtNameReferenceExpression): Boolean = use.parent.let { it is KtValueArgument || it is KtParenthesizedExpression || it is KtProperty }

    /** Whether the code round [call], in the declaration it stands in, names something [name] outside the call. */
    private fun taken(call: KtCallExpression, name: String): Boolean {
        val around = generateSequence<PsiElement>(call) { it.parent }.filterIsInstance<KtNamedFunction>().lastOrNull() ?: return true
        val range = call.textRange
        fun outside(element: PsiElement) = element.textRange.endOffset <= range.startOffset || element.textRange.startOffset >= range.endOffset
        return around.collectDescendantsOfType<KtNameReferenceExpression> { it.getReferencedName() == name && it.parent !is KtValueArgumentName && outside(it) }.isNotEmpty() ||
            around.collectDescendantsOfType<KtNamedDeclaration> { it.name == name && outside(it) && it !== around }.isNotEmpty()
    }

    /** The edit that takes the whole line [statement] stands alone on away. */
    private fun lineOf(text: String, statement: PsiElement): KotlinEdit {
        val start = text.lastIndexOf('\n', statement.textRange.startOffset - 1) + 1
        val end = text.indexOf('\n', statement.textRange.endOffset).let { if (it < 0) text.length else it + 1 }
        val alone = text.substring(start, statement.textRange.startOffset).isBlank() && text.substring(statement.textRange.endOffset, end).isBlank()
        return if (alone) KotlinEdit(start, end, "") else KotlinEdit(statement.textRange.startOffset, statement.textRange.endOffset, "")
    }

    /** [lines], whose lines after the first are indented by [from], indented by [to] instead. */
    private fun reindented(lines: String, from: String, to: String): String =
        lines.lines().mapIndexed { i, line -> if (i == 0 || line.isBlank()) line.trimEnd() else to + line.removePrefix(from) }.joinToString("\n")

    private fun indentAt(text: String, offset: Int): String {
        val start = if (offset <= 0) 0 else text.lastIndexOf('\n', offset - 1) + 1
        var end = start
        while (end < text.length && (text[end] == ' ' || text[end] == '\t')) end++
        return text.substring(start, end)
    }
}
