@file:OptIn(
    org.jetbrains.kotlin.fir.symbols.SymbolInternals::class,
    org.jetbrains.kotlin.fir.scopes.ScopeFunctionRequiresPrewarm::class,
    org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess::class,
)

package ditto.ide.code.kotlin

import org.jetbrains.kotlin.KtFakeSourceElementKind
import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiRecursiveElementWalkingVisitor
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.fir.resolve.typeParameterSymbol
import org.jetbrains.kotlin.fir.containingClassLookupTag
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirResolvePhase
import org.jetbrains.kotlin.fir.declarations.FirValueParameter
import org.jetbrains.kotlin.fir.declarations.utils.isData
import org.jetbrains.kotlin.fir.expressions.FirComponentCall
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.references.FirResolvedNamedReference
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.toClassSymbol
import org.jetbrains.kotlin.fir.scopes.ProcessorAction
import org.jetbrains.kotlin.fir.scopes.processOverriddenFunctions
import org.jetbrains.kotlin.fir.scopes.processOverriddenProperties
import org.jetbrains.kotlin.fir.scopes.unsubstitutedScope
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirBackingFieldSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirEnumEntrySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirSyntheticPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirTypeParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.fir.types.ConeTypeParameterType
import org.jetbrains.kotlin.fir.types.arrayElementType
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.kdoc.psi.impl.KDocName
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.psi.KtAnnotatedExpression
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtArrayAccessExpression
import org.jetbrains.kotlin.psi.KtCallElement
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtConstructor
import org.jetbrains.kotlin.psi.KtConstructorDelegationCall
import org.jetbrains.kotlin.psi.KtDeclarationModifierList
import org.jetbrains.kotlin.psi.KtDestructuringDeclarationEntry
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtExpressionWithLabel
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtIntersectionType
import org.jetbrains.kotlin.psi.KtLabelReferenceExpression
import org.jetbrains.kotlin.psi.KtLabeledExpression
import org.jetbrains.kotlin.psi.KtLambdaArgument
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNullableType
import org.jetbrains.kotlin.psi.KtOperationReferenceExpression
import org.jetbrains.kotlin.psi.KtPackageDirective
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtParameterList
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtPrimaryConstructor
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtPropertyAccessor
import org.jetbrains.kotlin.psi.KtPropertyDelegate
import org.jetbrains.kotlin.psi.KtReturnExpression
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.KtSuperTypeCallEntry
import org.jetbrains.kotlin.psi.KtTypeConstraint
import org.jetbrains.kotlin.psi.KtTypeParameterListOwner
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.KtUnaryExpression
import org.jetbrains.kotlin.psi.KtUserType
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.KtValueArgumentList
import org.jetbrains.kotlin.psi.KtValueArgumentName
import org.jetbrains.kotlin.psi.KtVariableDeclaration
import org.jetbrains.kotlin.psi.psiUtil.getAssignmentByLHS
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType
import org.jetbrains.kotlin.psi.psiUtil.getQualifiedExpressionForSelectorOrThis
import org.jetbrains.kotlin.types.expressions.OperatorConventions

/**
 * The uses in a file of what the name at the caret stands for, each read or written, as IntelliJ IDEA's K2 Kotlin
 * plugin highlights them (`IdentifierHighlightingComputer`: the target's references in the file and its declaration's
 * name, told apart by `KotlinReadWriteAccessDetector`): a variable's or parameter's declaration, each assignment,
 * increment, named argument and destructuring of it writes; a reference to a member is one to its overrides and to
 * what it overrides; operators, `by` and an `invoke`'s parentheses are uses of their functions; KDoc links, imports
 * and labels are uses too. A lambda's implicit `it` has none.
 */
object KotlinOccurrences {
    /** Lets go of what was worked out for the analyses seen, as the analysis is let go of. */
    @Synchronized
    fun forget() = kept.clear()

    /**
     * What to highlight with the caret at [offset] (or on the name just before it, as `TargetElementUtil.adjustOffset`
     * moves it): the uses of what the name there stands for, or a function's or loop's exits; null where nothing.
     */
    fun at(resolved: KotlinAnalysis.Resolved, offset: Int): List<KotlinOccurrence>? {
        val text = resolved.file.text
        if (text.isEmpty()) return null
        var at = if (offset >= text.length) text.length - 1 else if (!Character.isJavaIdentifierPart(text[offset])) offset - 1 else offset
        if (at < 0 || !Character.isJavaIdentifierPart(text[at])) at = offset
        val leaf = resolved.file.findElementAt(at) ?: resolved.file.findElementAt(at - 1) ?: return null
        return Search(resolved).run(leaf, offset)?.ifEmpty { null }
    }

    /**
     * What a file's names refer to, worked out once for an analysis and kept while it is the file's last, so moving the
     * caret only compares: each name's reference, each import's, each KDoc link's, each member's overridden ones.
     */
    private class Known(val resolved: KotlinAnalysis.Resolved) {
        val kdoc = KDocLinks(resolved)
        val referenced = HashMap<PsiElement, Any>()
        val raw = HashMap<PsiElement, Any>()
        val imported = HashMap<PsiElement, Any>()
        val links = HashMap<PsiElement, List<FirBasedSymbol<*>>>()
        val ancestry = HashMap<FirCallableSymbol<*>, Set<FirCallableSymbol<*>>>()

        /**
         * The file's elements that may be a use, those [Search.visit] and [Search.visitName] look at, in the file's order: found in one walk of
         * the file, so each caret goes through these and not through the whole tree again.
         */
        val candidates: List<PsiElement> = ArrayList<PsiElement>().also { candidates ->
            resolved.file.accept(object : PsiRecursiveElementWalkingVisitor() {
                override fun visitElement(element: PsiElement) {
                    if (mayBeAUse(element)) candidates += element
                    super.visitElement(element)
                }
            })
        }

        /**
         * What each simple name among [candidates] (by its index there) refers to, none of which depends on the caret:
         * worked out at the first caret that looks at it ([Search.nameUse]), so later carets only compare symbols.
         */
        val names = arrayOfNulls<Any>(candidates.size)

        /** Where the package directive and the imports end: names past it are in neither. */
        val headerEnd = maxOf(resolved.file.packageDirective?.textRange?.endOffset ?: 0, resolved.file.importList?.textRange?.endOffset ?: 0)

        /** Inverted indices over [candidates], built lazily on the first lookup so later carets visit only matching uses. */
        @Volatile
        var indexed = false
        val bySymbol = HashMap<FirBasedSymbol<*>, ArrayList<Int>>()
        val byCallableName = HashMap<Name, ArrayList<Int>>()
    }

    // The last few analyses' (an analysis is of one text, which the caret moves over until it changes; one for each
    // editor shown side by side), the least recently used let go of.
    private val kept = object : LinkedHashMap<KotlinAnalysis.Resolved, Known>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<KotlinAnalysis.Resolved, Known>) = size > 4
    }

    /** Whether [element] is of a kind [Search.visit] or [Search.visitName] may mark: it does nothing with any other. */
    private fun mayBeAUse(element: PsiElement): Boolean =
        element is KtNamedDeclaration || element is KtValueArgumentName || element is KDocName || element is KtConstructorDelegationCall ||
            element is KtSuperTypeCallEntry || element is KtPropertyDelegate || element is KtArrayAccessExpression || element is KtCallExpression ||
            element is KtLabelReferenceExpression || element is KtOperationReferenceExpression || element is KtSimpleNameExpression

    /** What a simple name refers to, as [Search.visitName] compares it with the caret's targets. */
    private class NameUse(
        val imported: Set<FirBasedSymbol<*>>?,
        val referenced: FirBasedSymbol<*>?,
        val raw: FirBasedSymbol<*>?,
        val companion: Boolean,
        val name: KtSimpleNameExpression,
        val start: Int,
        val end: Int,
    )

    /** Stands for a looked-up null in [Known]'s maps. */
    private val NONE = Any()

    @Synchronized
    private fun knownFor(resolved: KotlinAnalysis.Resolved): Known = kept.getOrPut(resolved) { Known(resolved) }

    @Suppress("UNCHECKED_CAST")
    private inline fun <T> HashMap<PsiElement, Any>.memo(key: PsiElement, make: () -> T?): T? {
        val kept = this[key]
        if (kept != null) return if (kept === NONE) null else kept as T
        val made = make()
        this[key] = made ?: NONE
        return made
    }

    private class Search(val resolved: KotlinAnalysis.Resolved) {
        val session = resolved.session
        val known: Known = knownFor(resolved)
        val kdoc: KDocLinks = known.kdoc
        val found = java.util.TreeMap<Int, KotlinOccurrence>()
        lateinit var targets: Set<FirBasedSymbol<*>>
        var variable = false

        fun run(leaf: PsiElement, offset: Int): List<KotlinOccurrence>? {
            special(leaf)?.let { return it }
            // A constructor's `val` parameter is the parameter and the property both, as their one declaration is.
            targets = targetsAt(leaf, offset).flatMap { target -> listOf(target) + ((target.source as? KtPsiSourceElement)?.psi?.let(resolved::psiOf)?.let(::ownSymbols) ?: emptyList()) }.toSet().ifEmpty { return null }
            variable = targets.any { it is FirVariableSymbol<*> && it !is FirEnumEntrySymbol && it !is FirSyntheticPropertySymbol }
            collect()
            return found.values.toList()
        }

        fun add(start: Int, end: Int, write: Boolean) {
            val kept = found[start]
            // A range both read and written (a declaration that is also a reference) is drawn as written.
            if (kept == null || write && !kept.write) found[start] = KotlinOccurrence(start, end, write)
        }

        fun add(element: PsiElement, write: Boolean) = add(element.textRange.startOffset, element.textRange.endOffset, write)

        /** Places IntelliJ answers without a symbol: a function's or a loop's exits, labels, packages. */
        fun special(leaf: PsiElement): List<KotlinOccurrence>? {
            val parent = leaf.parent
            KotlinExits(resolved).at(leaf)?.let { return it }
            if (parent is KtLabelReferenceExpression) labelled(parent)?.let { return it }
            packageSegment(leaf)?.let { return it }
            return null
        }

        /** A label's: an explicit label and the jumps to it, or a lambda's braces and its labelled returns. */
        fun labelled(label: KtLabelReferenceExpression): List<KotlinOccurrence>? {
            val name = label.getReferencedName()
            val declaring = label.getParentOfType<KtLabeledExpression>(true)?.takeIf { it.getTargetLabel() === label }
            val jump = label.getParentOfType<KtExpressionWithLabel>(true)?.takeIf { it.getTargetLabel() === label }
            val labelled = declaring ?: jump?.let { j -> generateSequence<PsiElement>(j) { it.parent }.filterIsInstance<KtLabeledExpression>().firstOrNull { it.getLabelName() == name } }
            if (labelled != null) {
                val out = ArrayList<KotlinOccurrence>()
                labelled.getTargetLabel()?.let { out += nameOf(it) }
                labelled.accept(object : PsiRecursiveElementWalkingVisitor() {
                    override fun visitElement(element: PsiElement) {
                        if (element is KtExpressionWithLabel && element !is KtLabeledExpression && element !is org.jetbrains.kotlin.psi.KtInstanceExpressionWithLabel && element.getLabelName() == name) {
                            val nearest = generateSequence<PsiElement>(element) { it.parent }.filterIsInstance<KtLabeledExpression>().firstOrNull { it.getLabelName() == name }
                            if (nearest === labelled) element.getTargetLabel()?.let { out += nameOf(it) }
                        }
                        super.visitElement(element)
                    }
                })
                return out.distinctBy { it.start }.sortedBy { it.start }
            }
            return null
        }

        /** The lambda a `return@name` returns from: the nearest passed to a call of a function by that name. */
        fun lambdaLabelled(returned: KtReturnExpression, name: String?): KtFunctionLiteral? =
            generateSequence<PsiElement>(returned) { it.parent }.filterIsInstance<KtFunctionLiteral>().firstOrNull { literal ->
                val lambda = literal.parent as? KtLambdaExpression ?: return@firstOrNull false
                val argument = lambda.parent as? KtLambdaArgument ?: lambda.parent as? KtValueArgument ?: return@firstOrNull false
                val call = argument.getParentOfType<KtCallExpression>(true) ?: return@firstOrNull false
                (call.calleeExpression as? KtSimpleNameExpression)?.getReferencedName() == name
            }

        /** A label's name, without its `@`. */
        fun nameOf(label: KtSimpleNameExpression): KotlinOccurrence {
            val element = label.getReferencedNameElement()
            val range = element.textRange
            val start = if (element.text.startsWith("@")) range.startOffset + 1 else range.startOffset
            return KotlinOccurrence(start, if (element.text.endsWith("@")) range.endOffset - 1 else range.endOffset, false)
        }

        /** A package's name in the package directive or an import: every place the file names that package. */
        fun packageSegment(leaf: PsiElement): List<KotlinOccurrence>? {
            val name = leaf.parent as? KtSimpleNameExpression ?: return null
            val fq = segmentName(name) ?: return null
            if (!session.symbolProvider.hasPackage(fq) && name.getParentOfType<KtPackageDirective>(true) == null) return null
            val out = ArrayList<KotlinOccurrence>()
            for (directive in listOfNotNull(resolved.file.packageDirective) + resolved.file.importDirectives) {
                directive.accept(object : PsiRecursiveElementWalkingVisitor() {
                    override fun visitElement(element: PsiElement) {
                        if (element is KtSimpleNameExpression && segmentName(element) == fq) out += KotlinOccurrence(element.textRange.startOffset, element.textRange.endOffset, false)
                        super.visitElement(element)
                    }
                })
            }
            return out
        }

        /** The dotted name up to and with [name], where it is a part of a package directive or an import's path. */
        fun segmentName(name: KtSimpleNameExpression): FqName? {
            if (name.textRange.startOffset >= known.headerEnd) return null
            val directive = name.getParentOfType<KtPackageDirective>(true) ?: name.getParentOfType<KtImportDirective>(true) ?: return null
            if (directive is KtImportDirective && directive.alias?.textRange?.contains(name.textRange) == true) return null
            val path = (directive as? KtImportDirective)?.importedReference ?: (directive as KtPackageDirective).packageNameExpression ?: return null
            if (!path.textRange.contains(name.textRange)) return null
            return FqName(path.text.substring(0, name.textRange.endOffset - path.textRange.startOffset).filterNot { it.isWhitespace() || it == '`' })
        }

        /** What the caret names: a declaration, a reference, a constructor's keyword, `by`, an import, a KDoc link. */
        /**
         * What the caret at [offset] names, as IntelliJ's `targetSymbols` finds it: a primary constructor where the
         * caret is on its opening parenthesis or before a parameter's name; else the name at [leaf] (the caret moved
         * back onto a name it ends); else the reference around the caret, or one that ends where the caret stands.
         */
        fun targetsAt(leaf: PsiElement, offset: Int): Set<FirBasedSymbol<*>> {
            // At an enum entry's `(`, the reference is its call to the class's constructor, which writes no name: its
            // uses have nothing to mark, so nothing is, as IntelliJ marks nothing there.
            val arguments = resolved.file.findElementAt(offset)?.takeIf { it.node.elementType == KtTokens.LPAR }?.parent as? org.jetbrains.kotlin.psi.KtValueArgumentList
            if ((arguments?.parent as? KtSuperTypeCallEntry)?.calleeExpression?.constructorReferenceExpression is org.jetbrains.kotlin.psi.KtEnumEntrySuperclassReferenceExpression) return emptySet()
            // The constructor where it begins at the caret; else what the name at the caret means; else the constructor
            // that begins just before it, where nothing does (`val` after `(`).
            primaryConstructorAt(offset)?.let { return it }
            targetsOf(leaf).ifEmpty { null }?.let { return it }
            if (offset > 0) primaryConstructorAt(offset - 1)?.let { return it }
            for (at in listOf(offset, offset - 1)) {
                val element = resolved.file.findElementAt(at) ?: continue
                referenceAround(element, at)?.let { return it }
            }
            return emptySet()
        }

        /**
         * The primary constructor, for the caret where it begins or just after (its `(`, or its `constructor`), which
         * stands for its name.
         */
        fun primaryConstructorAt(at: Int): Set<FirBasedSymbol<*>>? {
            val constructor = resolved.file.findElementAt(at)?.getParentOfType<KtPrimaryConstructor>(false) ?: return null
            return if (constructor.textOffset == at) ownSymbols(constructor).filterIsInstance<FirConstructorSymbol>().toSet() else null
        }

        /**
         * The reference whose text holds [at] and none inside it does: `this` and `super`, an indexing's brackets, an
         * `invoke`'s arguments, a constructor's delegation.
         */
        fun referenceAround(element: PsiElement, at: Int): Set<FirBasedSymbol<*>>? {
            for (e in generateSequence(element) { it.parent }) {
                if (e is org.jetbrains.kotlin.psi.KtFile || e is KtNamedDeclaration && e !is KtParameter && e !is org.jetbrains.kotlin.psi.KtDestructuringDeclarationEntry) return null
                when (e) {
                    is org.jetbrains.kotlin.psi.KtSuperExpression -> return setOfNotNull(superClass(e))
                    is org.jetbrains.kotlin.psi.KtThisExpression -> {
                        val bound = resolved.references[e.instanceReference] ?: e.getTargetLabel()?.let { resolved.references[it] }
                        return setOfNotNull((bound as? FirClassSymbol<*>)?.let(::own))
                    }
                    is KtConstructorDelegationCall -> if (e.calleeExpression?.textRange?.contains(at) == true) {
                        return setOfNotNull(resolved.calls[e]?.let(::own)?.let { if (it is FirConstructorSymbol && !isJava(it)) classOf(it) ?: it else it })
                    }
                    is KtArrayAccessExpression -> {
                        val brackets = e.indicesNode
                        if (brackets.textRange.contains(at)) arrayCall(e)?.let { return setOf(own(it)) }
                    }
                    is KtCallExpression -> if (e in resolved.implicitInvokes) {
                        val arguments = e.valueArgumentList
                        if (arguments != null && arguments.textRange.contains(at)) resolved.calls[e]?.let(::own)?.takeIf { !isFunctionTypeInvoke(it) }?.let { return setOf(it) }
                    }
                    is org.jetbrains.kotlin.psi.KtBinaryExpression -> if (e.operationReference.textRange.contains(at)) {
                        // `a[i] = b`'s `=` calls `set`.
                        val left = e.left as? KtArrayAccessExpression
                        if (e.operationToken == KtTokens.EQ && left != null) arrayCall(left)?.let { return setOf(own(it)) }
                    }
                    else -> {}
                }
            }
            return null
        }

        /** What `==` or `!=` calls: the `equals` its left side's type has, as IntelliJ resolves the operator. */
        fun equalsOf(operator: KtOperationReferenceExpression): FirBasedSymbol<*>? {
            val token = operator.operationSignTokenType
            if (token != KtTokens.EQEQ && token != KtTokens.EXCLEQ) return null
            val left = (operator.parent as? org.jetbrains.kotlin.psi.KtBinaryExpression)?.left ?: return null
            val type = resolved.expressionTypes[left] as? ConeClassLikeType ?: return null
            val owner = type.lookupTag.toClassSymbol(session) ?: return null
            val scope = owner.unsubstitutedScope(session, resolved.scopeSession, false, FirResolvePhase.STATUS)
            var found: FirNamedFunctionSymbol? = null
            scope.processFunctionsByName(org.jetbrains.kotlin.util.OperatorNameConventions.EQUALS) { if (found == null && it.fir.valueParameters.size == 1) found = it }
            return found?.unwrapFakeOverrides()?.let(::own)
        }

        /** Whether [symbol] is a function type's `invoke`, which has no declaration IntelliJ finds the uses of. */
        fun isFunctionTypeInvoke(symbol: FirBasedSymbol<*>): Boolean {
            val classId = (symbol as? FirNamedFunctionSymbol)?.callableId?.classId ?: return false
            return classId.packageFqName.asString().let { it == "kotlin" || it == "kotlin.coroutines" || it == "kotlin.reflect" } &&
                Regex("""(Suspend)?K?Function\d+""").matches(classId.shortClassName.asString())
        }

        /** What an indexing calls: `get`, or `set` where it is assigned to. */
        fun arrayCall(access: KtArrayAccessExpression): FirBasedSymbol<*>? {
            resolved.calls[access]?.let { return it }
            val assignment = access.parent as? org.jetbrains.kotlin.psi.KtBinaryExpression ?: return null
            return if (assignment.left === access && assignment.operationToken == KtTokens.EQ) resolved.calls[assignment] else null
        }

        /** The class `super` calls, as its type names it. */
        fun superClass(expression: org.jetbrains.kotlin.psi.KtSuperExpression): FirBasedSymbol<*>? {
            val type = resolved.expressionTypes[expression] as? ConeClassLikeType ?: return null
            return session.symbolProvider.getClassLikeSymbolByClassId(type.lookupTag.classId)
        }

        /** What the name or keyword [leaf] names: a declaration, a reference, `constructor`, `by`, an import, a KDoc link. */
        fun targetsOf(leaf: PsiElement): Set<FirBasedSymbol<*>> {
            val parent = leaf.parent
            // `constructor`: the constructor.
            if (parent is KtConstructor<*> && parent.getConstructorKeyword() === leaf) return ownSymbols(parent).filterIsInstance<FirConstructorSymbol>().toSet()
            if (parent is KtDeclarationModifierList) return emptySet()
            // An unnamed object's `object` (a companion's) stands for its name.
            if (leaf.node.elementType == KtTokens.OBJECT_KEYWORD && parent is org.jetbrains.kotlin.psi.KtObjectDeclaration && parent.nameIdentifier == null) return ownSymbols(parent).toSet()
            if (leaf.node.elementType == KtTokens.BY_KEYWORD && parent is KtPropertyDelegate) {
                return delegateAccessors(parent.parent as? KtProperty ?: return emptySet()).toSet()
            }
            if (parent is KDocName) return kdoc.symbols(parent).map(::own).toSet()
            val declared = generateSequence<PsiElement>(leaf) { it.parent }.take(3).filterIsInstance<KtNamedDeclaration>().firstOrNull { it.nameIdentifier === leaf }
            if (declared != null) return ownSymbols(declared).toSet()
            val name = generateSequence<PsiElement>(leaf) { it.parent }.take(3).filterIsInstance<KtSimpleNameExpression>().firstOrNull() ?: return emptySet()
            if (name.parent is KtValueArgumentName) return setOfNotNull(namedParameter(name.parent as KtValueArgumentName))
            imported(name)?.let { return it }
            val symbol = referenced(name) ?: return emptySet()
            // IntelliJ's K2 Kotlin finds no uses of a lambda's implicit `it`.
            if (symbol is FirValueParameterSymbol && symbol.source?.kind == KtFakeSourceElementKind.ItLambdaParameter) return emptySet()
            return setOf(symbol)
        }

        /** The declaration's own symbols ([KotlinAnalysis.Resolved.declarations]), as originals. */
        fun ownSymbols(psi: PsiElement): List<FirBasedSymbol<*>> = resolved.declarations[psi].orEmpty().map(::own)

        fun own(symbol: FirBasedSymbol<*>): FirBasedSymbol<*> = KotlinUsages.original(symbol)

        /**
         * What a name refers to, as IntelliJ's references resolve: a Kotlin class's constructor stands for its class, a
         * Java one for itself; a `field` for its property; a qualifier that calls its companion for the companion.
         */
        fun referenced(name: KtSimpleNameExpression): FirBasedSymbol<*>? = known.referenced.memo(name) { referencedNow(name) }

        fun referencedNow(name: KtSimpleNameExpression): FirBasedSymbol<*>? {
            val raw = rawReference(name) ?: typeName(name) ?: return null
            if (raw is FirBackingFieldSymbol) return raw.propertySymbol
            if (name in resolved.companionQualifiers && raw is FirRegularClassSymbol) return raw.fir.companionObjectSymbol ?: raw
            if (raw is FirConstructorSymbol && !isJava(raw)) return classOf(raw) ?: raw
            return raw
        }

        fun rawReference(name: KtSimpleNameExpression): FirBasedSymbol<*>? = known.raw.memo(name) { rawReferenceNow(name) }

        fun rawReferenceNow(name: KtSimpleNameExpression): FirBasedSymbol<*>? {
            varargElement(name)?.let { return it }
            val call = name.parent as? KtCallExpression
            val symbol = (name as? KtOperationReferenceExpression)?.let { resolved.assignmentOperators[it.parent] ?: equalsOf(it) }
                ?: resolved.references[name]
                ?: call?.takeIf { it.calleeExpression === name && it !in resolved.implicitInvokes }?.let { resolved.calls[it] }
                ?: (name as? KtOperationReferenceExpression)?.let { resolved.calls[it.parent] }
                ?: KotlinColours.classifierAt(resolved, name)
                ?: suspendLambda(name)
                ?: return null
            return own(symbol)
        }

        /**
         * `suspend { }`'s `suspend`, which the compiler makes a suspending lambda of without calling anything, and which
         * IntelliJ resolves to `kotlin.suspend`.
         */
        fun suspendLambda(name: KtSimpleNameExpression): FirBasedSymbol<*>? {
            val call = name.parent as? KtCallExpression ?: return null
            if (call.calleeExpression !== name || name.getReferencedName() != "suspend" || call.lambdaArguments.size != 1) return null
            return session.symbolProvider.getTopLevelCallableSymbols(FqName("kotlin"), org.jetbrains.kotlin.name.Name.identifier("suspend")).firstOrNull()
        }

        /** Whether a constructor is a Java class's. */
        fun isJava(symbol: FirConstructorSymbol) = classOf(symbol)?.fir?.origin is FirDeclarationOrigin.Java

        fun classOf(constructor: FirConstructorSymbol): FirClassSymbol<*>? =
            constructor.containingClassLookupTag()?.toClassSymbol(session)

        /** A type's name the analysis kept no type for: a `where` clause's subject, a part of `T & Any`, a `vararg`'s element. */
        fun typeName(name: KtSimpleNameExpression): FirBasedSymbol<*>? {
            val constraint = name.parent as? KtTypeConstraint
            if (constraint != null && constraint.subjectTypeParameterName === name) return typeParameterNamed(name, name.getReferencedName())
            val userType = name.parent as? KtUserType ?: return null
            if (userType.referenceExpression !== name || userType.qualifier != null) return null
            var e: PsiElement = userType
            while (e.parent is KtNullableType) e = e.parent
            if (e.parent is KtIntersectionType || e.parent is KtTypeReference && e.parent.parent is KtIntersectionType) {
                return typeParameterNamed(name, name.getReferencedName())
                    ?: session.symbolProvider.getClassLikeSymbolByClassId(ClassId.topLevel(FqName("kotlin.${name.getReferencedName()}")))
            }
            return null
        }

        /** A `vararg` parameter's written type names its elements' type, where the analysis keeps the array's. */
        fun varargElement(name: KtSimpleNameExpression): FirBasedSymbol<*>? {
            val userType = name.parent as? KtUserType ?: return null
            if (userType.referenceExpression !== name || userType.qualifier != null) return null
            var e: PsiElement = userType
            while (e.parent is KtNullableType) e = e.parent
            val reference = e.parent as? KtTypeReference ?: return null
            val parameter = reference.parent as? KtParameter ?: return null
            if (!parameter.isVarArg || parameter.typeReference !== reference) return null
            return when (val element = resolved.types[reference]?.arrayElementType()) {
                is ConeTypeParameterType -> element.lookupTag.typeParameterSymbol
                is ConeClassLikeType -> session.symbolProvider.getClassLikeSymbolByClassId(element.lookupTag.classId)
                else -> null
            }
        }

        /** The type parameter of the declarations around [at] named [name], the nearest first. */
        fun typeParameterNamed(at: PsiElement, name: String): FirTypeParameterSymbol? {
            for (owner in generateSequence(at) { it.parent }.filterIsInstance<KtTypeParameterListOwner>()) {
                val parameter = owner.typeParameters.firstOrNull { it.name == name } ?: continue
                return ownSymbols(parameter).filterIsInstance<FirTypeParameterSymbol>().firstOrNull()
            }
            return null
        }

        /** What an import's last name (or a class along its path) imports: every class and top-level callable so named. */
        fun imported(name: KtSimpleNameExpression): Set<FirBasedSymbol<*>>? = known.imported.memo(name) { importedNow(name) }

        fun importedNow(name: KtSimpleNameExpression): Set<FirBasedSymbol<*>>? {
            val fq = segmentName(name) ?: return null
            if (name.getParentOfType<KtImportDirective>(true) == null) return null
            val provider = session.symbolProvider
            val out = LinkedHashSet<FirBasedSymbol<*>>()
            val parts = fq.pathSegments()
            for (split in parts.indices) {
                val packageName = FqName.fromSegments(parts.subList(0, split).map { it.asString() })
                val relative = FqName.fromSegments(parts.subList(split, parts.size).map { it.asString() })
                provider.getClassLikeSymbolByClassId(ClassId(packageName, relative, false))?.let { out += it }
            }
            if (!fq.isRoot) out += provider.getTopLevelCallableSymbols(fq.parent(), fq.shortName())
            return out
        }

        /** The parameter a named argument names, of the function (or annotation's constructor) its call calls. */
        fun namedParameter(name: KtValueArgumentName): FirBasedSymbol<*>? {
            val call = name.getParentOfType<KtCallElement>(true) ?: return null
            if (call is KtCallExpression) return KotlinUsages.namedParameter(resolved, name)
            val annotation = call as? KtAnnotationEntry ?: return null
            val typeName = (annotation.typeReference?.typeElement as? KtUserType)?.referenceExpression ?: return null
            val annotationClass = KotlinColours.classifierAt(resolved, typeName) as? FirRegularClassSymbol ?: return null
            val constructor = annotationClass.fir.declarations.filterIsInstance<org.jetbrains.kotlin.fir.declarations.FirConstructor>().firstOrNull { it.isPrimary } ?: return null
            return constructor.valueParameters.firstOrNull { it.name == name.asName }?.let(::parameterSymbol)
        }

        /** A parameter's symbol, as the module's declarations give it (the parameter, not the property it makes). */
        fun parameterSymbol(parameter: FirValueParameter): FirBasedSymbol<*> {
            val psi = (parameter.source as? KtPsiSourceElement)?.psi?.let(resolved::psiOf) ?: return parameter.symbol
            return resolved.declarations[psi]?.firstOrNull { it is FirValueParameterSymbol } ?: parameter.symbol
        }

        /** What a property's `by` calls: its delegate's `getValue`, and `setValue` for a `var`. */
        fun delegateAccessors(property: KtProperty): List<FirBasedSymbol<*>> {
            val symbol = resolved.declarations[property]?.firstOrNull() as? FirPropertySymbol ?: return emptyList()
            fun called(body: org.jetbrains.kotlin.fir.expressions.FirBlock?): FirBasedSymbol<*>? {
                val statement = body?.statements?.firstOrNull() ?: return null
                val call = ((statement as? FirReturnExpression)?.result ?: statement) as? FirFunctionCall ?: return null
                return (call.calleeReference as? FirResolvedNamedReference)?.resolvedSymbol?.let(::own)
            }
            return listOfNotNull(called(symbol.fir.getter?.body), called(symbol.fir.setter?.body))
        }

        // Each callable's overridden ones, transitively, with itself: a reference to one is a reference to the others.
        val ancestry = known.ancestry

        fun ancestors(symbol: FirCallableSymbol<*>): Set<FirCallableSymbol<*>> = ancestry.getOrPut(symbol) {
            val out = LinkedHashSet<FirCallableSymbol<*>>()
            out += symbol
            val unwrapped = symbol.unwrapFakeOverrides()
            out += unwrapped
            val owner = unwrapped.containingClassLookupTag()?.toClassSymbol(session)
            if (owner != null && (unwrapped is FirNamedFunctionSymbol || unwrapped is FirPropertySymbol)) {
                val scope = owner.unsubstitutedScope(session, resolved.scopeSession, false, FirResolvePhase.STATUS)
                when (unwrapped) {
                    is FirNamedFunctionSymbol -> {
                        scope.processFunctionsByName(unwrapped.name) {}
                        scope.processOverriddenFunctions(unwrapped) { out += it; out += it.unwrapFakeOverrides(); ProcessorAction.NEXT }
                    }
                    is FirPropertySymbol -> {
                        scope.processPropertiesByName(unwrapped.name) {}
                        scope.processOverriddenProperties(unwrapped) { out += it; out += it.unwrapFakeOverrides(); ProcessorAction.NEXT }
                    }
                    else -> {}
                }
            }
            out.map { own(it) as FirCallableSymbol<*> }.toSet() + out
        }

        /**
         * Whether a reference to [symbol] is one to the targets: the same declaration (a library's inherited member is
         * its declaring class's), or, for a member the sources declare, one along an override chain with it.
         */
        fun matches(symbol: FirBasedSymbol<*>?): Boolean {
            if (symbol == null) return false
            if (symbol in targets) return true
            if (symbol is FirConstructorSymbol && classOf(symbol)?.let { it in targets } == true) return true
            if (symbol is FirCallableSymbol<*> && (symbol is FirNamedFunctionSymbol || symbol is FirPropertySymbol)) {
                val unwrapped = own(symbol.unwrapFakeOverrides())
                for (target in targets) {
                    if (target !is FirNamedFunctionSymbol && target !is FirPropertySymbol) continue
                    target as FirCallableSymbol<*>
                    if (unwrapped == own(target.unwrapFakeOverrides())) return true
                    if (target.fir.origin != FirDeclarationOrigin.Source) continue
                    if (target in ancestors(symbol) || symbol in ancestors(target) || unwrapped in ancestors(target)) return true
                }
            }
            return false
        }

        private fun <K> addIndex(map: HashMap<K, ArrayList<Int>>, key: K, index: Int) {
            val list = map.getOrPut(key) { ArrayList(4) }
            if (list.isEmpty() || list[list.size - 1] != index) list.add(index)
        }

        private fun indexSymbol(symbol: FirBasedSymbol<*>?, index: Int) {
            if (symbol == null) return
            addIndex(known.bySymbol, symbol, index)
            if (symbol is FirConstructorSymbol) classOf(symbol)?.let { addIndex(known.bySymbol, it, index) }
            if (symbol is FirCallableSymbol<*> && (symbol is FirNamedFunctionSymbol || symbol is FirPropertySymbol)) {
                val unwrapped = own(symbol.unwrapFakeOverrides())
                if (unwrapped !== symbol) addIndex(known.bySymbol, unwrapped, index)
                addIndex(known.byCallableName, symbol.name, index)
                if (unwrapped is FirCallableSymbol<*> && unwrapped.name != symbol.name) addIndex(known.byCallableName, unwrapped.name, index)
            }
        }

        /** Builds [Known.bySymbol] and [Known.byCallableName] once for this analysis. */
        private fun ensureIndex() {
            if (known.indexed) return
            synchronized(known) {
                if (known.indexed) return
                val candidates = known.candidates
                for (index in candidates.indices) {
                    val element = candidates[index]
                    if (element is KtSimpleNameExpression && element !is KtLabelReferenceExpression && element !is KtOperationReferenceExpression) {
                        val use = nameUse(index, element) ?: continue
                        val imported = use.imported
                        if (imported != null) {
                            for (s in imported) indexSymbol(s, index)
                        } else {
                            indexSymbol(use.referenced, index)
                            if (use.companion || use.raw is FirConstructorSymbol) indexSymbol(use.raw, index)
                        }
                    } else {
                        when (element) {
                            is KtNamedDeclaration -> if (element.nameIdentifier != null) for (s in ownSymbols(element)) indexSymbol(s, index)
                            is KtValueArgumentName -> indexSymbol(namedParameter(element), index)
                            is KDocName -> for (s in known.links.getOrPut(element) { kdoc.symbols(element) }) indexSymbol(own(s), index)
                            is KtConstructorDelegationCall -> indexSymbol(resolved.calls[element]?.let(::own), index)
                            is KtSuperTypeCallEntry -> indexSymbol(resolved.calls[element]?.let(::own), index)
                            is KtPropertyDelegate -> (element.parent as? KtProperty)?.let(::delegateAccessors)?.forEach { indexSymbol(it, index) }
                            is KtArrayAccessExpression -> indexSymbol(arrayCall(element)?.let(::own), index)
                            is KtCallExpression -> if (element in resolved.implicitInvokes) indexSymbol(resolved.calls[element]?.let(::own), index)
                            is KtLabelReferenceExpression -> {
                                val symbol = resolved.references[element]?.let(::own)
                                    ?: (element.parent?.parent as? KtReturnExpression)?.let { returned -> lambdaLabelled(returned, element.getReferencedName()) }
                                        ?.let { literal -> (literal.parent?.parent?.getParentOfType<KtCallExpression>(false))?.let { resolved.calls[it] }?.let(::own) }
                                indexSymbol(symbol, index)
                            }
                            is KtOperationReferenceExpression -> if (element.operationSignTokenType != KtTokens.EQ) {
                                val symbol = (resolved.assignmentOperators[element.parent] ?: equalsOf(element) ?: resolved.references[element] ?: resolved.calls[element.parent])?.let(::own)
                                indexSymbol(symbol, index)
                            }
                            else -> {}
                        }
                    }
                }
                known.indexed = true
            }
        }

        fun collect() {
            ensureIndex()
            val candidates = known.candidates
            var single: ArrayList<Int>? = null
            var merged: java.util.BitSet? = null
            fun take(list: ArrayList<Int>?) {
                if (list == null || list.isEmpty()) return
                if (merged != null) {
                    for (i in 0 until list.size) merged!!.set(list[i])
                } else if (single == null) {
                    single = list
                } else if (single !== list) {
                    val first = single!!
                    val bits = java.util.BitSet(candidates.size)
                    for (i in 0 until first.size) bits.set(first[i])
                    for (i in 0 until list.size) bits.set(list[i])
                    merged = bits
                }
            }
            for (target in targets) {
                take(known.bySymbol[target])
                if (target is FirCallableSymbol<*> && (target is FirNamedFunctionSymbol || target is FirPropertySymbol)) {
                    val unwrapped = own(target.unwrapFakeOverrides())
                    if (unwrapped != target) take(known.bySymbol[unwrapped])
                    if (target.fir.origin == FirDeclarationOrigin.Source) {
                        take(known.byCallableName[target.name])
                        if (unwrapped is FirCallableSymbol<*> && unwrapped.name != target.name) take(known.byCallableName[unwrapped.name])
                    }
                }
            }
            fun runAt(index: Int) {
                val element = candidates[index]
                // A simple name (a label's and an operator's are visit's), compared by what it was found to refer to.
                if (element is KtSimpleNameExpression && element !is KtLabelReferenceExpression && element !is KtOperationReferenceExpression) {
                    visitName(index, element)
                } else {
                    visit(element)
                }
            }
            val bits = merged
            if (bits != null) {
                var index = bits.nextSetBit(0)
                while (index >= 0) {
                    runAt(index)
                    index = bits.nextSetBit(index + 1)
                }
            } else {
                val list = single ?: return
                for (i in 0 until list.size) runAt(list[i])
            }
        }

        /** [name]'s use, kept in [Known.names] at [index]; null where it is never a use. */
        fun nameUse(index: Int, name: KtSimpleNameExpression): NameUse? {
            val kept = known.names[index]
            if (kept != null) return if (kept === NONE) null else kept as NameUse
            val made = nameUseNow(name)
            known.names[index] = made ?: NONE
            return made
        }

        fun nameUseNow(element: KtSimpleNameExpression): NameUse? {
            if (element.parent is KtValueArgumentName || element.parent is KDocName) return null
            // An enum entry's call to its class's constructor names nothing written.
            if (element is org.jetbrains.kotlin.psi.KtEnumEntrySuperclassReferenceExpression) return null
            if (segmentName(element) != null && element.getParentOfType<KtImportDirective>(true) == null) return null
            val range = element.getReferencedNameElement().textRange
            val symbol = imported(element)?.takeIf { it.isNotEmpty() }
            if (symbol != null) return NameUse(symbol, null, null, false, element, range.startOffset, range.endOffset)
            // A `field` is the property's, not a use of it; `this` and `super` name their class, but are not uses of it.
            val raw = rawReference(element)
            if (raw is FirBackingFieldSymbol) return null
            if (element.parent is org.jetbrains.kotlin.psi.KtInstanceExpressionWithLabel && (element.parent as org.jetbrains.kotlin.psi.KtInstanceExpressionWithLabel).instanceReference === element) return null
            return NameUse(null, referenced(element), raw, element in resolved.companionQualifiers, element, range.startOffset, range.endOffset)
        }

        fun visitName(index: Int, element: KtSimpleNameExpression) {
            val use = nameUse(index, element) ?: return
            val imported = use.imported
            if (imported != null) {
                if (imported.any { matches(it) }) add(use.start, use.end, false)
                return
            }
            // A Kotlin class's constructor call is a use of the class; a companion's qualifier is one of its class too.
            val classMatch = use.companion && use.raw in targets
            // A constructor's call is a use of the constructor too.
            if (matches(use.referenced) || classMatch || use.raw.let { it is FirConstructorSymbol && it in targets }) {
                add(use.start, use.end, variable && writes(use.name))
            }
        }

        fun visit(element: PsiElement) {
            when (element) {
                is KtNamedDeclaration -> {
                    val name = element.nameIdentifier
                    if (name != null && ownSymbols(element).any { it in targets }) add(name, variable && (element is KtVariableDeclaration || element is KtParameter))
                }
                is KtValueArgumentName -> if (namedParameter(element) in targets) add(element.referenceExpression, variable)
                is KDocName -> if (known.links.getOrPut(element) { kdoc.symbols(element) }.any { matches(own(it)) }) {
                    val last = element.lastChild
                    add(last, false)
                }
                is KtConstructorDelegationCall -> if (matches(resolved.calls[element]?.let(::own))) element.calleeExpression?.let { add(it, false) }
                is KtSuperTypeCallEntry -> if (matches(resolved.calls[element]?.let(::own))) {
                    // An enum entry's call to its class's constructor writes no name (its reference stands for the
                    // whole class): nothing to mark, as IntelliJ marks nothing there.
                    (element.typeReference?.typeElement as? KtUserType)?.referenceExpression
                        ?.takeIf { it !is org.jetbrains.kotlin.psi.KtEnumEntrySuperclassReferenceExpression }
                        ?.let { add(it.getReferencedNameElement(), false) }
                }
                is KtPropertyDelegate -> {
                    val by = element.byKeywordNode.psi
                    val property = element.parent as? KtProperty
                    if (property != null && delegateAccessors(property).any(::matches)) add(by, false)
                }
                is KtArrayAccessExpression -> if (matches(arrayCall(element)?.let(::own))) {
                    element.leftBracket?.let { add(it, false) }
                    element.rightBracket?.let { add(it, false) }
                }
                is KtCallExpression -> if (element in resolved.implicitInvokes && matches(resolved.calls[element]?.let(::own))) {
                    element.valueArgumentList?.let { arguments ->
                        arguments.leftParenthesis?.let { add(it, false) }
                        arguments.rightParenthesis?.let { add(it, false) }
                    }
                    for (lambda in element.lambdaArguments) lambda.getLambdaExpression()?.functionLiteral?.let { literal ->
                        add(literal.lBrace, false)
                        literal.rBrace?.let { add(it, false) }
                    }
                }
                is KtLabelReferenceExpression -> {
                    // `this@Holder`'s label names the class; `return@forEach`'s, the function its lambda is passed to.
                    val symbol = resolved.references[element]?.let(::own)
                        ?: (element.parent?.parent as? KtReturnExpression)?.let { returned -> lambdaLabelled(returned, element.getReferencedName()) }
                            ?.let { literal -> (literal.parent?.parent?.getParentOfType<KtCallExpression>(false))?.let { resolved.calls[it] }?.let(::own) }
                    if (matches(symbol)) {
                        val name = nameOf(element)
                        add(name.start, name.end, false)
                    }
                }
                is KtOperationReferenceExpression -> {
                    if (element.operationSignTokenType == KtTokens.EQ) return
                    val symbol = (resolved.assignmentOperators[element.parent] ?: equalsOf(element) ?: resolved.references[element] ?: resolved.calls[element.parent])?.let(::own)
                    if (matches(symbol)) add(element, false)
                }
                else -> {}
            }
        }

        /** Whether [name] is written (or read and written), as `ReadWriteAccessChecker.readWriteAccessWithFullExpression` tells. */
        fun writes(name: KtSimpleNameExpression): Boolean {
            var expression: KtExpression = name.getQualifiedExpressionForSelectorOrThis()
            while (true) {
                val parent = expression.parent
                if (parent is KtParenthesizedExpression || parent is KtAnnotatedExpression || parent is KtLabeledExpression) expression = parent as KtExpression else break
            }
            val assignment = expression.getAssignmentByLHS()
            if (assignment != null) {
                if (assignment.operationToken == KtTokens.EQ) return true
                // `+=` that calls `plusAssign` (and the like) reads what it changes; one that assigns `plus`'s result writes it.
                val operator = resolved.assignmentOperators[assignment] ?: resolved.references[assignment.operationReference]
                val called = (operator as? FirNamedFunctionSymbol)?.name
                return called == null || called !in OperatorConventions.ASSIGNMENT_OPERATIONS.values
            }
            val parent = expression.parent
            return parent is KtUnaryExpression && (parent.operationToken == KtTokens.PLUSPLUS || parent.operationToken == KtTokens.MINUSMINUS)
        }
    }
}
