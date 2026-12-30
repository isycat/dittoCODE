@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import ditto.ide.code.warn
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiRecursiveElementWalkingVisitor
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtConstantExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtLambdaArgument
import org.jetbrains.kotlin.psi.KtPrefixExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtPsiUtil
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * The parameter-name hints IntelliJ draws before an argument that says nothing of itself: a literal (a number, a
 * character, `true`, `false`, `null`, a string without templates, a negated number) given to a parameter of a function
 * whose parameter names are known (a JDK method's from its source; not another Java method's, which a compiled class
 * does not keep). A named argument, a lambda, a spread argument and a vararg's elements get none.
 */
internal object KotlinParameterHints {
    /** [text] to draw before the argument at [offset] of the analysed text. */
    class Hint(val offset: Int, val text: String)

    /** Count of `all()` calls answered by the O(edited body) incremental hint reuse path, for tests. */
    internal var incrementalHintHits: Int = 0
        private set

    /** Parameter-name and type hints of [resolved] in one tree walk (or only the edited body after an incremental edit), sorted by offset. */
    fun all(resolved: KotlinAnalysis.Resolved): List<Hint> {
        resolved.cachedHints?.let { return it }
        val inc = resolved.incrementalHints
        val result = if (inc != null) {
            val out = ArrayList<Hint>(inc.previous.size + 8)
            for (hint in inc.previous) if (hint.offset < inc.oldStart) out += hint
            val inner = ArrayList<Hint>()
            collectIn(resolved, inc.newBody, inner)
            if (inner.size > 1) inner.sortBy { it.offset }
            out.addAll(inner)
            val delta = inc.delta
            for (hint in inc.previous) if (hint.offset >= inc.oldEnd) {
                out += if (delta == 0) hint else Hint(hint.offset + delta, hint.text)
            }
            incrementalHintHits++
            out
        } else {
            val out = ArrayList<Hint>()
            collectIn(resolved, resolved.file, out)
            if (out.size > 1) out.sortBy { it.offset }
            out
        }
        resolved.cachedHints = result
        resolved.incrementalHints = null
        return result
    }

    private fun collectIn(resolved: KotlinAnalysis.Resolved, root: PsiElement, out: MutableList<Hint>) {
        val analysis = KotlinIntentions.Analysis(resolved)
        val typeText = KotlinTypeText(resolved)
        var saidCall = false
        var saidType = false
        root.accept(object : PsiRecursiveElementWalkingVisitor() {
            override fun visitElement(element: PsiElement) {
                when (element) {
                    is KtCallExpression -> try {
                        collectCallHints(analysis, element, out)
                    } catch (failure: Throwable) {
                        if (!saidCall) warn("a hint of ${element.containingFile.name} could not be read: ${failure.stackTraceToString()}")
                        saidCall = true
                    }
                    is KtProperty -> try {
                        collectTypeHint(analysis, typeText, element, out)
                    } catch (failure: Throwable) {
                        if (!saidType) warn("a hint of ${element.containingFile.name} could not be read: ${failure.stackTraceToString()}")
                        saidType = true
                    }
                }
                super.visitElement(element)
            }
        })
    }

    fun of(resolved: KotlinAnalysis.Resolved): List<Hint> {
        val analysis = KotlinIntentions.Analysis(resolved)
        val out = ArrayList<Hint>()
        read(resolved.file.collectDescendantsOfType<KtCallExpression>()) { call -> collectCallHints(analysis, call, out) }
        return out.sortedBy { it.offset }
    }

    private fun collectCallHints(analysis: KotlinIntentions.Analysis, call: KtCallExpression, out: MutableList<Hint>) {
        val arguments = call.valueArgumentList?.arguments?.takeIf { list -> list.any { !it.isNamed() && !it.isSpread && literal(it.getArgumentExpression()) } } ?: return
        val function = analysis.function(call) ?: return
        // A JDK method's names are its source's; another Java method's, read from a class file, name nothing.
        val names = analysis.resolved.parameterNames(function) ?: return
        val parameters = analysis.parameters(call) ?: return
        for (argument in arguments) {
            if (argument.isNamed() || argument.isSpread || argument is KtLambdaArgument || !literal(argument.getArgumentExpression())) continue
            val parameter = parameters[argument]?.takeIf { !it.isVararg } ?: continue
            val name = names.getOrNull(function.fir.valueParameters.indexOf(parameter)) ?: continue
            if (name.isEmpty() || name.startsWith("<") || name.startsWith("_")) continue
            out += Hint(argument.textRange.startOffset, "$name:")
        }
    }

    /**
     * The type hints IntelliJ draws after a `val` or `var` with no type written (`: Int`), local or not, as its type
     * says it with short names; not where the type is plain from what it is given: a constructor call (`Point(1, 2)`),
     * a literal (`5`, `"text"`), or where the compiler cannot type it.
     */
    fun types(resolved: KotlinAnalysis.Resolved): List<Hint> {
        val analysis = KotlinIntentions.Analysis(resolved)
        val text = KotlinTypeText(resolved)
        val out = ArrayList<Hint>()
        read(resolved.file.collectDescendantsOfType<KtProperty>()) { property -> collectTypeHint(analysis, text, property, out) }
        return out
    }

    private fun collectTypeHint(analysis: KotlinIntentions.Analysis, text: KotlinTypeText, property: KtProperty, out: MutableList<Hint>) {
        if (property.typeReference != null) return
        val initializer = KtPsiUtil.safeDeparenthesize(property.initializer ?: return) ?: return
        if (literal(initializer) || constructed(analysis, initializer)) return
        val type = with(KotlinIntentions) { analysis.declaredType(property) } ?: return
        if (type is org.jetbrains.kotlin.fir.types.ConeErrorType) return
        val name = property.nameIdentifier ?: return
        out += Hint(name.textRange.endOffset, ": " + text.render(text.approximate(type)).ifEmpty { return })
    }

    /**
     * [hint] of each of [elements]. One it fails on, as where a JDK source can't be read, goes without its hint, and the
     * rest keep theirs; why is said once a file.
     */
    private inline fun <E : KtExpression> read(elements: List<E>, hint: (E) -> Unit) {
        var said = false
        for (element in elements) try {
            hint(element)
        } catch (failure: Throwable) {
            if (!said) warn("a hint of ${element.containingFile.name} could not be read: ${failure.stackTraceToString()}")
            said = true
        }
    }

    /** Whether [e] is a call of a constructor, its class named there, as `Point(1, 2)` or `shapes.Point(1, 2)`. */
    private fun constructed(analysis: KotlinIntentions.Analysis, e: KtExpression): Boolean {
        val call = when (e) {
            is KtCallExpression -> e
            is org.jetbrains.kotlin.psi.KtDotQualifiedExpression -> e.selectorExpression as? KtCallExpression
            else -> null
        } ?: return false
        return analysis.function(call) is org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
    }

    /** Whether [e] is a literal: it says nothing of what it is for. */
    private fun literal(e: KtExpression?): Boolean = when (val inner = KtPsiUtil.safeDeparenthesize(e ?: return false)) {
        is KtConstantExpression -> true
        is KtStringTemplateExpression -> !inner.hasInterpolation()
        is KtPrefixExpression -> (inner.operationToken == KtTokens.MINUS || inner.operationToken == KtTokens.PLUS) && inner.baseExpression is KtConstantExpression
        else -> false
    }
}
