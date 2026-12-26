@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import ditto.ide.Inspection
import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace
import org.jetbrains.kotlin.fir.analysis.diagnostics.FirDiagnosticRenderers
import org.jetbrains.kotlin.fir.declarations.utils.sourceElement
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassifierSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirTypeAliasSymbol
import org.jetbrains.kotlin.fir.types.ConeErrorType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.renderReadable
import org.jetbrains.kotlin.library.metadata.KlibDeserializedContainerSource
import org.jetbrains.kotlin.load.kotlin.JvmPackagePartSource
import org.jetbrains.kotlin.load.kotlin.KotlinJvmBinarySourceElement
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtBreakExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableReferenceExpression
import org.jetbrains.kotlin.psi.KtContinueExpression
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtModifierList
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtOperationReferenceExpression
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtReturnExpression
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.KtThisExpression
import org.jetbrains.kotlin.psi.KtThrowExpression
import org.jetbrains.kotlin.psi.KtTypeReference

/**
 * What the code at a place is ([Inspection]): the type of a name, a declaration or an expression, whether written or
 * inferred, as the compiler has it there (smart-cast, its type arguments put in); the declaration it stands for, where
 * that is, and its KDoc. A shader intrinsic's KDoc names the Slang it is (`normalize(v)`).
 */
internal class KotlinInspection(
    private val resolved: KotlinAnalysis.Resolved,
    /** A library's declaration in its source, with that file's name; null where its source is not had. */
    private val librarySource: (FirBasedSymbol<*>) -> Pair<String, KtDeclaration>?,
    /** What is to be known of the library a file of it, by its path, is read from; null for nothing. */
    private val libraryNote: (String) -> String?,
) {
    /** Of the name at [offset], or that ends there. */
    fun ofName(offset: Int): Inspection? = nameAt(offset) ?: nameAt(offset - 1)

    /** Of what is from [start] to [end]: a name, else the innermost expression round it that has a type. */
    fun of(start: Int, end: Int): Inspection? {
        val text = resolved.file.text
        val from = (start until end).firstOrNull { !text[it].isWhitespace() } ?: start
        val to = (end downTo from + 1).firstOrNull { !text[it - 1].isWhitespace() } ?: from
        if (from == to) return ofName(from) ?: around(leafAt(from), from) ?: around(leafAt(from - 1), from)
        val leaf = leafAt(from) ?: return null
        if (to <= leaf.textRange.endOffset) nameAt(from)?.let { return it }
        return around(generateSequence(leaf) { it.parent }.firstOrNull { it.textRange.endOffset >= to }, from)
    }

    private fun leafAt(offset: Int): PsiElement? = if (offset < 0) null else resolved.file.findElementAt(offset)

    private fun nameAt(offset: Int): Inspection? {
        val leaf = leafAt(offset) ?: return null
        val declared = leaf.parent as? KtNamedDeclaration
        if (declared != null && declared.nameIdentifier === leaf) return ofDeclaration(declared)
        val name = KotlinColours.nameAt(resolved, offset) ?: return null
        (name.parent as? KtThisExpression)?.let { written ->
            return said(typeOf(written), (resolved.thisBound[written] ?: resolved.thisBound[name]) as? FirClassLikeSymbol<*>)
        }
        val symbol = KotlinColours.symbolAt(resolved, offset) ?: return null
        val type = if (symbol is FirClassifierSymbol<*> || inImport(name)) null else typeOfUse(name) ?: declaredType(symbol)
        return said(type, symbol)
    }

    private fun ofDeclaration(declaration: KtDeclaration): Inspection? {
        val symbol = resolved.declarations[declaration]?.firstOrNull() ?: return null
        return said(declaredType(symbol), symbol, declaration)
    }

    /** Of the innermost expression [element] is in, up to the statement it is part of; on a declaration's own keywords, of that. */
    private fun around(element: PsiElement?, offset: Int): Inspection? {
        if (element == null || element is PsiWhiteSpace || element is PsiComment) return null
        for (at in generateSequence(element) { it.parent }) when (at) {
            is KtTypeReference -> resolved.types[at]?.let(::shown)?.let { return Inspection(type = it) }
            is KtFunctionLiteral -> {}
            is KtBlockExpression, is KtFile, is PsiComment -> return null
            is KtDeclaration -> return if (element.parent === at || element.parent is KtModifierList) ofDeclaration(at) else null
            is KtReturnExpression, is KtThrowExpression, is KtBreakExpression, is KtContinueExpression -> return null
            is KtExpression -> typeOf(at)?.let(::shown)?.let { return Inspection(type = it) }
        }
        return null
    }

    /** The type of what [name] is used as: a called function's result, a member's value on what it is read from. */
    private fun typeOfUse(name: KtSimpleNameExpression): ConeKotlinType? {
        val parent = name.parent
        if (parent is KtCallableReferenceExpression && parent.callableReference === name) return typeOf(parent)
        if (name is KtOperationReferenceExpression) return (parent as? KtExpression)?.let(::typeOf)
        val call = (parent as? KtCallExpression)?.takeIf { it.calleeExpression === name }
        // A value called as a function is itself what is named, not what it gives.
        if (call != null && call in resolved.implicitInvokes) return typeOf(name)
        val used = call ?: name
        val qualified = (used.parent as? KtQualifiedExpression)?.takeIf { it.selectorExpression === used }
        return qualified?.let(::typeOf) ?: typeOf(used)
    }

    private fun typeOf(expression: PsiElement): ConeKotlinType? =
        if (expression is KtParenthesizedExpression) expression.expression?.let(::typeOf) else (resolved.smartCastTypes[expression] ?: resolved.expressionTypes[expression])?.takeIf { it !is ConeErrorType }

    private fun declaredType(symbol: FirBasedSymbol<*>): ConeKotlinType? =
        (symbol as? FirCallableSymbol<*>)?.takeIf { it !is FirConstructorSymbol }?.let { runCatching { it.resolvedReturnType }.getOrNull() }?.takeIf { it !is ConeErrorType }

    private fun shown(type: ConeKotlinType): String? = runCatching { type.renderReadable() }.getOrNull()

    private fun inImport(name: PsiElement): Boolean = generateSequence(name) { it.parent }.any { it is KtImportDirective }

    /** [type] and what is known of [symbol], declared as [written] or where its source says. */
    private fun said(type: ConeKotlinType?, symbol: FirBasedSymbol<*>?, written: KtDeclaration? = null): Inspection? {
        val shown = type?.let(::shown)
        val source = written ?: (symbol?.source as? KtPsiSourceElement)?.psi
        // `it` is declared by its lambda, which says nothing of it.
        if (symbol == null || source is KtFunctionLiteral) return Inspection(type = shown).takeUnless { it.empty }
        val (file, declaration) = (source as? KtDeclaration)?.let { it.containingFile.name to it } ?: librarySource(symbol)
            ?: return Inspection(shown, runCatching { FirDiagnosticRenderers.SYMBOL.render(symbol) }.getOrNull(), listOfNotNull(packageOf(symbol), noteOf(symbol)).joinToString(" · ").ifEmpty { null }).takeUnless { it.empty }
        val signature = KotlinDocumentation.signature(declaration)
        return Inspection(
            type = shown,
            // A lambda's or a loop's variable is written as its name alone.
            declaration = signature.takeIf { it != (declaration as? KtNamedDeclaration)?.name },
            place = listOf((declaration.containingFile as? KtFile)?.packageFqName?.asString().orEmpty(), file, noteOf(symbol).orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "),
            documentation = KotlinDocumentation.kdoc(declaration.docComment),
        )
    }

    /** [libraryNote] of the library [symbol] comes from. */
    private fun noteOf(symbol: FirBasedSymbol<*>): String? {
        val callable = symbol as? FirCallableSymbol<*>
        // A member's class says where it is from.
        val owner = callable?.callableId?.classId?.let { resolved.session.symbolProvider.getClassLikeSymbolByClassId(it) } ?: symbol
        val source = when (owner) {
            is FirRegularClassSymbol -> owner.fir.sourceElement
            is FirTypeAliasSymbol -> owner.fir.sourceElement
            is FirCallableSymbol<*> -> owner.fir.containerSource
            else -> null
        }
        return when (source) {
            is KlibDeserializedContainerSource -> source.klib.path.toString()
            is KotlinJvmBinarySourceElement -> source.binaryClass.location
            is JvmPackagePartSource -> source.knownJvmBinaryClass?.location
            else -> null
        }?.let(libraryNote)
    }

    private fun packageOf(symbol: FirBasedSymbol<*>): String? = when (symbol) {
        is FirCallableSymbol<*> -> symbol.callableId?.let { it.classId?.asSingleFqName() ?: it.packageName }
        is FirClassLikeSymbol<*> -> symbol.classId.packageFqName
        else -> null
    }?.asString()?.ifEmpty { null }
}
