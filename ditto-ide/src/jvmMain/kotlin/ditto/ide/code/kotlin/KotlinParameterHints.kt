@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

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
        for (call in resolved.file.collectDescendantsOfType<KtCallExpression>()) {
            val arguments = call.valueArgumentList?.arguments?.takeIf { list -> list.any { !it.isNamed() && !it.isSpread && literal(it.getArgumentExpression()) } } ?: continue
            val function = analysis.function(call) ?: continue
            // A JDK method's names are its source's; another Java method's, read from a class file, name nothing.
            val names = analysis.resolved.parameterNames(function) ?: continue
            val parameters = analysis.parameters(call) ?: continue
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

    /** Whether [e] is a literal: it says nothing of what it is for. */
    private fun literal(e: KtExpression?): Boolean = when (val inner = KtPsiUtil.safeDeparenthesize(e ?: return false)) {
        is KtConstantExpression -> true
        is KtStringTemplateExpression -> !inner.hasInterpolation()
        is KtPrefixExpression -> (inner.operationToken == KtTokens.MINUS || inner.operationToken == KtTokens.PLUS) && inner.baseExpression is KtConstantExpression
        else -> false
    }
}
