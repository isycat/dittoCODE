@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class, org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess::class)

package ditto.ide.code.kotlin

import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.descriptors.Visibilities
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirResolvePhase
import org.jetbrains.kotlin.fir.declarations.utils.visibility
import org.jetbrains.kotlin.fir.declarations.fullyExpandedClass
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.toSymbol
import org.jetbrains.kotlin.fir.resolve.scope
import org.jetbrains.kotlin.fir.scopes.CallableCopyTypeCalculator
import org.jetbrains.kotlin.fir.scopes.FirContainingNamesAwareScope
import org.jetbrains.kotlin.fir.scopes.defaultImportsProvider
import org.jetbrains.kotlin.fir.scopes.unsubstitutedScope
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirEnumEntrySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFieldSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirTypeAliasSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.fir.types.ConeErrorType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.ConeTypeParameterType
import org.jetbrains.kotlin.fir.types.FirResolvedTypeRef
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.renderReadable
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtCatchClause
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtDestructuringDeclaration
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtForExpression
import org.jetbrains.kotlin.psi.KtFunction
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtPackageDirective
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableReferenceExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.descriptors.Visibility
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.KtTypeAlias
import org.jetbrains.kotlin.psi.KtUserType

/**
 * Kotlin completion, from the compiler's analysis of the text with a placeholder name at the caret (as IntelliJ
 * completes): after a dot, the receiver's members (its type's scope: declared, inherited, mapped Java members) and the
 * extensions visible for it; elsewhere, the names in scope nearest first: locals and parameters, the members of the
 * classes around the caret, the file's declarations, its package's, imported ones, Kotlin's default imports, and
 * keywords. Offers match the typed prefix by its start or its camel humps.
 */
object KotlinCompletions {
    /** The name put at the caret before analysing, so the code reads as complete there. */
    const val PLACEHOLDER = "dittoCompletionPlaceholder"

    /** Kotlin's keywords offered where names are. */
    private val KEYWORDS = listOf(
        "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is", "null", "object",
        "return", "super", "this", "throw", "true", "try", "typealias", "val", "var", "when", "while", "override", "private",
        "internal", "protected", "public", "open", "abstract", "data", "enum", "sealed", "inline", "suspend", "lateinit", "const",
        "companion", "operator", "infix", "import", "package", "by", "init", "constructor", "where",
    )

    /** The packages every file sees whole, as the compiler has them for what the code is compiled for (`java.lang`, `kotlin.js`). */
    private fun defaultImports(session: FirSession): List<FqName> =
        session.defaultImportsProvider.getDefaultImports(true).filter { it.isAllUnder }.map { it.fqName }

    /** The most offers given, nearest and best matching first. */
    private const val MOST = 200

    /**
     * The offers for the word typed before [offset], in [resolved], analysed with [PLACEHOLDER] at [offset]. Where that
     * is [file] with [imported] added to it, as a name before the word needs it ([missing]), each offer brings that import.
     */
    fun at(resolved: KotlinAnalysis.Resolved, offset: Int, prefix: String, imported: FqName? = null, file: KtFile = resolved.file): List<KotlinOffer> {
        val name = nameAt(resolved, offset) ?: return emptyList()
        val found = LinkedHashMap<String, Pair<Int, KotlinOffer>>()
        fun add(rank: Int, offer: KotlinOffer) {
            if (offer.text == PLACEHOLDER || !matches(prefix, offer.text)) return
            val key = offer.text + "|" + offer.kind + "|" + offer.detail
            val kept = found[key]
            if (kept == null || kept.first > rank) found[key] = rank to offer
        }
        val reference = (name.parent as? KtCallableReferenceExpression)?.takeIf { it.callableReference === name }
        val receiver = receiverOf(name)
        val outer = (name.parent as? KtUserType)?.qualifier
        if (outer != null) {
            nested(resolved, outer, file, ::add)
        } else if (receiver != null) {
            members(resolved, receiver, reference != null, ::add)
        } else {
            names(resolved, name, ::add)
        }
        if (reference == null && outer == null && prefix.length >= UNSEEN_FROM && !isInImport(name)) unseen(resolved, receiver, prefix, imported, file, ::add)
        // By how it matches, what the file sees before what it would import, then by nearness, then shorter and alphabetical.
        return found.values.sortedWith(
            compareBy<Pair<Int, KotlinOffer>> { (rank, offer) -> if (quality(prefix, offer.text) < 2) (if (rank == UNSEEN) 2 else 0) + quality(prefix, offer.text) else if (rank == UNSEEN) 5 else 4 }
                .thenBy { it.first }.thenBy { it.second.text.length }.thenBy { it.second.text },
        ).take(MOST).map { (_, offer) -> if (imported == null || offer.imports.isNotEmpty()) offer else importing(offer, imported, KotlinIntentions.importEdits(file, listOf(imported))) }
    }

    /**
     * What the names before the dot at [offset] may stand for, most likely first, where one of them is of nothing the file
     * sees: with one of these imported, the dot has members to offer ([at]).
     */
    fun missing(resolved: KotlinAnalysis.Resolved, offset: Int): List<FqName> {
        val name = nameAt(resolved, offset)?.takeUnless(::isInImport) ?: return emptyList()
        val unknown = receiverOf(name)?.let { firstUnknown(resolved, it) } ?: return emptyList()
        if (!KotlinImportIndex.isRead(resolved)) return emptyList()
        val word = unknown.getReferencedName()
        val before = receiverOf(unknown)
        val provider = resolved.session.symbolProvider
        val found = if (before != null) {
            KotlinImportIndex.candidates(word, resolved, KotlinImportIndex.Wanted.MEMBER, resolved.expressionTypes[before]?.takeIf { it !is ConeErrorType } ?: return emptyList())
        } else {
            // The start of a name written with its package.
            if (provider.symbolNamesProvider.getPackageNames()?.any { it == word || it.startsWith("$word.") } ?: provider.hasPackage(FqName(word))) return emptyList()
            // A function's name alone is no value.
            val called = (unknown.parent as? KtCallExpression)?.calleeExpression === unknown
            KotlinImportIndex.candidates(word, resolved, KotlinImportIndex.Wanted.NAME).filter { candidate ->
                called || provider.getClassLikeSymbolByClassId(ClassId.topLevel(candidate)) != null || KotlinImportIndex.callables(resolved, candidate).any { it is FirVariableSymbol<*> }
            }
        }
        val seen = packagesSeenWhole(resolved).toSet() + resolved.file.importDirectives.mapNotNull { it.importedFqName }
        return found.filter { it !in seen && it.parent() !in seen }.take(MOST_MISSING)
    }

    /** The offers of each import a name before the dot may need ([missing]) as one list: those that match [prefix] best first, then the likeliest import's. */
    fun merged(prefix: String, offers: List<List<KotlinOffer>>): List<KotlinOffer> = offers.flatten().sortedBy { quality(prefix, it.text) }.take(MOST)

    /** The first name in [expression], from its left, that stands for nothing; null where each stands for something. */
    private fun firstUnknown(resolved: KotlinAnalysis.Resolved, expression: KtExpression): KtSimpleNameExpression? = when (expression) {
        is KtQualifiedExpression -> firstUnknown(resolved, expression.receiverExpression) ?: expression.selectorExpression?.let { firstUnknown(resolved, it) }
        is KtCallExpression -> expression.calleeExpression?.let { firstUnknown(resolved, it) }
        is KtSimpleNameExpression -> expression.takeIf { resolved.references[it] == null && resolved.expressionTypes[it].let { type -> type == null || type is ConeErrorType } }
        else -> null
    }

    private fun nameAt(resolved: KotlinAnalysis.Resolved, offset: Int): KtSimpleNameExpression? =
        generateSequence(resolved.file.findElementAt(offset)) { it.parent }.take(3).filterIsInstance<KtSimpleNameExpression>().firstOrNull()

    /** What stands before the dot (of a name or a call) or the `::` before [name]. */
    private fun receiverOf(name: KtSimpleNameExpression): KtExpression? {
        val selector = (name.parent as? KtCallExpression)?.takeIf { it.calleeExpression === name } ?: name
        return (selector.parent as? KtQualifiedExpression)?.takeIf { it.selectorExpression === selector }?.receiverExpression
            ?: (name.parent as? KtCallableReferenceExpression)?.takeIf { it.callableReference === name }?.receiverExpression
    }

    private fun isInImport(name: PsiElement) = generateSequence(name) { it.parent }.any { it is KtImportDirective || it is KtPackageDirective }

    /** [offer] with the [edits] that import [name], and its package said. */
    private fun importing(offer: KotlinOffer, name: FqName, edits: List<KotlinEdit>): KotlinOffer {
        val callable = offer.kind == KotlinSymbolKind.FUNCTION || offer.kind == KotlinSymbolKind.PROPERTY || offer.kind == KotlinSymbolKind.ENUM_ENTRY
        return KotlinOffer(offer.text, offer.kind, if (callable) "${offer.detail} (${name.parent()})" else offer.detail, offer.insert, offer.caretAt, edits)
    }

    /** After a dot in a type: the classes nested in the one [outer] names, imported with it where [file] does not see it. */
    private fun nested(resolved: KotlinAnalysis.Resolved, outer: KtUserType, file: KtFile, add: (Int, KotlinOffer) -> Unit) {
        val path = generateSequence(outer) { it.qualifier }.toList().asReversed().map { it.referencedName ?: return }
        val first = Name.identifier(path.first())
        val provider = resolved.session.symbolProvider
        fun classAt(start: ClassId): FirClassSymbol<*>? =
            provider.getClassLikeSymbolByClassId(path.drop(1).fold(start) { id, name -> id.createNestedClassId(Name.identifier(name)) })?.fullyExpandedClass(resolved.session)
        fun offer(from: FirClassSymbol<*>, rank: Int, add: (Int, KotlinOffer) -> Unit) {
            offerNested(from, from.unsubstitutedScope(resolved.session, resolved.scopeSession, false, FirResolvePhase.STATUS), rank, add)
        }
        val around = generateSequence<PsiElement>(outer) { it.parent }.filterIsInstance<KtClassOrObject>().mapNotNull { it.getClassId()?.createNestedClassId(first) }
        val byName = resolved.file.importDirectives.filter { !it.isAllUnder && it.importedName == first }.mapNotNull { it.importedFqName?.let(ClassId::topLevel) }
        val seen = (around + byName + packagesSeenWhole(resolved).map { ClassId(it, first) }).firstNotNullOfOrNull(::classAt)
        if (seen != null) return offer(seen, 0, add)
        if (!KotlinImportIndex.isRead(resolved)) return
        for (name in KotlinImportIndex.candidates(path.first(), resolved, KotlinImportIndex.Wanted.TYPE).take(MOST_UNSEEN)) {
            val edits = KotlinIntentions.importEdits(file, listOf(name))
            classAt(ClassId.topLevel(name))?.let { from -> offer(from, UNSEEN) { rank, offer -> add(rank, importing(offer, name, edits)) } }
        }
    }

    /**
     * What the file would have to import: classes, functions and properties of the project and its libraries, or, after
     * a dot, the extensions for the [receiver]'s type. After all it sees, each putting its import (and [also]) into [file] with it.
     */
    private fun unseen(resolved: KotlinAnalysis.Resolved, receiver: KtExpression?, prefix: String, also: FqName?, file: KtFile, add: (Int, KotlinOffer) -> Unit) {
        val type = receiver?.let { of -> resolved.expressionTypes[of]?.takeIf { it !is ConeErrorType } ?: return }
        if (!KotlinImportIndex.isRead(resolved)) return
        val seen = packagesSeenWhole(resolved).toSet()
        val imported = resolved.file.importDirectives.mapNotNull { it.importedFqName }.toSet()
        val provider = resolved.session.symbolProvider
        KotlinImportIndex.matching(resolved, if (receiver == null) KotlinImportIndex.Wanted.NAME else KotlinImportIndex.Wanted.MEMBER, type) { name -> if (matches(prefix, name)) quality(prefix, name) else null }
            .filter { it.parent() !in seen && it !in imported }.take(MOST_UNSEEN).forEach { name ->
                val imports = KotlinIntentions.importEdits(file, listOfNotNull(also, name))
                val unseen = { _: Int, offer: KotlinOffer -> add(UNSEEN, importing(offer, name, imports)) }
                if (receiver == null) provider.getClassLikeSymbolByClassId(ClassId.topLevel(name))?.let { offerClassifier(it, UNSEEN, unseen) }
                val receives = type?.let { receives(resolved, it) }
                for (symbol in KotlinImportIndex.callables(resolved, name)) {
                    if (receives?.invoke(symbol) ?: (symbol.fir.receiverParameter == null)) offerCallable(resolved, symbol, UNSEEN, unseen)
                }
            }
    }

    /** How many letters are typed before names the file does not see are offered: of one there are thousands. */
    private const val UNSEEN_FROM = 2

    /** The most names offered that the file does not see. */
    private const val MOST_UNSEEN = 50

    /** The most imports tried for a name before a dot: the text is analysed with each. */
    private const val MOST_MISSING = 3

    /** The rank of what the file does not see: after all it does. */
    private const val UNSEEN = Int.MAX_VALUE

    /** How [candidate], which [matches], does: it starts with [prefix] (0), but for its case (1), or by its humps (2). */
    private fun quality(prefix: String, candidate: String) = if (candidate.startsWith(prefix)) 0 else if (candidate.startsWith(prefix, ignoreCase = true)) 1 else 2

    /** Whether [candidate] starts with [prefix], ignoring case, or matches it by camel humps (`gI` for `getItem`). */
    fun matches(prefix: String, candidate: String): Boolean {
        if (prefix.isEmpty() || candidate.startsWith(prefix, ignoreCase = true)) return true
        if (!candidate.startsWith(prefix.substring(0, 1), ignoreCase = true)) return false
        var p = 0
        for ((i, c) in candidate.withIndex()) {
            if (p == prefix.length) return true
            val hump = i == 0 || c.isUpperCase() || candidate[i - 1] == '_'
            if (c.equals(prefix[p], ignoreCase = true) && (hump || p > 0 && candidate[i - 1].equals(prefix[p - 1], ignoreCase = true))) p++
        }
        return p == prefix.length
    }

    /**
     * After a dot: the receiver's members, or a class's nested classes, enum entries and companion's, or an object's
     * own; after `::` ([reference]), a class's own members as well.
     */
    private fun members(resolved: KotlinAnalysis.Resolved, receiver: KtExpression, reference: Boolean, add: (Int, KotlinOffer) -> Unit) {
        val session = resolved.session
        // A class named before the dot: its companion's members, its nested classes, its enum entries.
        val named = resolved.references[receiver] ?: (receiver as? KtQualifiedExpression)?.selectorExpression?.let { resolved.references[it] }
        val classifier = (named as? FirTypeAliasSymbol)?.fullyExpandedClass(session) ?: named
        if (classifier is FirClassSymbol<*>) {
            val scope = classifier.unsubstitutedScope(session, resolved.scopeSession, false, FirResolvePhase.STATUS)
            if (reference) {
                callables(resolved, scope, 0, null, add)
                return
            }
            offerNested(classifier, scope, 0, add)
            // What Java declares static; its enums' entries are below.
            classifier.fir.scopeProvider.getStaticCallableMemberScope(classifier.fir, session, resolved.scopeSession)?.let { statics ->
                callables(resolved, statics, 1, null) { rank, offer -> if (offer.kind != KotlinSymbolKind.ENUM_ENTRY) add(rank, offer) }
            }
            (classifier as? FirRegularClassSymbol)?.fir?.declarations?.forEach { declaration ->
                if (declaration is org.jetbrains.kotlin.fir.declarations.FirEnumEntry) add(0, KotlinOffer(declaration.name.asString(), KotlinSymbolKind.ENUM_ENTRY, classifier.classId.shortClassName.asString()))
            }
            (classifier as? FirRegularClassSymbol)?.fir?.companionObjectSymbol?.let { companion ->
                callables(resolved, companion.unsubstitutedScope(session, resolved.scopeSession, false, FirResolvePhase.STATUS), 1, null, add)
            }
            // An object's own members.
            if (classifier is FirRegularClassSymbol && classifier.classKind == ClassKind.OBJECT) callables(resolved, scope, 0, null, add)
            return
        }
        // Of a name that stands for nothing, nothing is known: not even what every value has.
        val type = resolved.expressionTypes[receiver]?.takeIf { it !is ConeErrorType } ?: return
        type.scope(session, resolved.scopeSession, CallableCopyTypeCalculator.DoNothing, FirResolvePhase.STATUS)?.let { callables(resolved, it, 0, null, add) }
        extensions(resolved, type, 2, add)
    }

    /** The classes nested in [of], whose [scope] is given: of a library's, the public ones. */
    private fun offerNested(of: FirClassSymbol<*>, scope: FirContainingNamesAwareScope, rank: Int, add: (Int, KotlinOffer) -> Unit) {
        for (name in scope.getClassifierNames()) scope.processClassifiersByNameWithSubstitution(name) { symbol, _ ->
            val visibility = (symbol as? FirClassLikeSymbol<*>)?.rawStatus?.visibility
            if (of.origin == FirDeclarationOrigin.Source || visibility == Visibilities.Public || visibility == Visibilities.Unknown) offerClassifier(symbol, rank, add)
        }
    }

    /** The callables of [scope], public ones (and those of the classes around the caret), each once. */
    private fun callables(resolved: KotlinAnalysis.Resolved, scope: FirContainingNamesAwareScope, rank: Int, inside: Set<ClassId>?, add: (Int, KotlinOffer) -> Unit) {
        for (name in scope.getCallableNames()) {
            scope.processFunctionsByName(name) { if (visible(it, inside)) add(rank, offerOf(resolved, it)) }
            scope.processPropertiesByName(name) { if (visible(it, inside)) offerOfVariable(it)?.let { offer -> add(rank, offer) } }
        }
    }

    private fun visible(symbol: FirCallableSymbol<*>, inside: Set<ClassId>?): Boolean {
        val visibility = symbol.visibility
        if (visibility == Visibilities.Public || visibility == Visibilities.Unknown) return true
        // A library's internal declarations are its own.
        if (visibility == Visibilities.Internal) return symbol.origin == FirDeclarationOrigin.Source
        val owner = symbol.callableId?.classId ?: return true
        return inside != null && owner in inside && visibility != Visibilities.PrivateToThis
    }

    /** Top-level extensions visible in the file whose receiver [type] can be. */
    private fun extensions(resolved: KotlinAnalysis.Resolved, type: ConeKotlinType, rank: Int, add: (Int, KotlinOffer) -> Unit) {
        val session = resolved.session
        val applies = receives(resolved, type)
        for (pkg in packagesInScope(resolved)) {
            val names = session.symbolProvider.symbolNamesProvider.getTopLevelCallableNamesInPackage(pkg) ?: continue
            for (name in names) {
                for (symbol in session.symbolProvider.getTopLevelCallableSymbols(pkg, name)) {
                    if (applies(symbol)) when (symbol) {
                        is FirNamedFunctionSymbol -> add(rank, offerOf(resolved, symbol))
                        is FirVariableSymbol<*> -> offerOfVariable(symbol)?.let { add(rank, it) }
                        else -> {}
                    }
                }
            }
        }
    }

    /** Whether an extension's receiver [type] can be. */
    internal fun receives(resolved: KotlinAnalysis.Resolved, type: ConeKotlinType): (FirCallableSymbol<*>) -> Boolean {
        val supertypes = supertypeClasses(resolved, type)
        return { symbol ->
            when (val receiver = (symbol.fir.receiverParameter?.typeRef as? FirResolvedTypeRef)?.coneType) {
                is ConeTypeParameterType -> true
                is ConeClassLikeType -> receiver.lookupTag.classId in supertypes || receiver.lookupTag.classId == ANY
                else -> false
            }
        }
    }

    /** The classes [type] is or extends, by their ids. */
    private fun supertypeClasses(resolved: KotlinAnalysis.Resolved, type: ConeKotlinType): Set<ClassId> {
        val out = HashSet<ClassId>()
        fun collect(type: ConeKotlinType?) {
            val tag = (type as? ConeClassLikeType)?.lookupTag ?: return
            if (!out.add(tag.classId)) return
            val symbol = tag.toSymbol(resolved.session) as? FirClassSymbol<*> ?: return
            for (superType in symbol.fir.superTypeRefs) collect((superType as? FirResolvedTypeRef)?.coneType)
        }
        collect(type.lowerBoundIfFlexible())
        out += ANY
        return out
    }

    private fun ConeKotlinType.lowerBoundIfFlexible(): ConeKotlinType = (this as? org.jetbrains.kotlin.fir.types.ConeFlexibleType)?.lowerBound ?: this

    /** The packages whose declarations the file sees without importing them by name: its own, star imports, the defaults. */
    private fun packagesInScope(resolved: KotlinAnalysis.Resolved): List<FqName> {
        return packagesSeenWhole(resolved) + resolved.file.importDirectives.filter { !it.isAllUnder }.mapNotNull { it.importedFqName?.parent() }
    }

    /** Those of [packagesInScope] all of whose declarations the file sees. */
    private fun packagesSeenWhole(resolved: KotlinAnalysis.Resolved): List<FqName> =
        listOf(resolved.file.packageFqName) + resolved.file.importDirectives.filter { it.isAllUnder }.mapNotNull { it.importedFqName } + defaultImports(resolved.session)

    /** A plain name: what is in scope at it, nearest first. */
    private fun names(resolved: KotlinAnalysis.Resolved, name: KtSimpleNameExpression, add: (Int, KotlinOffer) -> Unit) {
        val session = resolved.session
        val at = name.textRange.startOffset
        // Locals and parameters, the nearest first.
        var rank = 0
        var element: PsiElement? = name
        val classesAround = LinkedHashSet<KtClassOrObject>()
        // The DSLs (`@DslMarker` annotations) whose receivers the caret is already inside, nearest first.
        val dslsEntered = HashSet<ClassId>()
        while (element != null && element !is KtFile) {
            val parent = element.parent
            when (parent) {
                is KtBlockExpression -> for (statement in parent.statements) {
                    if (statement.textRange.startOffset >= at) break
                    when (statement) {
                        is KtProperty -> statement.name?.let { add(rank, KotlinOffer(it, KotlinSymbolKind.LOCAL, typeText(resolved, statement))) }
                        is KtDestructuringDeclaration -> statement.entries.forEach { e -> e.name?.let { add(rank, KotlinOffer(it, KotlinSymbolKind.LOCAL, "")) } }
                        is KtNamedFunction -> statement.name?.let { add(rank, functionOffer(it, statement)) }
                        else -> {}
                    }
                }
                is KtFunctionLiteral -> {
                    if (parent.valueParameters.isEmpty() && !parent.hasParameterSpecification()) add(rank, KotlinOffer("it", KotlinSymbolKind.PARAMETER, "the lambda's parameter"))
                    // A lambda with a receiver (`apply { }`, a builder's block): the receiver's members are in scope
                    // without a name, unless a nearer receiver of the same DSL hides it, as the compiler has it.
                    receiverOf(resolved, parent)?.let { receiver ->
                        val markers = dslMarkers(resolved, receiver)
                        if (markers.none { it in dslsEntered }) {
                            receiver.scope(session, resolved.scopeSession, CallableCopyTypeCalculator.DoNothing, FirResolvePhase.STATUS)?.let { callables(resolved, it, rank, null, add) }
                            extensions(resolved, receiver, rank + 1, add)
                        }
                        dslsEntered += markers
                    }
                }
                is KtForExpression -> parent.loopParameter?.name?.let { add(rank, KotlinOffer(it, KotlinSymbolKind.LOCAL, "")) }
                is KtCatchClause -> parent.catchParameter?.name?.let { add(rank, KotlinOffer(it, KotlinSymbolKind.LOCAL, parent.catchParameter?.typeReference?.text ?: "")) }
                is KtClassOrObject -> classesAround += parent
                else -> {}
            }
            if (parent is KtFunction) for (parameter in parent.valueParameters) parameter.name?.let { add(rank, KotlinOffer(it, KotlinSymbolKind.PARAMETER, parameter.typeReference?.text ?: "")) }
            if (parent is KtClassOrObject) parent.primaryConstructorParameters.forEach { p -> p.name?.let { add(rank + 1, KotlinOffer(it, if (p.hasValOrVar()) KotlinSymbolKind.PROPERTY else KotlinSymbolKind.PARAMETER, p.typeReference?.text ?: "")) } }
            element = parent
            rank++
        }
        // The members of the classes around, with what they inherit, and their companions'.
        val inside = classesAround.mapNotNull { it.getClassId() }.toSet()
        for (klass in classesAround) {
            val symbol = klass.getClassId()?.let { session.symbolProvider.getClassLikeSymbolByClassId(it) } as? FirClassSymbol<*> ?: continue
            val scope = symbol.unsubstitutedScope(session, resolved.scopeSession, false, FirResolvePhase.STATUS)
            callables(resolved, scope, rank, inside, add)
            for (n in scope.getClassifierNames()) scope.processClassifiersByNameWithSubstitution(n) { symbol, _ -> offerClassifier(symbol, rank, add) }
            (symbol as? FirRegularClassSymbol)?.fir?.companionObjectSymbol?.let { companion ->
                callables(resolved, companion.unsubstitutedScope(session, resolved.scopeSession, false, FirResolvePhase.STATUS), rank, inside, add)
            }
            rank++
        }
        // The file's own declarations.
        for (declaration in resolved.file.declarations) offerDeclaration(resolved, declaration, rank, add)
        rank++
        // Its package's, those imported by name, then star imports and Kotlin's defaults.
        val provider = session.symbolProvider
        val pkg = resolved.file.packageFqName
        offerPackage(resolved, pkg, rank++, add)
        for (import in resolved.file.importDirectives) {
            val fq = import.importedFqName ?: continue
            if (import.isAllUnder) continue
            val shown = import.aliasName ?: fq.shortName().asString()
            provider.getClassLikeSymbolByClassId(ClassId.topLevel(fq))?.let { offerClassifier(it, rank, add, shown) }
            for (symbol in provider.getTopLevelCallableSymbols(fq.parent(), fq.shortName())) offerCallable(resolved, symbol, rank, add, shown)
        }
        rank++
        for (star in resolved.file.importDirectives.filter { it.isAllUnder }.mapNotNull { it.importedFqName }) offerPackage(resolved, star, rank, add)
        rank++
        for (default in defaultImports(session)) offerPackage(resolved, default, rank, add)
        rank++
        for (keyword in KEYWORDS) add(rank, KotlinOffer(keyword, KotlinSymbolKind.KEYWORD, ""))
    }

    /** The type the lambda [literal] has as its receiver (`T.() -> Unit` given a block), or null where it has none. */
    private fun receiverOf(resolved: KotlinAnalysis.Resolved, literal: KtFunctionLiteral): ConeKotlinType? {
        val function = (resolved.declarations[literal] ?: resolved.declarations[literal.parent])
            ?.firstNotNullOfOrNull { it as? org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousFunctionSymbol } ?: return null
        return (function.fir.receiverParameter?.typeRef as? FirResolvedTypeRef)?.coneType
    }

    /**
     * The DSLs [type] is a receiver of: the annotations marked `@DslMarker` of its class and of every class it extends,
     * as the compiler has them (a builder's scopes sharing one marked base are one DSL).
     */
    private fun dslMarkers(resolved: KotlinAnalysis.Resolved, type: ConeKotlinType): Set<ClassId> {
        val provider = resolved.session.symbolProvider
        val found = HashSet<ClassId>()
        val seen = HashSet<ClassId>()
        fun visit(type: ConeKotlinType) {
            val classId = (type.lowerBoundIfFlexible() as? ConeClassLikeType)?.lookupTag?.classId ?: return
            if (!seen.add(classId)) return
            val symbol = provider.getClassLikeSymbolByClassId(classId) ?: return
            symbol.resolvedAnnotationClassIds.filterTo(found) { annotation ->
                provider.getClassLikeSymbolByClassId(annotation)?.resolvedAnnotationClassIds?.contains(DSL_MARKER) == true
            }
            (symbol as? FirClassSymbol<*>)?.resolvedSuperTypes?.forEach(::visit)
        }
        visit(type)
        return found
    }

    private val DSL_MARKER = ClassId.topLevel(FqName("kotlin.DslMarker"))

    /** A package's top-level classes and callables that [file] can use (not extensions, which are offered after a dot). */
    private fun offerPackage(resolved: KotlinAnalysis.Resolved, pkg: FqName, rank: Int, add: (Int, KotlinOffer) -> Unit) {
        val provider = resolved.session.symbolProvider
        val names = provider.symbolNamesProvider
        names.getTopLevelClassifierNamesInPackage(pkg)?.forEach { n ->
            provider.getClassLikeSymbolByClassId(ClassId(pkg, n))?.takeIf { usable(resolved.file, it, it.rawStatus.visibility) }?.let { offerClassifier(it, rank, add) }
        }
        names.getTopLevelCallableNamesInPackage(pkg)?.forEach { n ->
            for (symbol in provider.getTopLevelCallableSymbols(pkg, n)) {
                if (symbol.fir.receiverParameter == null && usable(resolved.file, symbol, symbol.rawStatus.visibility)) offerCallable(resolved, symbol, rank, add)
            }
        }
    }

    /**
     * Whether [file] can use a top-level declaration: a public one, the module's internal ones, its own private ones
     * (not a library's internal or package-private ones).
     */
    private fun usable(file: KtFile, symbol: FirBasedSymbol<*>, visibility: Visibility): Boolean = when {
        visibility == Visibilities.Public || visibility == Visibilities.Unknown -> true
        symbol.origin != FirDeclarationOrigin.Source -> false
        visibility == Visibilities.Internal -> true
        visibility == Visibilities.Private -> (symbol.source as? org.jetbrains.kotlin.KtPsiSourceElement)?.psi?.containingFile === file
        else -> false
    }

    private fun offerDeclaration(resolved: KotlinAnalysis.Resolved, declaration: KtDeclaration, rank: Int, add: (Int, KotlinOffer) -> Unit) {
        val name = (declaration as? KtNamedDeclaration)?.name ?: return
        when (declaration) {
            is KtNamedFunction -> if (declaration.receiverTypeReference == null) add(rank, functionOffer(name, declaration))
            is KtProperty -> if (declaration.receiverTypeReference == null) add(rank, KotlinOffer(name, KotlinSymbolKind.PROPERTY, typeText(resolved, declaration)))
            is KtClassOrObject -> add(rank, KotlinOffer(name, when {
                declaration is org.jetbrains.kotlin.psi.KtObjectDeclaration -> KotlinSymbolKind.OBJECT
                (declaration as? org.jetbrains.kotlin.psi.KtClass)?.isInterface() == true -> KotlinSymbolKind.INTERFACE
                (declaration as? org.jetbrains.kotlin.psi.KtClass)?.isEnum() == true -> KotlinSymbolKind.ENUM
                else -> KotlinSymbolKind.CLASS
            }, resolved.file.packageFqName.asString()))
            is KtTypeAlias -> add(rank, KotlinOffer(name, KotlinSymbolKind.TYPE_ALIAS, resolved.file.packageFqName.asString()))
            else -> {}
        }
    }

    private fun offerCallable(resolved: KotlinAnalysis.Resolved, symbol: FirCallableSymbol<*>, rank: Int, add: (Int, KotlinOffer) -> Unit, shown: String? = null) {
        when (symbol) {
            is FirNamedFunctionSymbol -> add(rank, offerOf(resolved, symbol, shown))
            is FirVariableSymbol<*> -> offerOfVariable(symbol, shown)?.let { add(rank, it) }
            else -> {}
        }
    }

    private fun offerClassifier(symbol: org.jetbrains.kotlin.fir.symbols.impl.FirClassifierSymbol<*>, rank: Int, add: (Int, KotlinOffer) -> Unit, shown: String? = null) {
        val classLike = symbol as? FirClassLikeSymbol<*> ?: return
        val name = shown ?: classLike.classId.shortClassName.asString()
        val kind = when (classLike) {
            is FirTypeAliasSymbol -> KotlinSymbolKind.TYPE_ALIAS
            is FirRegularClassSymbol -> when (classLike.classKind) {
                ClassKind.INTERFACE -> KotlinSymbolKind.INTERFACE
                ClassKind.OBJECT -> KotlinSymbolKind.OBJECT
                ClassKind.ENUM_CLASS -> KotlinSymbolKind.ENUM
                else -> KotlinSymbolKind.CLASS
            }
            else -> KotlinSymbolKind.CLASS
        }
        add(rank, KotlinOffer(name, kind, classLike.classId.packageFqName.asString()))
    }

    /** A function's offer: its name and parameters, put in with its parentheses, or a trailing lambda's braces. */
    private fun offerOf(resolved: KotlinAnalysis.Resolved, symbol: FirNamedFunctionSymbol, shown: String? = null): KotlinOffer {
        val name = shown ?: symbol.name.asString()
        val parameters = symbol.fir.valueParameters
        // A JDK method's names are its source's; another Java method's are its class file's (`p0`).
        val names = resolved.parameterNames(symbol)
        val signature = parameters.withIndex().joinToString(", ", "(", ")") { (i, p) -> "${names?.getOrNull(i) ?: p.name}: ${render(p.returnTypeRef)}" } + ": " + render(symbol.fir.returnTypeRef)
        val lambdaOnly = parameters.size == 1 && (parameters[0].returnTypeRef as? FirResolvedTypeRef)?.coneType?.let(::isFunctionType) == true
        return when {
            lambdaOnly -> KotlinOffer(name, KotlinSymbolKind.FUNCTION, signature, "$name {  }", name.length + 3)
            parameters.isEmpty() -> KotlinOffer(name, KotlinSymbolKind.FUNCTION, signature, "$name()")
            else -> KotlinOffer(name, KotlinSymbolKind.FUNCTION, signature, "$name()", name.length + 1)
        }
    }

    private fun functionOffer(name: String, function: KtNamedFunction): KotlinOffer {
        val parameters = function.valueParameters
        val signature = parameters.joinToString(", ", "(", ")") { it.text } + (function.typeReference?.let { ": ${it.text}" } ?: "")
        return if (parameters.isEmpty()) KotlinOffer(name, KotlinSymbolKind.FUNCTION, signature, "$name()") else KotlinOffer(name, KotlinSymbolKind.FUNCTION, signature, "$name()", name.length + 1)
    }

    private fun offerOfVariable(symbol: FirVariableSymbol<*>, shown: String? = null): KotlinOffer? {
        val kind = when (symbol) {
            is FirEnumEntrySymbol -> KotlinSymbolKind.ENUM_ENTRY
            is FirPropertySymbol, is FirFieldSymbol -> KotlinSymbolKind.PROPERTY
            else -> return null
        }
        return KotlinOffer(shown ?: symbol.name.asString(), kind, render(symbol.fir.returnTypeRef))
    }

    private fun isFunctionType(type: ConeKotlinType): Boolean =
        (type as? ConeClassLikeType)?.lookupTag?.classId?.asFqNameString()?.matches(Regex("""kotlin\.(coroutines\.)?(Suspend)?Function\d+""")) == true

    private fun render(typeRef: org.jetbrains.kotlin.fir.types.FirTypeRef): String =
        (typeRef as? FirResolvedTypeRef)?.coneType?.let { runCatching { it.renderReadable() }.getOrNull() } ?: ""

    /** A local or property's type as written, else as resolved. */
    private fun typeText(resolved: KotlinAnalysis.Resolved, property: KtProperty): String =
        property.typeReference?.text ?: property.initializer?.let { resolved.expressionTypes[it] }?.let { runCatching { it.renderReadable() }.getOrNull() } ?: ""

    private val ANY = ClassId.topLevel(FqName("kotlin.Any"))
}
