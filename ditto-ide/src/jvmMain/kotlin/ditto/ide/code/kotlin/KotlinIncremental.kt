@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class, org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess::class)

package ditto.ide.code.kotlin

import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.com.intellij.openapi.util.TextRange
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.builder.PsiRawFirBuilder
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirFile
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.references.FirResolvedNamedReference
import org.jetbrains.kotlin.fir.resolve.defaultType
import org.jetbrains.kotlin.fir.scopes.FirScopeProvider
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.kdoc.psi.api.KDoc
import org.jetbrains.kotlin.lexer.KotlinLexer
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import java.util.IdentityHashMap

/**
 * In-block incremental analysis helpers for [KotlinAnalysis]: detects edits strictly inside a single non-local
 * block-bodied or explicitly-typed expression-bodied [KtNamedFunction], builds lockstep PSI remapping outside the
 * edited body, constructs and rebinds only the edited [FirNamedFunction] body, and merges outside/inside
 * [KotlinAnalysis.Resolved] tables and diagnostics.
 */
internal object KotlinIncremental {
    /** A candidate edit strictly inside a single non-local function's `{ ... }` or `= expr` (with explicit return type). */
    class Edit(
        val oldFunction: KtNamedFunction,
        val oldBody: KtExpression,
        val isBlock: Boolean,
        val oldDeclStart: Int,
        val oldBodyStart: Int,
        val oldBodyEnd: Int,
        val newBodyEnd: Int,
        val delta: Int,
    )

    /**
     * Classifies the difference between [oldText] (parsed as [oldFile]) and [newText]. Returns an [Edit] if and only
     * if the entire edit lies strictly inside one non-local [KtNamedFunction]'s `{ ... }` block body or explicitly-typed
     * `= expr` expression body (no default parameters, no contract); null otherwise.
     */
    fun findEdit(oldText: String, oldFile: KtFile, newText: String): Edit? {
        if (oldText == newText || oldText.isEmpty() || newText.isEmpty()) return null
        val minLen = minOf(oldText.length, newText.length)
        var diffStart = 0
        while (diffStart < minLen && oldText[diffStart] == newText[diffStart]) diffStart++
        var suffix = 0
        val maxSuffix = minLen - diffStart
        while (suffix < maxSuffix && oldText[oldText.length - 1 - suffix] == newText[newText.length - 1 - suffix]) suffix++
        val oldDiffEnd = oldText.length - suffix
        val delta = newText.length - oldText.length

        val function = (if (diffStart < oldText.length) oldFile.findElementAt(diffStart)?.let(::enclosingNonLocalFunction) else null)
            ?: (if (diffStart > 0) oldFile.findElementAt(diffStart - 1)?.let(::enclosingNonLocalFunction) else null)
            ?: return null
        if (function.name == null) return null
        // Default parameter values live in the function header, which FirBodyResolveTransformer revisits.
        if (function.valueParameters.any { it.hasDefaultValue() }) return null

        val isBlock = function.hasBlockBody()
        val body: KtExpression
        if (isBlock) {
            body = function.bodyBlockExpression ?: return null
        } else {
            // Expression-bodied functions without an explicit return type can change their inferred signature.
            if (!function.hasDeclaredReturnType()) return null
            body = function.bodyExpression ?: return null
        }
        val bodyRange = body.textRange
        val oldBodyStart = bodyRange.startOffset
        val oldBodyEnd = bodyRange.endOffset
        val newBodyEnd = oldBodyEnd + delta
        if (oldBodyStart < 0 || newBodyEnd > newText.length) return null

        if (isBlock) {
            if (oldBodyEnd - oldBodyStart < 2 || newBodyEnd - oldBodyStart < 2) return null
            if (diffStart <= oldBodyStart || oldDiffEnd >= oldBodyEnd) return null
        } else {
            val equalsEnd = function.equalsToken?.textRange?.endOffset ?: return null
            if (oldBodyStart <= equalsEnd || newBodyEnd <= oldBodyStart) return null
            if (diffStart < oldBodyStart || oldDiffEnd > oldBodyEnd) return null
            if (newText.subSequence(oldBodyStart, newBodyEnd).isBlank()) return null
        }

        // Contracts affect callers outside the function body.
        val oldContract = oldText.indexOf("contract", oldBodyStart)
        if (oldContract in oldBodyStart until oldBodyEnd) return null
        val newContract = newText.indexOf("contract", oldBodyStart)
        if (newContract in oldBodyStart until newBodyEnd) return null

        if (isBlock && !isBalancedBlock(newText, oldBodyStart, newBodyEnd)) return null
        return Edit(function, body, isBlock, function.textRange.startOffset, oldBodyStart, oldBodyEnd, newBodyEnd, delta)
    }

    /** The outermost non-local [KtNamedFunction] containing [element] (parent chain is classes/file only), or null. */
    private fun enclosingNonLocalFunction(element: PsiElement): KtNamedFunction? {
        var found: KtNamedFunction? = null
        var cur: PsiElement? = element
        while (cur != null && cur !is KtFile) {
            if (cur is KtNamedFunction) found = cur
            cur = cur.parent
        }
        val fn = found ?: return null
        var p: PsiElement? = fn.parent
        while (p != null && p !is KtFile) {
            when (p) {
                is KtClassBody -> p = p.parent
                is KtClassOrObject -> {
                    if (p is KtObjectDeclaration && p.isObjectLiteral()) return null
                    p = p.parent
                }
                else -> return null
            }
        }
        return if (p is KtFile) fn else null
    }

    /** Whether `text[start until end]` lexes as a single balanced `{ ... }` block whose closing `}` is at `end - 1`. */
    private fun isBalancedBlock(text: String, start: Int, end: Int): Boolean {
        if (start >= end || text[start] != '{' || text[end - 1] != '}') return false
        val lexer = KotlinLexer()
        lexer.start(text, start, end)
        if (lexer.tokenType !== KtTokens.LBRACE || lexer.tokenStart != start) return false
        var depth = 1
        lexer.advance()
        while (true) {
            val type = lexer.tokenType ?: return false
            if (type === KtTokens.LBRACE) {
                depth++
            } else if (type === KtTokens.RBRACE) {
                depth--
                if (depth == 0) return lexer.tokenEnd == end
            }
            lexer.advance()
        }
    }

    /**
     * Walks [oldFile] and [newFile] in lockstep, skipping [oldBody] and [newBody], populating `oldPsi -> newPsi`.
     * Returns null if any node outside the edited body differs in element type or child structure.
     */
    fun mapOutsidePsi(
        oldFile: KtFile, newFile: KtFile, oldBody: KtExpression, newBody: KtExpression,
    ): IdentityHashMap<PsiElement, PsiElement>? {
        val map = IdentityHashMap<PsiElement, PsiElement>(2048)
        fun walk(a: PsiElement, b: PsiElement): Boolean {
            if (a === oldBody) return b === newBody
            if (b === newBody) return false
            if (a.node?.elementType !== b.node?.elementType) return false
            if (a !is PsiWhiteSpace && (a !is PsiComment || a is KDoc)) map[a] = b
            var ca = a.firstChild
            var cb = b.firstChild
            while (ca != null && cb != null) {
                if (!walk(ca, cb)) return false
                ca = ca.nextSibling
                cb = cb.nextSibling
            }
            return ca == null && cb == null
        }
        return if (walk(oldFile, newFile)) map else null
    }

    /** Collects every non-local [FirNamedFunction] in [fir] along with its ordered ancestor declaration chain (`[fir, class...]`). */
    fun indexFunctions(fir: FirFile): Pair<IdentityHashMap<PsiElement, FirNamedFunction>, IdentityHashMap<FirNamedFunction, List<FirDeclaration>>> {
        val byPsi = IdentityHashMap<PsiElement, FirNamedFunction>()
        val ancestors = IdentityHashMap<FirNamedFunction, List<FirDeclaration>>()
        val chain = ArrayList<FirDeclaration>()
        fun visit(decls: List<FirDeclaration>) {
            for (d in decls) when (d) {
                is FirNamedFunction -> {
                    val psi = (d.source as? KtPsiSourceElement)?.psi
                    if (psi != null) {
                        byPsi[psi] = d
                        ancestors[d] = ArrayList(chain)
                    }
                }
                is FirRegularClass -> {
                    chain += d
                    visit(d.declarations)
                    chain.removeAt(chain.lastIndex)
                }
                else -> {}
            }
        }
        chain += fir
        visit(fir.declarations)
        return byPsi to ancestors
    }

    /**
     * Builds raw FIR for [newDecl] alone (without touching the rest of [newFile]), seeding [PsiRawFirBuilder.context]
     * from [ancestors] (`[firFile, outerClass, ...]`).
     */
    fun buildSingleFunction(
        session: FirSession,
        scopeProvider: FirScopeProvider,
        newFile: KtFile,
        ancestors: List<FirDeclaration>,
        newDecl: KtNamedFunction,
    ): FirNamedFunction? = object : PsiRawFirBuilder(session, scopeProvider) {
        fun build(): FirNamedFunction? {
            context.packageFqName = newFile.packageFqName
            fun descend(index: Int): FirNamedFunction? {
                if (index >= ancestors.size) return Visitor().visitNamedFunction(newDecl, null) as? FirNamedFunction
                val decl = ancestors[index]
                if (decl is FirFile) {
                    context.pushContainerSymbol(decl.symbol)
                    try { return descend(index + 1) } finally { context.popContainerSymbol(decl.symbol) }
                }
                if (decl is FirRegularClass) {
                    val wasExpect = context.containerIsExpect
                    val prevClassName = context.className
                    context.containerIsExpect = wasExpect || decl.status.isExpect
                    context.className = prevClassName.child(decl.name)
                    context.pushContainerSymbol(decl.symbol)
                    context.dispatchReceiverTypesStack.add(decl.defaultType())
                    context.pushFirTypeParameters(decl.status.isInner, decl.typeParameters)
                    try {
                        return descend(index + 1)
                    } finally {
                        context.popFirTypeParameters()
                        context.dispatchReceiverTypesStack.removeAt(context.dispatchReceiverTypesStack.lastIndex)
                        context.popContainerSymbol(decl.symbol)
                        context.className = prevClassName
                        context.containerIsExpect = wasExpect
                    }
                }
                return descend(index + 1)
            }
            return descend(0)
        }
    }.build()

    /** Rebinds every `return` inside [body] targeting [fromFunction] so it targets [toFunction] instead. */
    fun rebindReturns(body: FirElement, fromFunction: FirNamedFunction, toFunction: FirNamedFunction) {
        body.accept(object : FirVisitorVoid() {
            override fun visitElement(element: FirElement) {
                if (element is FirReturnExpression && element.target.labeledElement === fromFunction) {
                    element.target.bind(toFunction)
                }
                element.acceptChildren(this)
            }
        })
    }

    /** Collects all non-local [CallableId]s referenced anywhere in [fir] outside [skipBody]. */
    fun collectCalledOutside(fir: FirFile, skipBody: FirElement?): HashSet<CallableId> {
        val out = HashSet<CallableId>()
        fir.accept(object : FirVisitorVoid() {
            override fun visitElement(element: FirElement) {
                if (element === skipBody) return
                if (element is FirResolvedNamedReference) {
                    (element.resolvedSymbol as? FirCallableSymbol<*>)?.callableId?.let { if (!it.isLocal) out += it }
                }
                element.acceptChildren(this)
            }
        })
        return out
    }

    /** Copies all outside-body entries from [prev] into [next], remapping every PSI key via [oldToNew]. */
    fun copyOutsideMaps(prev: KotlinAnalysis.Resolved, next: KotlinAnalysis.Resolved, oldToNew: IdentityHashMap<PsiElement, PsiElement>) {
        for ((k, v) in prev.declarations) oldToNew[k]?.let { next.declarations[it] = ArrayList(v) }
        for ((k, v) in prev.expressionTypes) oldToNew[k]?.let { next.expressionTypes[it] = v }
        for ((k, v) in prev.references) oldToNew[k]?.let { next.references[it] = v }
        for ((k, v) in prev.calls) oldToNew[k]?.let { next.calls[it] = v }
        for (k in prev.implicitInvokes) oldToNew[k]?.let { next.implicitInvokes += it }
        for ((k, v) in prev.callExpressions) oldToNew[k]?.let { next.callExpressions[it] = v }
        for ((k, v) in prev.implicitReceivers) oldToNew[k]?.let { next.implicitReceivers[it] = ArrayList(v) }
        for ((k, v) in prev.thisBound) oldToNew[k]?.let { next.thisBound[it] = v }
        for ((k, v) in prev.types) (oldToNew[k] as? org.jetbrains.kotlin.psi.KtTypeReference)?.let { next.types[it] = v }
        for ((k, v) in prev.whens) oldToNew[k]?.let { next.whens[it] = v }
        for (k in prev.smartCasts) oldToNew[k]?.let { next.smartCasts += it }
        for ((k, v) in prev.smartCastTypes) oldToNew[k]?.let { next.smartCastTypes[it] = v }
        for ((k, v) in prev.argumentCalls) oldToNew[k]?.let { next.argumentCalls[it] = v }
        for ((k, v) in prev.functionCalls) oldToNew[k]?.let { next.functionCalls[it] = v }
        for ((k, v) in prev.contextArguments) oldToNew[k]?.let { next.contextArguments[it] = v }
        for ((k, v) in prev.assignmentOperators) oldToNew[k]?.let { next.assignmentOperators[it] = v }
        for ((k, v) in prev.operatorUses) oldToNew[k]?.let { next.operatorUses[it] = ArrayList(v) }
        for (k in prev.companionQualifiers) oldToNew[k]?.let { next.companionQualifiers += it }
        for ((k, v) in prev.imports) oldToNew[k]?.let { next.imports[it] = v }
    }

    /** Copies diagnostics from [prev] outside `[edit.oldDeclStart, edit.oldBodyEnd]`, shifting ranges at or after `oldBodyEnd` by `delta`. */
    fun copyOutsideDiagnostics(prev: List<KotlinAnalysis.Diagnostic>, edit: Edit, out: MutableList<KotlinAnalysis.Diagnostic>) {
        for (d in prev) {
            if (d.ranges.any { it.startOffset >= edit.oldDeclStart && it.endOffset <= edit.oldBodyEnd }) continue
            val shifted = d.ranges.map { r ->
                val s = if (r.startOffset >= edit.oldBodyEnd) r.startOffset + edit.delta else r.startOffset
                val e = if (r.endOffset >= edit.oldBodyEnd) r.endOffset + edit.delta else r.endOffset
                TextRange(s, maxOf(s, e))
            }
            out += KotlinAnalysis.Diagnostic(d.name, d.severity, shifted, d.message)
        }
    }
}
