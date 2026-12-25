@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import ditto.ide.code.warn
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtConstantExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtLambdaArgument
import org.jetbrains.kotlin.psi.KtPrefixExpression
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

    fun of(resolved: KotlinAnalysis.Resolved): List<Hint> {
        val analysis = KotlinIntentions.Analysis(resolved)
        val out = ArrayList<Hint>()
        read(resolved.file.collectDescendantsOfType<KtCallExpression>()) { call ->
            val arguments = call.valueArgumentList?.arguments?.takeIf { list -> list.any { !it.isNamed() && !it.isSpread && literal(it.getArgumentExpression()) } } ?: return@read
            val function = analysis.function(call) ?: return@read
            // A JDK method's names are its source's; another Java method's, read from a class file, name nothing.
            val names = analysis.resolved.parameterNames(function) ?: return@read
            val parameters = analysis.parameters(call) ?: return@read
            for (argument in arguments) {
                if (argument.isNamed() || argument.isSpread || argument is KtLambdaArgument || !literal(argument.getArgumentExpression())) continue
                val parameter = parameters[argument]?.takeIf { !it.isVararg } ?: continue
                val name = names.getOrNull(function.fir.valueParameters.indexOf(parameter)) ?: continue
                if (name.isEmpty() || name.startsWith("<") || name.startsWith("_")) continue
                out += Hint(argument.textRange.startOffset, "$name:")
            }
        }
        return out.sortedBy { it.offset }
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
        read(resolved.file.collectDescendantsOfType<org.jetbrains.kotlin.psi.KtProperty>()) { property ->
            if (property.typeReference != null) return@read
            val initializer = KtPsiUtil.safeDeparenthesize(property.initializer ?: return@read) ?: return@read
            if (literal(initializer) || constructed(analysis, initializer)) return@read
            val type = with(KotlinIntentions) { analysis.declaredType(property) } ?: return@read
            if (type is org.jetbrains.kotlin.fir.types.ConeErrorType) return@read
            val name = property.nameIdentifier ?: return@read
            out += Hint(name.textRange.endOffset, ": " + text.render(text.approximate(type)).ifEmpty { return@read })
        }
        return out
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
