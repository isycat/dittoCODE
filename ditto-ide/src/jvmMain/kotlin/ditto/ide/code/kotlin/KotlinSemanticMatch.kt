@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.isMarkedNullable
import org.jetbrains.kotlin.fir.types.renderReadable
import org.jetbrains.kotlin.psi.*
import org.jetbrains.kotlin.types.AbstractTypeChecker
import org.jetbrains.kotlin.fir.types.typeContext
import org.jetbrains.kotlin.psi.psiUtil.getQualifiedExpressionForSelector
import org.jetbrains.kotlin.psi.psiUtil.siblings

/**
 * Whether code is the same as other code, as IntelliJ's `K2SemanticMatcher` has it: the same structure, its names
 * reading the same declarations (or ones declared in step in each), its calls the same functions with matching
 * receivers and arguments; what reads a parameter of the function extracted may be any code, the same at every read.
 */
internal class KotlinSemanticMatch(private val resolved: KotlinAnalysis.Resolved, private val index: KotlinExtraction.Index) {
    private val analysis = KotlinIntentions.Analysis(resolved)

    /** A match: the code matched, and what it gives each parameter. */
    class Match(val elements: List<KtElement>, val arguments: Map<PsiElement, KtElement>)

    private class Context(val parameters: MutableMap<PsiElement, KtElement?>) {
        val symbols = HashMap<FirBasedSymbol<*>, FirBasedSymbol<*>>()
    }

    /**
     * Each run of code in [scope] the same as [pattern] (`KotlinPsiRange.match`): as many statements in a row as it
     * has, or one expression, its [parameters] given code each. A match is not looked into for more.
     */
    fun matches(pattern: List<KtElement>, parameters: List<PsiElement>, scope: KtElement): List<Match> {
        val out = ArrayList<Match>()
        scope.accept(object : KtTreeVisitorVoid() {
            // Code only: not a type, an import or a package name.
            override fun visitTypeReference(typeReference: KtTypeReference) = Unit
            override fun visitImportList(importList: KtImportList) = Unit
            override fun visitPackageDirective(directive: KtPackageDirective) = Unit

            override fun visitKtElement(element: KtElement) {
                val range = element.siblings(forward = true, withItself = true).filter(::significant).take(pattern.size).toList()
                val match = if (range.size == pattern.size && range.all { it is KtElement }) match(range.map { it as KtElement }, pattern, parameters) else null
                if (match != null) out += match else super.visitKtElement(element)
            }
        })
        return out
    }

    private fun significant(e: PsiElement) = e !is PsiWhiteSpace && e !is PsiComment && e.textLength > 0

    /** `matchRanges`: [target] matched with [pattern], every parameter given code, or null. */
    fun match(target: List<KtElement>, pattern: List<KtElement>, parameters: List<PsiElement>): Match? {
        if (target.size != pattern.size) return null
        val context = Context(parameters.associateWithTo(LinkedHashMap()) { null })
        for ((t, p) in target.zip(pattern)) if (!same(t, p, context)) return null
        val arguments = LinkedHashMap<PsiElement, KtElement>()
        for ((parameter, argument) in context.parameters) arguments[parameter] = argument ?: return null
        return Match(target, arguments)
    }

    private fun symbol(e: PsiElement?): FirBasedSymbol<*>? = when (e) {
        null -> null
        is KtSimpleNameExpression -> KotlinExtraction.symbolOf(resolved, index, e)
        is KtCallExpression -> e.calleeExpression?.let(::symbol) ?: resolved.calls[e]
        else -> resolved.references[e] ?: resolved.calls[e]
    }

    private fun declared(d: KtDeclaration): FirBasedSymbol<*>? = resolved.declarations[d]?.firstOrNull()

    private fun sameSymbols(t: FirBasedSymbol<*>?, p: FirBasedSymbol<*>?, context: Context): Boolean {
        if (t == null || p == null) return t == null && p == null
        return t == p || context.symbols[t] == p
    }

    private fun sameTypes(t: ConeKotlinType?, p: ConeKotlinType?): Boolean {
        if (t == null || p == null) return t == null && p == null
        return t.isMarkedNullable == p.isMarkedNullable && t.renderReadable() == p.renderReadable()
    }

    /** `elementsMatchOrBothAreNull`: where [p] reads a parameter, [t] is what it is given (the same at every read). */
    private fun argument(t: KtElement?, p: KtElement?, context: Context): Boolean {
        if (t == null || p == null) return t == null && p == null
        if (p is KtSimpleNameExpression) {
            val symbol = symbol(p)
            val read = symbol?.let(KotlinExtraction::psiOf)
            if (read != null && context.parameters.containsKey(read)) {
                // A value of the parameter's type, not what a call calls (a class's or a function's name).
                if (t !is KtExpression || (t.parent as? KtCallExpression)?.calleeExpression === t) return false
                val type = analysis.typeOf(t)
                val expected = (symbol as? FirCallableSymbol<*>)?.resolvedReturnType
                if (type != null && expected != null && !AbstractTypeChecker.isSubtypeOf(resolved.session.typeContext, type, expected)) return false
                val before = context.parameters.put(read, t)
                return before == null || same(before, t, Context(HashMap()))
            }
        }
        return same(t, p, context)
    }

    private fun deparenthesized(e: KtElement): KtElement = if (e is KtExpression) KtPsiUtil.safeDeparenthesize(e) else e

    private fun same(target: KtElement, patternElement: KtElement, context: Context): Boolean {
        if (target === patternElement) return true
        val t = deparenthesized(target)
        val p = deparenthesized(patternElement)
        return when (t) {
            is KtProperty -> p is KtProperty && property(t, p, context)
            is KtBlockExpression -> p is KtBlockExpression && t.statements.size == p.statements.size &&
                t.statements.zip(p.statements).all { (a, b) -> argument(a, b, context) }
            is KtBinaryExpression -> if (p is KtBinaryExpression) {
                t.operationToken == p.operationToken && sameSymbols(symbol(t.operationReference), symbol(p.operationReference), context) &&
                    argument(t.left, p.left, context) && argument(t.right, p.right, context)
            } else call(t, p, context)
            is KtUnaryExpression -> if (p is KtUnaryExpression) {
                t::class == p::class && t.operationToken == p.operationToken && sameSymbols(symbol(t.operationReference), symbol(p.operationReference), context) &&
                    argument(t.baseExpression, p.baseExpression, context)
            } else call(t, p, context)
            is KtConstantExpression -> p is KtConstantExpression && t.text == p.text && sameTypes(resolved.expressionTypes[t], resolved.expressionTypes[p])
            is KtStringTemplateExpression -> p is KtStringTemplateExpression && t.entries.size == p.entries.size &&
                t.entries.zip(p.entries).all { (a, b) -> entry(a, b, context) }
            is KtIfExpression -> p is KtIfExpression && argument(t.condition, p.condition, context) && argument(t.then, p.then, context) && argument(t.`else`, p.`else`, context)
            is KtWhenExpression -> p is KtWhenExpression && t.entries.size == p.entries.size && argument(t.subjectExpression, p.subjectExpression, context) &&
                t.entries.zip(p.entries).all { (a, b) ->
                    a.isElse == b.isElse && a.conditions.size == b.conditions.size &&
                        a.conditions.zip(b.conditions).all { (x, y) -> x is KtWhenConditionWithExpression && y is KtWhenConditionWithExpression && argument(x.expression, y.expression, context) } &&
                        argument(a.expression, b.expression, context)
                }
            is KtReturnExpression -> p is KtReturnExpression && t.getTargetLabel()?.text == p.getTargetLabel()?.text && argument(t.returnedExpression, p.returnedExpression, context)
            is KtBreakExpression -> p is KtBreakExpression && t.getTargetLabel()?.text == p.getTargetLabel()?.text
            is KtContinueExpression -> p is KtContinueExpression && t.getTargetLabel()?.text == p.getTargetLabel()?.text
            is KtIsExpression -> p is KtIsExpression && t.isNegated == p.isNegated && same(t.leftHandSide, p.leftHandSide, context) &&
                sameTypes(t.typeReference?.let(resolved.types::get), p.typeReference?.let(resolved.types::get))
            is KtBinaryExpressionWithTypeRHS -> p is KtBinaryExpressionWithTypeRHS && t.operationReference.getReferencedNameElementType() == p.operationReference.getReferencedNameElementType() &&
                same(t.left, p.left, context) && sameTypes(t.right?.let(resolved.types::get), p.right?.let(resolved.types::get))
            is KtThisExpression -> p is KtThisExpression && sameSymbols(symbol(t.instanceReference), symbol(p.instanceReference), context)
            is KtLambdaExpression -> p is KtLambdaExpression && lambda(t, p, context)
            is KtQualifiedExpression -> t.selectorExpression?.let { call(it, p, context) } == true
            is KtSimpleNameExpression, is KtCallExpression, is KtArrayAccessExpression -> call(t, p, context)
            else -> false
        }
    }

    private fun entry(t: KtStringTemplateEntry, p: KtStringTemplateEntry, context: Context): Boolean = when (t) {
        is KtLiteralStringTemplateEntry -> p is KtLiteralStringTemplateEntry && t.text == p.text
        is KtEscapeStringTemplateEntry -> p is KtEscapeStringTemplateEntry && t.unescapedValue == p.unescapedValue
        is KtStringTemplateEntryWithExpression -> p is KtStringTemplateEntryWithExpression && argument(t.expression, p.expression, context)
        else -> false
    }

    private fun property(t: KtProperty, p: KtProperty, context: Context): Boolean {
        if (t.isVar != p.isVar) return false
        if ((t.typeReference == null) != (p.typeReference == null)) return false
        if (t.typeReference != null && !sameTypes(resolved.types[t.typeReference!!], resolved.types[p.typeReference!!])) return false
        val ts = declared(t)
        val ps = declared(p)
        if (ts != null && ps != null) context.symbols[ts] = ps
        return argument(t.initializer, p.initializer, context)
    }

    private fun lambda(t: KtLambdaExpression, p: KtLambdaExpression, context: Context): Boolean {
        val tf = t.functionLiteral
        val pf = p.functionLiteral
        if (tf.valueParameters.size != pf.valueParameters.size) return false
        for ((a, b) in tf.valueParameters.zip(pf.valueParameters)) {
            val sa = declared(a)
            val sb = declared(b)
            if (sa != null && sb != null) context.symbols[sa] = sb
        }
        // The implicit `it` of each.
        val ti = (declared(tf) as? org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol)?.valueParameterSymbols?.singleOrNull()
        val pi = (declared(pf) as? org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol)?.valueParameterSymbols?.singleOrNull()
        if (ti != null && pi != null) context.symbols[ti] = pi
        val tb = tf.bodyExpression ?: return pf.bodyExpression == null
        val pb = pf.bodyExpression ?: return false
        return same(tb, pb, context)
    }

    /** `areCallsMatchingByResolve`: the same function or variable, read from matching receivers, with matching arguments. */
    private fun call(t: KtExpression, patternExpression: KtElement, context: Context): Boolean {
        val p = (patternExpression as? KtQualifiedExpression)?.selectorExpression ?: patternExpression as? KtExpression ?: return false
        if (t is KtSimpleNameExpression != p is KtSimpleNameExpression) return false
        if (t::class != p::class) return false
        val ts = symbol(t)
        val ps = symbol(p)
        if (ts == null || ps == null) {
            if (ts != null || ps != null) return false
            // Unresolved both: by their names.
            if ((t as? KtCallExpression)?.calleeExpression?.text != (p as? KtCallExpression)?.calleeExpression?.text) return false
            if (t is KtSimpleNameExpression && t.text != p.text) return false
        } else if (!sameCallee(ts, ps, t, context)) return false
        // An explicit receiver of each, or neither.
        val tr = t.getQualifiedExpressionForSelector()
        val pr = p.getQualifiedExpressionForSelector()
        if ((tr == null) != (pr == null)) return false
        if (tr != null && pr != null) {
            if ((tr is KtSafeQualifiedExpression) != (pr is KtSafeQualifiedExpression)) return false
            if (!argument(tr.receiverExpression, pr.receiverExpression, context)) return false
        }
        if (t is KtCallExpression && p is KtCallExpression) {
            val ta = t.typeArgumentList?.arguments?.map { it.typeReference?.let(resolved.types::get) }.orEmpty()
            val pa = p.typeArgumentList?.arguments?.map { it.typeReference?.let(resolved.types::get) }.orEmpty()
            if (ta.size != pa.size || ta.zip(pa).any { (a, b) -> !sameTypes(a, b) }) return false
            val targs = arguments(t)
            val pargs = arguments(p)
            if (targs.size != pargs.size) return false
            if (targs.zip(pargs).any { (a, b) -> !argument(a, b, context) }) return false
        }
        if (t is KtArrayAccessExpression && p is KtArrayAccessExpression) {
            if (!argument(t.arrayExpression, p.arrayExpression, context)) return false
            if (t.indexExpressions.size != p.indexExpressions.size) return false
            if (t.indexExpressions.zip(p.indexExpressions).any { (a, b) -> !argument(a, b, context) }) return false
        }
        return true
    }

    /** `areSymbolsEqualOrAssociated`, a parameter of the function read by name given what the target reads. */
    private fun sameCallee(t: FirBasedSymbol<*>, p: FirBasedSymbol<*>, target: KtExpression, context: Context): Boolean {
        val read = KotlinExtraction.psiOf(p)
        if (read != null && context.parameters.containsKey(read) && target is KtSimpleNameExpression) {
            // A value read for a value read: not a class, an object or a function.
            if (t !is org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol<*>) return false
            if (t is FirCallableSymbol<*> && p is FirCallableSymbol<*> && !sameTypes(t.resolvedReturnType, p.resolvedReturnType)) return false
            val before = context.parameters.put(read, target)
            return before == null || before.text == target.text
        }
        return sameSymbols(t, p, context)
    }

    /** The call's arguments in the order of the parameters they are given to (`getArgumentsAndSortThemIfCallIsPresent`). */
    private fun arguments(call: KtCallExpression): List<KtExpression?> {
        val all = call.valueArguments.map { it.getArgumentExpression() }
        val fir = resolved.argumentCalls[call] ?: return all
        val mapping = (fir.argumentList as? org.jetbrains.kotlin.fir.expressions.impl.FirResolvedArgumentList)?.mapping ?: return all
        val function = (resolved.calls[call] ?: call.calleeExpression?.let(resolved.references::get)) as? org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol<*>
        val order = function?.fir?.valueParameters ?: return all
        val indexOf = HashMap<KtExpression, Int>()
        for ((expression, parameter) in mapping) {
            val psi = (expression.source as? org.jetbrains.kotlin.KtPsiSourceElement)?.psi as? KtExpression ?: continue
            val argument = call.valueArguments.firstOrNull { it.getArgumentExpression() === psi || it === psi } ?: continue
            indexOf[argument.getArgumentExpression() ?: continue] = order.indexOf(parameter)
        }
        val mapped = all.filterNotNull().filter { it in indexOf }.sortedWith(compareBy({ indexOf.getValue(it) }, { it.textRange.startOffset }))
        return mapped + all.filter { it == null || it !in indexOf }
    }
}
