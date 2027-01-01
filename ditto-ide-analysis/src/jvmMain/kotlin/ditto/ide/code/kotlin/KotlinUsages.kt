@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiRecursiveElementWalkingVisitor
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirMemberDeclaration
import org.jetbrains.kotlin.fir.declarations.expectForActual
import org.jetbrains.kotlin.fir.declarations.getSingleMatchedExpectForActualOrNull
import org.jetbrains.kotlin.fir.declarations.processAllDeclarations
import org.jetbrains.kotlin.fir.containingClassLookupTag
import org.jetbrains.kotlin.fir.originalForSubstitutionOverride
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.moduleData
import org.jetbrains.kotlin.fir.resolve.ScopeSession
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.toClassSymbol
import org.jetbrains.kotlin.fir.resolve.lookupSuperTypes
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.descriptors.Modality
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtEnumEntry
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtObjectLiteralExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtLabelReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtOperationReferenceExpression
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.KtAnnotatedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtLabeledExpression
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtUnaryExpression
import org.jetbrains.kotlin.psi.KtVariableDeclaration
import org.jetbrains.kotlin.psi.psiUtil.getAssignmentByLHS
import org.jetbrains.kotlin.psi.psiUtil.getQualifiedExpressionForSelectorOrThis
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.types.expressions.OperatorConventions
import org.jetbrains.kotlin.fir.symbols.impl.FirEnumEntrySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFieldSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirSyntheticPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtValueArgumentName
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType
import org.jetbrains.kotlin.fir.declarations.FirResolvePhase
import org.jetbrains.kotlin.fir.scopes.ProcessorAction
import org.jetbrains.kotlin.fir.scopes.processOverriddenFunctions
import org.jetbrains.kotlin.fir.scopes.processOverriddenProperties
import org.jetbrains.kotlin.fir.scopes.unsubstitutedScope
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol

/**
 * A declaration's uses across a module, from one analysis of all of it ([KotlinAnalysis.analyseModule]), so a symbol
 * is one object in every file: the declaration's own name, and every name that refers to it (a class's through its
 * constructors too; a constructor's `val` parameter's as a parameter and as a property; a member's overrides; a
 * parameter's named arguments).
 */
object KotlinUsages {
    /**
     * A use: which file of the module ([file], in the analyses' order), from [start] to just before [end]; a
     * [convention]'s is an operator's sign, brackets or the like, not the name.
     */
    class Usage(val file: Int, val start: Int, val end: Int, val convention: Boolean = false)

    /**
     * The declarations the name at [offset] of the module's file [file] stands for: the one declared there, or the one it
     * refers to; empty where it is no such name or refers to nothing in the module's sources.
     */
    fun targets(module: List<KotlinAnalysis.Resolved?>, file: Int, offset: Int): Set<FirBasedSymbol<*>> =
        withExpectActual(module, withOverrides(module, symbolsAt(module, file, offset, ownOnly = true)))

    /**
     * What the name at [offset] stands for, original declarations only: with [ownOnly], those the module's sources
     * declare; else a library's too, and a lambda's implicit `it`.
     */
    internal fun symbolsAt(module: List<KotlinAnalysis.Resolved?>, file: Int, offset: Int, ownOnly: Boolean): Set<FirBasedSymbol<*>> {
        val resolved = module[file] ?: return emptySet()
        val leaf = resolved.file.findElementAt(offset) ?: return emptySet()
        val declared = generateSequence<PsiElement>(leaf) { it.parent }.take(3).filterIsInstance<KtNamedDeclaration>().firstOrNull { it.nameIdentifier === leaf }
        val symbols = if (declared != null) {
            resolved.declarations[declared].orEmpty()
        } else {
            val name = generateSequence<PsiElement>(leaf) { it.parent }.take(3).filterIsInstance<KtSimpleNameExpression>().firstOrNull() ?: return emptySet()
            listOfNotNull((name.parent as? KtValueArgumentName)?.let { namedParameter(resolved, it) } ?: symbolOf(resolved, name))
        }
        val out = LinkedHashSet<FirBasedSymbol<*>>()
        for (symbol in symbols) {
            val own = original(symbol)
            // Only what the module's sources declare can be renamed.
            val source = (own.source as? KtPsiSourceElement)?.psi
            if (source == null && ownOnly) continue
            out += own
            // A constructor's `val` parameter is the parameter and the property both.
            if (source != null) for (other in module) out += other?.declarations?.get(source).orEmpty()
            // An `actual` declaration (or a call resolved to it) stands for its `expect` declaration too.
            for (expected in expectOf(own)) {
                if (!ownOnly || (expected.source as? KtPsiSourceElement)?.psi != null) out += expected
            }
        }
        return out
    }

    /** The `expect` declarations matched to an `actual` [symbol], if any (top-level, class, typealias, or class member). */
    internal fun expectOf(symbol: FirBasedSymbol<*>): List<FirBasedSymbol<*>> {
        val out = ArrayList<FirBasedSymbol<*>>(2)
        fun add(candidate: FirBasedSymbol<*>?) {
            if (candidate == null) return
            val own = original(candidate)
            if (own !== symbol && own !in out) out += own
        }
        add(symbol.getSingleMatchedExpectForActualOrNull())
        symbol.expectForActual?.values?.forEach { list -> list.forEach(::add) }
        if (out.isEmpty() && symbol is FirCallableSymbol<*>) {
            val owner = symbol.containingClassLookupTag()?.toClassSymbol(symbol.moduleData.session)
            if (owner != null) {
                for (expectOwner in expectOf(owner)) {
                    if (expectOwner !is FirClassSymbol<*>) continue
                    expectOwner.processAllDeclarations(expectOwner.moduleData.session) { member ->
                        val match = when {
                            symbol is FirNamedFunctionSymbol && member is FirNamedFunctionSymbol ->
                                member.name == symbol.name && member.valueParameterSymbols.size == symbol.valueParameterSymbols.size
                            symbol is FirPropertySymbol && member is FirPropertySymbol ->
                                member.name == symbol.name
                            else -> false
                        }
                        if (match) add(member)
                    }
                }
            }
        }
        return out
    }

    private fun isExpectSymbol(symbol: FirBasedSymbol<*>): Boolean =
        (symbol.fir as? FirMemberDeclaration)?.status?.isExpect == true

    /** [targets] together with each `actual` declaration in [module] matched to an `expect` in [targets] and vice versa. */
    internal fun withExpectActual(module: List<KotlinAnalysis.Resolved?>, targets: Set<FirBasedSymbol<*>>): Set<FirBasedSymbol<*>> {
        if (targets.isEmpty()) return targets
        val out = LinkedHashSet(targets)
        for (target in targets) out += expectOf(target)
        val hasExpect = out.any { target ->
            isExpectSymbol(target) || ((target.source as? KtPsiSourceElement)?.psi?.let(::isInsideExpect) == true)
        }
        if (!hasExpect) return out
        for (resolved in module) {
            if (resolved == null) continue
            for (list in resolved.declarations.values) {
                for (decl in list) {
                    val own = original(decl)
                    if (own !in out && expectOf(own).any { it in out }) out += own
                }
            }
        }
        return out
    }

    private fun isInsideExpect(element: PsiElement): Boolean =
        generateSequence(element) { it.parent }
            .filterIsInstance<org.jetbrains.kotlin.psi.KtModifierListOwner>()
            .any { it.hasModifier(KtTokens.EXPECT_KEYWORD) }

    /**
     * Where one of [symbols] is declared, as [resolved] sees it: which of its other files ([KotlinAnalysis.Resolved.others];
     * -1 its own), and the offset of its name there. Null where none has a name of its own.
     */
    internal fun declarationOf(resolved: KotlinAnalysis.Resolved, symbols: Set<FirBasedSymbol<*>>): Pair<Int, Int>? = symbols.firstNotNullOfOrNull { symbol ->
        val name = ((symbol.source as? KtPsiSourceElement)?.psi as? KtNamedDeclaration)?.nameIdentifier ?: return@firstNotNullOfOrNull null
        resolved.others.indexOfFirst { it === name.containingFile } to name.textRange.startOffset
    }

    /** The parameter a named argument names, of the function its call calls. */
    internal fun namedParameter(resolved: KotlinAnalysis.Resolved, name: KtValueArgumentName): FirBasedSymbol<*>? {
        val call = name.getParentOfType<KtCallExpression>(true) ?: return null
        val function = resolved.calls[call]?.let(::original) as? FirFunctionSymbol<*> ?: return null
        return function.fir.valueParameters.firstOrNull { it.name == name.asName }?.symbol
    }

    /**
     * [targets] with the members of the module's classes that override one of them or that one of them overrides,
     * transitively, as IntelliJ renames a member together with its overrides.
     */
    private fun withOverrides(module: List<KotlinAnalysis.Resolved?>, targets: Set<FirBasedSymbol<*>>): Set<FirBasedSymbol<*>> {
        val targetNames = targets.filterIsInstance<FirCallableSymbol<*>>().mapTo(HashSet()) { it.name }
        if (targetNames.isEmpty()) return targets
        val members = module.filterNotNull().flatMap { it.declarations.values.flatten() }.filterIsInstance<FirCallableSymbol<*>>()
            .filter { it.callableId?.classId != null && (it is FirNamedFunctionSymbol || it is FirPropertySymbol) && it.name in targetNames }.distinct()
        val scopes = java.util.IdentityHashMap<FirSession, ScopeSession>()
        val overridden = members.associateWith { member -> overriddenOf(member, member.moduleData.session, scopes.getOrPut(member.moduleData.session, ::ScopeSession)) }
        val out = LinkedHashSet(targets)
        do {
            val before = out.size
            for ((member, bases) in overridden) {
                if (member in out || bases.any { it in out }) {
                    out += member
                    out += bases.filter { it in overridden }
                }
            }
        } while (out.size != before)
        return out
    }

    /** What [member] overrides, transitively, as their own declarations. */
    internal fun overriddenOf(resolved: KotlinAnalysis.Resolved, member: FirCallableSymbol<*>): List<FirBasedSymbol<*>> =
        overriddenOf(member, resolved.session, resolved.scopeSession)

    /**
     * What [member] overrides, as [session] sees it. A search through the code of several modules gives each member's own
     * session and [scopes] of the search's: a session and its scopes keep the classes they were asked of, and so the
     * modules those are in, as long as they are kept.
     */
    @OptIn(org.jetbrains.kotlin.fir.scopes.ScopeFunctionRequiresPrewarm::class)
    private fun overriddenOf(member: FirCallableSymbol<*>, session: FirSession, scopes: ScopeSession): List<FirBasedSymbol<*>> {
        val owner = member.containingClassLookupTag()?.toClassSymbol(session) ?: return emptyList()
        val scope = owner.unsubstitutedScope(session, scopes, false, FirResolvePhase.STATUS)
        val out = ArrayList<FirBasedSymbol<*>>()
        when (member) {
            // The scope is asked for the name first, which readies what it overrides.
            is FirNamedFunctionSymbol -> {
                scope.processFunctionsByName(member.name) {}
                scope.processOverriddenFunctions(member) { out += original(it); ProcessorAction.NEXT }
            }
            is FirPropertySymbol -> {
                scope.processPropertiesByName(member.name) {}
                scope.processOverriddenProperties(member) { out += original(it); ProcessorAction.NEXT }
            }
            else -> {}
        }
        return out
    }

    /**
     * The implementations in [module] of what the name at [offset] of its file [file] stands for, as IntelliJ's Go to
     * Implementation lists them: of a class or interface (the module's or a library's), the classes that extend it,
     * however far down, interfaces left out; of a member, those that override it and are not abstract. Each by its
     * declaration's own name. Empty where it is none of those, or nothing implements it.
     */
    fun implementations(module: List<KotlinAnalysis.Resolved>, file: Int, offset: Int): List<Usage> {
        if (module.isEmpty()) return emptyList()
        val targets = symbolsAt(module, file, offset, ownOnly = false)
        val classes = targets.filterIsInstance<FirClassSymbol<*>>().map { it.classId }.toSet()
        val members = targets.filterIsInstance<FirCallableSymbol<*>>().filter { it is FirNamedFunctionSymbol || it is FirPropertySymbol }
        if (classes.isEmpty() && members.isEmpty()) return emptyList()
        val memberNames = members.mapTo(HashSet()) { it.name }
        val found = LinkedHashSet<FirBasedSymbol<*>>()
        val scopes = java.util.IdentityHashMap<FirSession, ScopeSession>()
        for (symbol in module.flatMap { it.declarations.values.flatten() }.distinct()) {
            when {
                symbol is FirClassSymbol<*> && classes.isNotEmpty() && symbol.classKind != ClassKind.INTERFACE && symbol.classId !in classes ->
                    if (lookupSuperTypes(symbol, lookupInterfaces = true, deep = true, useSiteSession = symbol.moduleData.session).any { it.lookupTag.classId in classes }) found += symbol
                symbol is FirCallableSymbol<*> && members.isNotEmpty() && symbol.name in memberNames && symbol !in members && symbol.callableId?.classId != null &&
                    (symbol is FirNamedFunctionSymbol || symbol is FirPropertySymbol) && symbol.rawStatus.modality != Modality.ABSTRACT ->
                    if (overriddenOf(symbol, symbol.moduleData.session, scopes.getOrPut(symbol.moduleData.session, ::ScopeSession)).any { base -> base in members || members.any { it.callableId == (base as? FirCallableSymbol<*>)?.callableId } }) found += symbol
            }
        }
        return declared(module, found)
    }

    /** The own names of [targets]' declarations in [module]'s files: those of [usages] that are not uses. */
    fun declared(module: List<KotlinAnalysis.Resolved?>, targets: Set<FirBasedSymbol<*>>): List<Usage> {
        val all = withExpectActual(module, targets)
        val out = ArrayList<Usage>()
        val seen = HashSet<Pair<Int, Int>>()
        for (symbol in all) {
            val name = ((symbol.source as? KtPsiSourceElement)?.psi as? KtNamedDeclaration)?.nameIdentifier ?: continue
            val file = module.indexOfFirst { it?.file === name.containingFile }
            if (file >= 0 && seen.add(file to name.textRange.startOffset)) {
                out += Usage(file, name.textRange.startOffset, name.textRange.endOffset)
            }
        }
        return out
    }

    /**
     * Every use of [targets] in [module]'s files (null: one that uses none of them), the declarations' own names included, in order; with [conventions],
     * the operators' uses by their conventions too, as Find Usages lists them (a rename leaves them as they are).
     */
    fun usages(module: List<KotlinAnalysis.Resolved?>, targets: Set<FirBasedSymbol<*>>, conventions: Boolean = false): List<Usage> {
        val all = withExpectActual(module, targets)
        fun matches(symbol: FirBasedSymbol<*>): Boolean = symbol in all || expectOf(symbol).any { it in all }
        val out = ArrayList<Usage>()
        for ((index, resolved) in module.withIndex()) {
            if (resolved == null) continue
            val found = sortedSetOf<Pair<Int, Int>>(compareBy({ it.first }, { it.second }))
            resolved.file.accept(object : PsiRecursiveElementWalkingVisitor() {
                override fun visitElement(element: PsiElement) {
                    if (element is KtNamedDeclaration) {
                        val name = element.nameIdentifier
                        if (name != null && resolved.declarations[element].orEmpty().any { matches(original(it)) }) found += name.textRange.startOffset to name.textRange.endOffset
                    }
                    // A named argument names its function's parameter.
                    if (element is KtValueArgumentName && namedParameter(resolved, element)?.let(::matches) == true) {
                        found += element.referenceExpression.textRange.let { it.startOffset to it.endOffset }
                    }
                    if (named(element)) {
                        element as KtSimpleNameExpression
                        val symbol = symbolOf(resolved, element)
                        if (symbol != null && matches(symbol)) {
                            val name = element.getReferencedNameElement()
                            found += name.textRange.startOffset to name.textRange.endOffset
                        }
                    }
                    super.visitElement(element)
                }
            })
            // Operators used by their conventions, where the use is written.
            val signs = HashSet<Pair<Int, Int>>()
            if (conventions) for ((use, symbols) in resolved.operatorUses) if (symbols.any { matches(original(it)) }) {
                val at = use.textRange.startOffset to use.textRange.endOffset
                if (at !in found) signs += at
                found += at
            }
            for ((start, end) in found) out += Usage(index, start, end, convention = (start to end) in signs)
        }
        return out
    }

    /**
     * The declarations of [file] that IntelliJ shows its "N usages" above (classes and objects, functions and properties,
     * none local, no companion, enum entry or anonymous object's member), in order.
     */
    fun counted(file: KtFile): List<KtNamedDeclaration> {
        val out = ArrayList<KtNamedDeclaration>()
        file.accept(object : PsiRecursiveElementWalkingVisitor() {
            override fun visitElement(element: PsiElement) {
                // A local declaration's uses are all in sight, and so are those of what a function's body holds.
                if (element is KtBlockExpression || element is KtFunctionLiteral || element is KtObjectLiteralExpression) return
                if (element is KtNamedDeclaration && element.nameIdentifier != null && isCounted(element)) out += element
                super.visitElement(element)
            }
        })
        return out
    }

    private val DECLARED = org.jetbrains.kotlin.com.intellij.openapi.util.Key.create<String>("ditto.ide.declared")

    /**
     * [file]'s text without the bodies in braces of its functions, accessors, constructors and initializers: all of it that
     * other files' code is resolved by. A body with a contract, which callers are resolved by, is left in.
     */
    fun declaredText(file: KtFile): String = file.getUserData(DECLARED) ?: run {
        val text = file.text
        val out = StringBuilder()
        var at = 0
        fun of(element: PsiElement) {
            var child = element.firstChild
            while (child != null) {
                if (child is KtBlockExpression && (element is org.jetbrains.kotlin.psi.KtDeclarationWithBody && element !is KtFunctionLiteral || element is org.jetbrains.kotlin.psi.KtAnonymousInitializer) && !child.textContains("contract")) {
                    out.append(text, at, child.textRange.startOffset).append("{}")
                    at = child.textRange.endOffset
                } else of(child)
                child = child.nextSibling
            }
        }
        of(file)
        out.append(text, at, text.length).toString().also { file.putUserData(DECLARED, it) }
    }

    private fun PsiElement.textContains(word: String): Boolean = word in text

    private fun isCounted(declaration: KtNamedDeclaration): Boolean = when (declaration) {
        is KtEnumEntry -> false
        is KtObjectDeclaration -> !declaration.isCompanion() && !declaration.isObjectLiteral()
        is KtClass -> !declaration.isLocal
        is KtNamedFunction -> !declaration.isLocal
        is KtProperty -> !declaration.isLocal
        else -> false
    }

    /**
     * What another file that uses one of [counted]'s declarations in [file] mentions: null where none can be used outside
     * it (they are private, or in a private class). Of those [of] says alone, by their place among them.
     */
    internal fun countedMentions(file: KtFile, of: (Int) -> Boolean = { true }): KotlinMentions? {
        val seen = counted(file).filterIndexed { i, declaration -> of(i) && isSeenOutside(declaration) }
        if (seen.isEmpty()) return null
        return KotlinMentions.of(seen, seen.filterTo(HashSet(), ::isOperator))
    }

    /** Whether code outside its file can use [declaration]: it is not private, nor in a private class. */
    internal fun isSeenOutside(declaration: KtNamedDeclaration): Boolean = !isWithin(declaration, KtTokens.PRIVATE_KEYWORD)

    /** Whether [declaration] is declared with [visibility], or is in a class that is; a property a constructor declares has its own, not the constructor's. */
    internal fun isWithin(declaration: KtNamedDeclaration, visibility: org.jetbrains.kotlin.lexer.KtModifierKeywordToken): Boolean =
        generateSequence<PsiElement>(declaration) { it.parent }.filterIsInstance<KtNamedDeclaration>()
            .any { (it === declaration || it !is org.jetbrains.kotlin.psi.KtConstructor<*>) && it.hasModifier(visibility) }

    /**
     * What code that uses one of [targets] mentions; with [overrides], or a member overriding or overridden by one of them,
     * which a value of any class of theirs gives. Null where one has no name of its own to look for.
     */
    internal fun mentionsOf(targets: Set<FirBasedSymbol<*>>, overrides: Boolean): KotlinMentions? {
        val declarations = targets.map { symbol ->
            generateSequence((symbol.source as? KtPsiSourceElement)?.psi) { it.parent }.filterIsInstance<KtNamedDeclaration>().firstOrNull()?.takeIf { it.name != null } ?: return null
        }
        return KotlinMentions.of(declarations, declarations.filterTo(HashSet(), ::isOperator), anyOwner = overrides)
    }

    /** What code that uses [declaration] mentions, or one of its overrides. */
    internal fun mentionsOf(declaration: KtNamedDeclaration): KotlinMentions = KotlinMentions.of(listOf(declaration), setOf(declaration).filterTo(HashSet(), ::isOperator), anyOwner = true)

    // An override may be an operator too, as what it overrides is.
    private fun isOperator(declaration: KtNamedDeclaration): Boolean = declaration is KtNamedFunction && KotlinMentions.isConvention(declaration.name.orEmpty()) &&
        (declaration.hasModifier(KtTokens.OPERATOR_KEYWORD) || declaration.hasModifier(KtTokens.OVERRIDE_KEYWORD))

    /**
     * Each of [counted]'s declarations in the module's file [file], with its uses across [module]: one walk over every
     * file there (null: one that uses none of them), each name resolved once and counted for the declaration it refers
     * to, however many there are. Only the uses in the files [uses] says (by their index).
     */
    fun counts(module: List<KotlinAnalysis.Resolved?>, file: Int, uses: (Int) -> Boolean = { true }): List<KotlinUsageCount> {
        val resolved = checkNotNull(module[file])
        val declarations = counted(resolved.file)
        val slots = HashMap<FirBasedSymbol<*>, Int>()
        val expectSlots = HashMap<FirBasedSymbol<*>, Int>()
        for ((index, declaration) in declarations.withIndex()) {
            val expects = isInsideExpect(declaration)
            for (symbol in resolved.declarations[declaration].orEmpty()) {
                val own = original(symbol)
                slots.putIfAbsent(own, index)
                if (expects) expectSlots.putIfAbsent(own, index)
            }
        }
        fun slotOf(symbol: FirBasedSymbol<*>): Int? {
            slots[symbol]?.let { return it }
            if (expectSlots.isEmpty()) return null
            for (expected in expectOf(symbol)) {
                expectSlots[expected]?.let { found ->
                    slots[symbol] = found
                    return found
                }
            }
            return null
        }
        val counts = IntArray(declarations.size)
        if (slots.isNotEmpty()) for ((i, other) in module.withIndex()) if (other != null && uses(i)) other.file.accept(object : PsiRecursiveElementWalkingVisitor() {
            override fun visitElement(element: PsiElement) {
                if (named(element)) symbolOf(other, element as KtSimpleNameExpression)?.let { symbol -> slotOf(symbol)?.let { counts[it]++ } }
                super.visitElement(element)
            }
        }).also {
            // Operators used by their conventions: once each where a use calls several (`a[i] += 1`, `for`).
            for (uses in other.operatorUses.values) for (symbol in uses.mapTo(HashSet()) { original(it) }) slotOf(symbol)?.let { counts[it]++ }
        }
        return declarations.mapIndexed { index, declaration ->
            // After its documentation and the comments before it, where its annotations or keywords begin.
            val start = generateSequence(declaration.firstChild) { it.nextSibling }
                .firstOrNull { it !is org.jetbrains.kotlin.com.intellij.psi.PsiComment && it !is org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace }
                ?.textRange?.startOffset ?: declaration.textRange.startOffset
            KotlinUsageCount(start, declaration.nameIdentifier!!.textRange.startOffset, counts[index])
        }
    }

    /**
     * Whether [element] is a name that refers to a declaration by its name: not a label, nor a named argument's (its
     * parameter's, counted apart), nor an operator's sign (counted by its convention, [KotlinAnalysis.Resolved.operatorUses]),
     * but an infix call's name (`a plus b`); nor an enum entry's call of its enum (`LEFT(1)`), which names it nowhere; nor
     * `this`, whose class it is.
     */
    private fun named(element: PsiElement): Boolean = element is KtSimpleNameExpression && element !is KtLabelReferenceExpression &&
        element !is org.jetbrains.kotlin.psi.KtEnumEntrySuperclassReferenceExpression &&
        element.parent !is KtValueArgumentName && element.parent !is org.jetbrains.kotlin.psi.KtInstanceExpressionWithLabel &&
        (element !is KtOperationReferenceExpression || element.getReferencedNameElementType() == KtTokens.IDENTIFIER)

    /**
     * Every use in [module]'s Kotlin files of the Java declaration ([packageName], [className], [member], [arity]:
     * parameter count for a method or constructor, -1 otherwise), resolved through K2 FIR: type references, constructor
     * calls, method calls (including overrides and JavaBean synthetic property accesses), fields, enum constants and imports.
     */
    fun javaUsages(
        module: List<KotlinAnalysis.Resolved?>, packageName: String, className: String, member: String?, arity: Int,
    ): List<Usage> {
        fun classMatches(classId: ClassId?): Boolean =
            classId != null && classId.packageFqName.asString() == packageName && classId.relativeClassName.asString() == className

        fun ownerMatches(resolved: KotlinAnalysis.Resolved, symbol: FirCallableSymbol<*>): Boolean {
            if (classMatches(symbol.containingClassLookupTag()?.classId)) return true
            return overriddenOf(resolved, symbol).any { base ->
                (base as? FirCallableSymbol<*>)?.containingClassLookupTag()?.classId?.let(::classMatches) == true
            }
        }

        fun matches(resolved: KotlinAnalysis.Resolved, raw: FirBasedSymbol<*>): Boolean {
            val own = original(raw)
            return when {
                member == null ->
                    (own is FirClassSymbol<*> && classMatches(own.classId)) ||
                        (own is FirConstructorSymbol && classMatches(own.containingClassLookupTag()?.classId))
                member == "<init>" ->
                    own is FirConstructorSymbol && classMatches(own.containingClassLookupTag()?.classId) &&
                        (arity < 0 || own.valueParameterSymbols.size == arity)
                else -> when (own) {
                    is FirNamedFunctionSymbol ->
                        own.name.asString() == member && (arity < 0 || own.valueParameterSymbols.size == arity) && ownerMatches(resolved, own)
                    is FirSyntheticPropertySymbol -> {
                        val getter = own.getterSymbol?.delegateFunctionSymbol?.let { original(it) as? FirNamedFunctionSymbol }
                        val setter = own.setterSymbol?.delegateFunctionSymbol?.let { original(it) as? FirNamedFunctionSymbol }
                        (getter != null && getter.name.asString() == member && (arity < 0 || arity == 0) && ownerMatches(resolved, getter)) ||
                            (setter != null && setter.name.asString() == member && (arity < 0 || arity == 1) && ownerMatches(resolved, setter))
                    }
                    is FirFieldSymbol, is FirEnumEntrySymbol, is FirPropertySymbol ->
                        arity < 0 && own.name.asString() == member && ownerMatches(resolved, own)
                    else -> false
                }
            }
        }

        val targetFqName = buildString {
            if (packageName.isNotEmpty()) append(packageName).append('.')
            append(className)
            if (member != null && member != "<init>") append('.').append(member)
        }

        val out = ArrayList<Usage>()
        for ((index, resolved) in module.withIndex()) {
            if (resolved == null) continue
            val found = sortedSetOf<Pair<Int, Int>>(compareBy({ it.first }, { it.second }))
            resolved.file.accept(object : PsiRecursiveElementWalkingVisitor() {
                override fun visitElement(element: PsiElement) {
                    if (element is KtImportDirective && !element.isAllUnder) {
                        if (element.importedFqName?.asString() == targetFqName) {
                            val ref = element.importedReference
                            val selector = (ref as? org.jetbrains.kotlin.psi.KtDotQualifiedExpression)?.selectorExpression ?: ref
                            if (selector is KtSimpleNameExpression) {
                                val name = selector.getReferencedNameElement()
                                found += name.textRange.startOffset to name.textRange.endOffset
                            }
                        }
                    }
                    if (element is KtNamedDeclaration && member != null && member != "<init>") {
                        val name = element.nameIdentifier
                        if (name != null && resolved.declarations[element].orEmpty().any { decl ->
                            val own = original(decl)
                            own is FirCallableSymbol<*> && own.name.asString() == member &&
                                (arity < 0 || (own as? FirNamedFunctionSymbol)?.valueParameterSymbols?.size == arity) &&
                                overriddenOf(resolved, own).any { base -> (base as? FirCallableSymbol<*>)?.containingClassLookupTag()?.classId?.let(::classMatches) == true }
                        }) {
                            found += name.textRange.startOffset to name.textRange.endOffset
                        }
                    }
                    if (named(element)) {
                        element as KtSimpleNameExpression
                        val raw = rawSymbolOf(resolved, element)
                        if (raw != null && matches(resolved, raw)) {
                            val name = element.getReferencedNameElement()
                            found += name.textRange.startOffset to name.textRange.endOffset
                        }
                    }
                    super.visitElement(element)
                }
            })
            for ((start, end) in found) out += Usage(index, start, end)
        }
        return out
    }

    /** What [name] refers to, as its original declaration; constructors are kept as constructors. */
    private fun rawSymbolOf(resolved: KotlinAnalysis.Resolved, name: KtSimpleNameExpression): FirBasedSymbol<*>? {
        val call = name.parent as? KtCallExpression
        val symbol = resolved.references[name]
            ?: call?.takeIf { it.calleeExpression === name && it !in resolved.implicitInvokes }?.let { resolved.calls[it] }
            ?: KotlinColours.classifierAt(resolved, name)
            ?: return null
        return original(symbol)
    }

    /** What [name] refers to, as its original declaration; a constructor as the class it makes. */
    internal fun symbolOf(resolved: KotlinAnalysis.Resolved, name: KtSimpleNameExpression): FirBasedSymbol<*>? {
        val own = rawSymbolOf(resolved, name) ?: return null
        if (own is FirConstructorSymbol) {
            val classId = own.containingClassLookupTag()?.classId ?: return own
            return resolved.session.symbolProvider.getClassLikeSymbolByClassId(classId) as? FirClassSymbol<*> ?: own
        }
        return own
    }

    /** [symbol]'s own declaration, through the copies the compiler makes of inherited and substituted members. */
    internal fun original(symbol: FirBasedSymbol<*>): FirBasedSymbol<*> {
        var s = symbol
        while (true) {
            val fir = (s as? FirCallableSymbol<*>)?.fir ?: return s
            if (fir.origin !is FirDeclarationOrigin.SubstitutionOverride) return s
            s = fir.originalForSubstitutionOverride?.symbol ?: return s
        }
    }
}
