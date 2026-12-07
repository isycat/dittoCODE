@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.diagnostics.Severity
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.symbols.impl.FirLocalPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirReceiverParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtValueArgumentName
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * Making a component of part of an interface: a call, with all it holds, or several written one after another,
 * becomes a composable function of its own, written after the declaration it was in, and a call of that function
 * stands where it was. What it read of its
 * surroundings (the function's parameters and values, the lambdas' it stands in, its class's properties) the new
 * function is given, each with its type. Where it uses the scope of a layout it stands in (`Modifier.weight` in a
 * `Row`), the new function is that scope's own (`fun RowScope.Name()`).
 */
object InterfaceExtract {
    /**
     * The edits that make the call written as the [length] characters from [start] of [resolved]'s file a component
     * named [name], or the several statements written there one after another between the same braces
     * ([InterfaceEdits.statements]), one component of them all; null where neither is written there.
     */
    fun extract(resolved: KotlinAnalysis.Resolved, start: Int, length: Int, name: String): InterfaceEdits.Written? {
        val file = resolved.file
        val text = file.text
        val run = InterfaceEdits.runAt(file, start, length) ?: return null
        val from = run.from
        val to = run.to
        // What it reads that is declared outside it and is not the file's or an object's to read from anywhere.
        val types = KotlinTypeText(resolved)
        val given = LinkedHashMap<FirVariableSymbol<*>, String>()
        val names = ArrayList<KtNameReferenceExpression>()
        for (statement in run.statements) {
            (statement as? KtNameReferenceExpression ?: (statement as? KtCallExpression)?.calleeExpression as? KtNameReferenceExpression)?.let { names += it }
            names += statement.collectDescendantsOfType<KtNameReferenceExpression>()
        }
        // The scope it stands in and uses without naming it, as `Modifier.weight` is a row's: the receiver of a
        // lambda or a function round it. Where it calls what is the scope's, the component is that scope's own, as
        // the layout's content is, and is called where the scope is; what it reads of that scope it then reads
        // there. A value of a scope's it only reads is given it like any other. More than one scope called on no
        // function can be written for; the code it would make then says so itself.
        class Use(val read: PsiElement, val scope: String, val type: org.jetbrains.kotlin.fir.types.ConeKotlinType, val called: Boolean)
        val uses = ArrayList<Use>()
        // What is read of a scope that a lambda inside the call brings: still read there, of that lambda's.
        val inside = HashSet<PsiElement>()
        for ((read, receivers) in resolved.implicitReceivers) {
            if (read.containingFile !== file || read.textRange.startOffset < from || read.textRange.endOffset > to) continue
            for (receiver in receivers) {
                val scope = receiver.calleeReference.boundSymbol as? FirReceiverParameterSymbol ?: continue
                // The receiver of a lambda inside the call goes with it.
                val owner = (scope.containingDeclarationSymbol.source as? KtPsiSourceElement)?.psi
                if (owner != null && owner.containingFile === file && owner.textRange.startOffset >= from && owner.textRange.endOffset <= to) {
                    inside += read
                    continue
                }
                val type = types.approximate(scope.resolvedType)
                val value = (resolved.references[read] as? FirPropertySymbol)?.let { it.fir.receiverParameter == null } == true
                uses += Use(read, KotlinTypeText(resolved).render(type), type, called = !value)
            }
        }
        val scope = uses.filter { it.called }.map { it.scope }.distinct().singleOrNull()
        val receiver = scope?.let { own -> types.render(uses.first { it.scope == own }.type) + "." }.orEmpty()
        val ofScope = uses.filter { it.scope == scope }.mapTo(HashSet()) { it.read }
        for (reference in names.distinct().sortedBy { it.textRange.startOffset }) {
            if (reference.parent is KtValueArgumentName || reference in ofScope || reference in inside) continue
            // What is read of something else (`place.x`) is that thing's, which is given whole.
            if ((reference.parent as? KtQualifiedExpression)?.selectorExpression === reference) continue
            val symbol = resolved.references[reference] as? FirVariableSymbol<*> ?: continue
            if (symbol in given) continue
            val declared = (symbol.source as? KtPsiSourceElement)?.psi
            if (declared != null && declared.containingFile === file && declared.textRange.startOffset >= from && declared.textRange.endOffset <= to) continue
            val passed = when (symbol) {
                is FirValueParameterSymbol -> true
                is FirPropertySymbol -> symbol is FirLocalPropertySymbol || memberOfAnInstance(resolved, symbol)
                else -> false
            }
            if (passed) given[symbol] = types.render(types.approximate(symbol.resolvedReturnType))
        }
        val parameters = given.entries.joinToString(", ") { (symbol, type) -> "${symbol.name.asString()}: $type" }
        val arguments = given.keys.joinToString(", ") { it.name.asString() }
        // Its lines as they stand, their indent now that of a function's body.
        val indent = indentAt(text, from)
        val body = text.substring(from, to).lines().mapIndexed { i, line -> if (i == 0) line else line.removePrefix(indent) }
            .joinToString("\n") { if (it.isBlank()) "" else BODY + it }.trimEnd()
        val top = generateSequence(run.first) { it.parent }.first { it.parent is KtFile }
        val function = "\n\n@Composable\nfun $receiver$name($parameters) {\n$body\n}"
        val replacement = "$name($arguments)"
        val imports = LinkedHashSet<FqName>(types.imports)
        val composable = FqName("androidx.compose.runtime.Composable")
        if (file.importDirectives.none { it.importedFqName == composable || it.isAllUnder && it.importedFqName == composable.parent() }) imports += composable
        val before = KotlinIntentions.importEdits(file, imports)
        val edits = before + KotlinIntentions.Edit(from, to, replacement) + KotlinIntentions.Edit(top.textRange.endOffset, top.textRange.endOffset, function)
        val at = from + before.filter { it.end <= from }.sumOf { it.text.length - (it.end - it.start) }
        return InterfaceEdits.Written(KotlinIntentions.Change(edits, at + replacement.length), at, replacement.length)
    }

    /** Whether [property] is one of an instance of a class, which only code of that class reads by its name alone. */
    private fun memberOfAnInstance(resolved: KotlinAnalysis.Resolved, property: FirPropertySymbol): Boolean {
        val owner = property.callableId?.classId ?: return false
        val symbol = resolved.session.symbolProvider.getClassLikeSymbolByClassId(owner) as? FirRegularClassSymbol ?: return false
        return symbol.classKind != ClassKind.OBJECT && symbol.classKind != ClassKind.ENUM_ENTRY
    }

    /**
     * Why the code [after] the edits does not build where the code [before] them did: the first error it has that
     * the other had not, or null where there is none.
     */
    fun broken(before: KotlinAnalysis.Resolved, after: KotlinAnalysis.Resolved): String? {
        val had = before.diagnostics.filter { it.severity == Severity.ERROR }.groupingBy { it.name to it.message }.eachCount().toMutableMap()
        for (error in after.diagnostics.filter { it.severity == Severity.ERROR }) {
            val key = error.name to error.message
            val left = had[key] ?: 0
            if (left == 0) return error.message
            had[key] = left - 1
        }
        return null
    }

    private fun indentAt(text: String, offset: Int): String {
        val start = if (offset <= 0) 0 else text.lastIndexOf('\n', offset - 1) + 1
        var end = start
        while (end < text.length && (text[end] == ' ' || text[end] == '\t')) end++
        return text.substring(start, end)
    }

    private const val BODY = "    "
}
