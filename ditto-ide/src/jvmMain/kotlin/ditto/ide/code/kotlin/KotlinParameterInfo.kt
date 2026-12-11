@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import ditto.ide.ParameterInfo
import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.fir.declarations.FirResolvePhase
import org.jetbrains.kotlin.fir.declarations.FirValueParameter
import org.jetbrains.kotlin.fir.references.FirErrorNamedReference
import org.jetbrains.kotlin.fir.references.FirResolvedNamedReference
import org.jetbrains.kotlin.fir.resolve.diagnostics.ConeDiagnosticWithCandidates
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.toClassSymbol
import org.jetbrains.kotlin.fir.containingClassLookupTag
import org.jetbrains.kotlin.fir.expressions.FirResolvable
import org.jetbrains.kotlin.fir.types.renderReadable
import org.jetbrains.kotlin.fir.scopes.unsubstitutedScope
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.types.FirResolvedTypeRef
import org.jetbrains.kotlin.psi.KtCallElement
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtValueArgumentList

/**
 * Parameter Info, as IntelliJ's for Kotlin: what the call round an offset can be given, each overload of its function
 * (the one the call resolved to chosen) with its parameters as declared (`width: Int, height: Int = 0`), the one the
 * argument at the offset goes to marked (by its name where it is named).
 */
internal object KotlinParameterInfo {
    fun of(resolved: KotlinAnalysis.Resolved, offset: Int): ParameterInfo? {
        val file = resolved.file
        val leaf = file.findElementAt(offset) ?: file.findElementAt(offset - 1) ?: return null
        // The innermost argument list the offset is inside: after its `(`, not after its `)`.
        val list = generateSequence(leaf) { it.parent }.filterIsInstance<KtValueArgumentList>().firstOrNull { list ->
            offset > list.textRange.startOffset && (list.rightParenthesis?.let { offset <= it.textRange.startOffset } ?: true)
        } ?: return null
        val call = list.parent as? KtCallElement ?: return null
        val fir = resolved.argumentCalls[call] as? FirResolvable
        val reference = fir?.calleeReference
        val called = (reference as? FirResolvedNamedReference)?.resolvedSymbol as? FirFunctionSymbol<*>
        val candidates = ((reference as? FirErrorNamedReference)?.diagnostic as? ConeDiagnosticWithCandidates)?.candidateSymbols.orEmpty().filterIsInstance<FirFunctionSymbol<*>>()
        val first = called ?: candidates.firstOrNull() ?: return null
        val functions = (listOfNotNull(called) + candidates + overloads(resolved, first)).map(KotlinUsages::original).filterIsInstance<FirFunctionSymbol<*>>().distinct().take(MOST)
        // The argument at the offset: by the commas before it, or by its name.
        val arguments = list.arguments
        val index = arguments.indexOfFirst { offset <= it.textRange.endOffset }.let { if (it < 0) arguments.size else it }
        val named = arguments.getOrNull(index)?.getArgumentName()?.asName?.asString()
        val signatures = functions.map { function -> signature(resolved, function, index, named) }
        return ParameterInfo(signatures, functions.indexOf(KotlinUsages.original(called ?: first)).coerceAtLeast(0))
    }

    // The other functions of its name where it is declared: its class's members, or its package's top-level functions; a class's constructors.
    @OptIn(org.jetbrains.kotlin.fir.scopes.ScopeFunctionRequiresPrewarm::class)
    private fun overloads(resolved: KotlinAnalysis.Resolved, function: FirFunctionSymbol<*>): List<FirFunctionSymbol<*>> {
        val owner = function.containingClassLookupTag()?.toClassSymbol(resolved.session)
        val out = ArrayList<FirFunctionSymbol<*>>()
        when {
            function is FirConstructorSymbol && owner != null ->
                owner.unsubstitutedScope(resolved.session, resolved.scopeSession, false, FirResolvePhase.STATUS).processDeclaredConstructors { out += it }
            function is FirNamedFunctionSymbol && owner != null -> owner.unsubstitutedScope(resolved.session, resolved.scopeSession, false, FirResolvePhase.STATUS)
                .processFunctionsByName(function.name) { out += it }
            function is FirNamedFunctionSymbol -> function.callableId?.let { id -> out += resolved.session.symbolProvider.getTopLevelFunctionSymbols(id.packageName, id.callableName) }
        }
        return out
    }

    private fun signature(resolved: KotlinAnalysis.Resolved, function: FirFunctionSymbol<*>, index: Int, named: String?): ParameterInfo.Signature {
        val parameters = function.fir.valueParameters
        val names = resolved.parameterNames(function)
        val text = StringBuilder()
        val ranges = ArrayList<IntRange>()
        for ((i, parameter) in parameters.withIndex()) {
            if (i > 0) text.append(", ")
            val start = text.length
            text.append(shown(parameter, names?.getOrNull(i)))
            ranges += start until text.length
        }
        val active = when {
            named != null -> parameters.indexOfFirst { it.name.asString() == named }
            index < parameters.size -> index
            parameters.lastOrNull()?.isVararg == true -> parameters.lastIndex
            else -> -1
        }
        return ParameterInfo.Signature(text.toString(), ranges, active)
    }

    // A parameter as declared, where its source is had (its default value with it, as IntelliJ shows it), else by its type.
    private fun shown(parameter: FirValueParameter, name: String?): String {
        (parameter.source as? KtPsiSourceElement)?.psi?.let { it as? KtParameter }?.let { declared ->
            val modifier = if (declared.isVarArg) "vararg " else ""
            val type = declared.typeReference?.text ?: return@let
            return modifier + declared.name + ": " + type + (declared.defaultValue?.let { " = " + it.text } ?: "")
        }
        val type = (parameter.returnTypeRef as? FirResolvedTypeRef)?.coneType?.let { runCatching { it.renderReadable() }.getOrNull() } ?: "?"
        return (if (parameter.isVararg) "vararg " else "") + (name ?: parameter.name.asString()) + ": " + type + (if (parameter.defaultValue != null) " = …" else "")
    }

    // At most this many overloads, as a popup lists them.
    private const val MOST = 20
}
