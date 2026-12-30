@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import ditto.ide.gradle.GradleModel
import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.com.intellij.openapi.util.TextRange
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.toClassLikeSymbol
import org.jetbrains.kotlin.fir.resolve.toTypeParameterSymbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirTypeAliasSymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.fir.types.ConeErrorType
import org.jetbrains.kotlin.fir.types.ConeFlexibleType
import org.jetbrains.kotlin.fir.types.ConeDefinitelyNotNullType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.ConeKotlinTypeProjection
import org.jetbrains.kotlin.fir.types.ConeTypeParameterType
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.isNothingOrNullableNothing
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtBinaryExpressionWithTypeRHS
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtCallableReferenceExpression
import org.jetbrains.kotlin.psi.KtClassInitializer
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtConstantExpression
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtDeclarationWithBody
import org.jetbrains.kotlin.psi.KtDestructuringDeclaration
import org.jetbrains.kotlin.psi.KtDestructuringDeclarationEntry
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtForExpression
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtIsExpression
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtParameterList
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtPropertyAccessor
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.KtUserType
import org.jetbrains.kotlin.psi.KtWhenConditionIsPattern

/**
 * Leaves out of an analysis the problems that come of what is not known of its file's build ([GradleModel.Unread]): a name
 * that a library not found may declare, and what the compiler says of code because it doesn't know such a name. What stays
 * is wrong whatever the libraries are. In doubt a problem is left out.
 */
object KotlinUnread {
    /** The names Java's `java.lang` and Kotlin's standard library for the JVM declare that need no import, where the analysis runs without them. */
    @Volatile
    var javaNames: Set<String> = emptySet()

    internal fun leaveOut(resolved: KotlinAnalysis.Resolved, unread: GradleModel.Unread) {
        if (resolved.diagnostics.isEmpty()) return
        // Found out with every problem known: a name not resolved may use any import.
        resolved.unusedImports
        // Of a script, and of a file that no source set holds, nothing is known but whether it parses.
        if (resolved.file.name.endsWith(".kts") || unread === GradleModel.Unread.ALL) {
            resolved.diagnostics.removeIf { it.name != "SYNTAX" }
            return
        }
        // Of a file for which everything is had, all is said but what takes the other platforms.
        if (!unread.libraries && !unread.java && !unread.foreign && !unread.generated && !unread.generatedElsewhere && unread.names.none { it in resolved.file.text }) {
            resolved.diagnostics.removeIf { it.name in ANYWHERE }
            return
        }
        val left = Left(resolved, unread)
        resolved.diagnostics.removeIf(left::isUnsure)
    }

    private class Left(private val resolved: KotlinAnalysis.Resolved, private val unread: GradleModel.Unread) {
        private val file: KtFile = resolved.file
        private val session = resolved.session
        private val provider = session.symbolProvider

        /** The names imports of what is not known give, and whether a whole package or class not known is imported. */
        private val imported = HashSet<String>()
        private var anything = unread.generated
        private val unknownImports = HashSet<KtImportDirective>()

        /** The names the file declares anywhere. */
        private val declared: Set<String> = PsiTreeUtil.collectElementsOfType(file, KtNamedDeclaration::class.java).mapNotNullTo(HashSet()) { it.name }

        /** Where the names stand that something not known may declare. */
        private val unknown = ArrayList<TextRange>()
        private val open = HashMap<ClassId, Boolean>()

        /** The packages of the code it is analysed with: any other is a library's. */
        private val own: Set<FqName> = resolved.others.mapTo(hashSetOf(file.packageFqName)) { it.packageFqName }
        private val said = HashMap<FirCallableSymbol<*>, Boolean>()
        private val origins = HashMap<PsiElement, Boolean>()

        init {
            for (directive in file.importDirectives) {
                val name = directive.importedFqName ?: continue
                if (!isUnknown(name, directive.isAllUnder)) continue
                unknownImports += directive
                if (directive.isAllUnder) anything = true else imported += directive.aliasName ?: name.shortName().asString()
            }
            val unresolved = resolved.diagnostics.filter { it.name.startsWith("UNRESOLVED") }.flatMap { problem -> problem.ranges.map { it to problem.message } }.toMutableList()
            // One not known may be what another comes of.
            do {
                origins.clear()
                val found = unresolved.filter { (range, message) -> isUnknownName(range, message) }
                found.mapTo(unknown) { it.first }
                unresolved -= found.toSet()
            } while (found.isNotEmpty() && unresolved.isNotEmpty())
        }

        fun isUnsure(problem: KotlinAnalysis.Diagnostic): Boolean {
            if (problem.name == "SYNTAX" || problem.name == KotlinAnalysis.FAILED) return false
            if (problem.name in ELSEWHERE && unread.foreign || problem.name in ANYWHERE || UNKNOWN_IN_WORDS.any(problem.message::contains)) return true
            return problem.ranges.any { range ->
                if (range in unknown) return@any true
                val name = nameAt(range)
                when {
                    name == null -> isOfUnknown(range, problem)
                    // Another declaration of the name than the one imported.
                    name.getReferencedName() in imported -> true
                    // A name found nowhere is wrong, whatever it is given.
                    problem.name == "UNRESOLVED_REFERENCE" || problem.name == "UNRESOLVED_IMPORT" -> false
                    else -> isOfUnknown(range, problem)
                }
            }
        }

        /** Whether [name], as imported, is of a package or a class that is not known. */
        private fun isUnknown(name: FqName, all: Boolean): Boolean {
            if (!all && isDeclared(name)) return isUnknownAlias(name)
            if (all && isClass(name)) return false
            var of = if (all) name else name.parent()
            while (!of.isRoot && isClass(of).not() && of.shortName().asString().first().isUpperCase()) of = of.parent()
            if (isClass(of)) return isOpen(ClassId.topLevel(of))
            if (of.isRoot || !provider.hasPackage(of)) return true
            return !all && mayBeGiven(name.shortName().asString()) || if (isPlatforms(of)) unread.foreign else unread.generatedElsewhere || of !in own && isLibraryOpen
        }

        private fun isClass(name: FqName) = !name.isRoot && provider.getClassLikeSymbolByClassId(ClassId.topLevel(name)) != null
        private fun isDeclared(name: FqName) = isClass(name) || provider.getTopLevelCallableSymbols(name.parent(), name.shortName()).isNotEmpty()

        /** Whether [name] may be declared, wherever it stands, by what is not read. */
        private fun mayBeGiven(name: String) = unread.generated || name in unread.names

        private fun isUnknownName(range: TextRange, message: String): Boolean {
            val at = file.findElementAt(range.startOffset) ?: return true
            PsiTreeUtil.getParentOfType(at, KtImportDirective::class.java)?.let { return it in unknownImports }
            val name = nameAt(range) ?: return true
            // Said of a call, of a name its type is written with where it is declared.
            if (message.substringAfter('\'').substringBefore('\'') != name.getReferencedName()) return true
            val text = name.getReferencedName()
            // One declared, for a receiver that is not known or as a value that is not.
            if (text in declared || seen(text).any { isExtension(it) || isUnknownAlias(it) } || unread.foreign && !unread.java && (text in NATIVE || text in WEB)) return true
            if (text in imported || anything || mayBeGiven(text) || unread.java && text in javaNames) return true
            (name.parent as? KtUserType)?.let { type -> return type.qualifier?.let { isUnknownIn(it.textRange) || it.referencedName?.first()?.isLowerCase() == true } ?: (isQualifier(type) || isInUnknownClass(type)) }
            val call = (name.parent as? KtCallExpression)?.takeIf { it.calleeExpression === name } ?: name
            val receiver = (call.parent as? KtQualifiedExpression)?.takeIf { it.selectorExpression === call }?.receiverExpression
                ?: (call.parent as? KtCallableReferenceExpression)?.takeIf { it.callableReference === call }?.receiverExpression
            if (receiver != null) return isPackage(receiver) || isUnknownIn(receiver.textRange) || unread.java && isOfKotlin(receiver) || (resolved.expressionTypes[receiver]?.let { isOpen(it) || it.isNothingOrNullableNothing } ?: true) || comesOfUnknown(receiver) || inUnknownScope(name) || isCast(name, receiver)
            // An infix function's.
            (name.parent as? KtBinaryExpression)?.takeIf { it.operationReference === name }?.let { infix ->
                return listOfNotNull(infix.left, infix.right).any { side -> resolved.expressionTypes[side]?.let(::isOpen) ?: true || comesOfUnknown(side) }
            }
            return isQualifier(call) || inUnknownScope(name)
        }

        /** What [name] may stand for, by an import or in the file's own package. */
        private fun seen(name: String): List<FqName> = if (!Name.isValidIdentifier(name)) emptyList() else Name.identifier(name).let { called ->
            (file.importDirectives.mapNotNull { if (it.isAllUnder) it.importedFqName?.child(called) else it.importedFqName?.takeIf { _ -> it.aliasName == name || it.aliasName == null && it.importedName == called } } + file.packageFqName.child(called))
                .filter { !it.isRoot }
        }

        private fun isExtension(name: FqName) = provider.getTopLevelCallableSymbols(name.parent(), name.shortName()).any { it.resolvedReceiverType != null }

        /** Whether [name] is another name of a class that is not known, by which it can't be used either. */
        private fun isUnknownAlias(name: FqName) = provider.getClassLikeSymbolByClassId(ClassId.topLevel(name)).let { it is FirTypeAliasSymbol && isOpen(it) }

        /** The name written at [range]; null where another thing is said of (an operator, a lambda). */
        private fun nameAt(range: TextRange): KtSimpleNameExpression? {
            val at = file.findElementAt(range.startOffset) ?: return null
            return PsiTreeUtil.getParentOfType(at, KtSimpleNameExpression::class.java, false)?.takeIf { it.textRange.startOffset == at.textRange.startOffset && it.getReferencedNameElementType() == KtTokens.IDENTIFIER }
        }

        /** Whether [name] begins a name written in full, of a package that is not known (`java.io.File`). */
        private fun isQualifier(name: PsiElement): Boolean {
            var whole = name
            while (whole.parent.let { it is KtQualifiedExpression && it.receiverExpression === whole || it is KtUserType && it.qualifier === whole }) whole = whole.parent
            if (whole === name) return false
            val parts = whole.text.substringBefore('(').split('.').map { it.trim() }
            val type = parts.indexOfFirst { it.firstOrNull()?.isUpperCase() == true }
            return type > 0 || type < 0 && parts.size > 2
        }

        /**
         * Whether the code [name] is in looks for a type that is not known, which a value there may be known to be, or gives
         * [receiver] to a call that is not known, which may promise that it is of another type (`assertTrue(x is T)`).
         */
        private fun isCast(name: PsiElement, receiver: KtExpression): Boolean {
            val whole = PsiTreeUtil.getParentOfType(name, KtDeclarationWithBody::class.java) ?: return false
            return PsiTreeUtil.collectElements(whole) { of ->
                val type = when (of) {
                    is KtIsExpression -> of.typeReference
                    is KtWhenConditionIsPattern -> of.typeReference
                    is KtBinaryExpressionWithTypeRHS -> of.right
                    else -> null
                }
                type != null && (isUnknownIn(type.textRange) || resolved.types[type]?.let(::isOpen) == true) ||
                    of is KtCallExpression && of.calleeExpression?.let { isUnknownIn(it.textRange) } == true && of.valueArguments.any { given -> PsiTreeUtil.collectElements(given) { it is KtExpression && it.text == receiver.text }.isNotEmpty() }
            }.isNotEmpty()
        }

        /**
         * Whether [receiver] is written as a package is, and begins with no value: one of the project's or Kotlin's, which a
         * library may add to, or a library's own, of which the compiler takes the last name for a value's where it finds one.
         */
        private fun isPackage(receiver: KtExpression): Boolean = receiver.text.split('.').all { part -> part.isNotEmpty() && part.all { it.isLetterOrDigit() || it == '_' } && part.first().isLowerCase() } &&
            PsiTreeUtil.collectElementsOfType(receiver, KtSimpleNameExpression::class.java).minBy { it.textRange.startOffset } !in resolved.references

        /** Whether [receiver] names a class of Kotlin's that is Java's own where it runs on Java, with what is static there (`Comparator.comparing`). */
        private fun isOfKotlin(receiver: KtExpression): Boolean =
            (resolved.references[(receiver as? KtQualifiedExpression)?.selectorExpression ?: receiver] as? FirClassLikeSymbol<*>)?.classId?.packageFqName?.asString()?.startsWith("kotlin") == true

        private fun isInUnknownClass(at: PsiElement): Boolean =
            generateSequence(at) { it.parent }.any { it is KtClassOrObject && resolved.declarations[it].orEmpty().any { symbol -> symbol is FirClassSymbol<*> && isOpen(symbol) } }

        /** Whether [name] may be a member of a class or a receiver whose declarations are not all known. */
        private fun inUnknownScope(name: PsiElement): Boolean {
            // Classes and objects are seldom members of what gives a lambda its scope: one not found is wrong.
            if (name.text.first().isUpperCase() && !(unread.foreign && !unread.java)) return isInUnknownClass(name)
            var at: PsiElement? = name
            while (at != null && at !is KtFile) {
                val scope = at
                at = at.parent
                when (scope) {
                    is KtClassOrObject -> if (isInUnknownClass(scope)) return true
                    is KtCallableDeclaration -> if (scope.receiverTypeReference?.let { type -> resolved.types[type]?.let(::isOpen) ?: true } == true) return true
                    is KtLambdaExpression -> {
                        val call = PsiTreeUtil.getParentOfType(scope, KtCallExpression::class.java)
                        if (call != null && call.valueArguments.any { PsiTreeUtil.isAncestor(it, scope, true) }) {
                            if ((resolved.calls[call] ?: return true).let { it is FirCallableSymbol<*> && saysUnknown(it) } || resolved.expressionTypes[scope]?.let(::hasUnknown) == true) return true
                        }
                    }
                }
            }
            return false
        }

        /** Whether the members of [type] are not all known. */
        private fun isOpen(type: ConeKotlinType): Boolean = when (type) {
            is ConeErrorType -> true
            is ConeFlexibleType -> true
            is ConeDefinitelyNotNullType -> isOpen(type.original)
            is ConeTypeParameterType -> type.toTypeParameterSymbol(session)?.resolvedBounds.orEmpty().any { isOpen(it.coneType) }
            is ConeClassLikeType -> type.classId?.let { if (it.isLocal) type.toClassLikeSymbol(session)?.let(::isOpen) else isOpen(it) } ?: false
            else -> false
        }

        private fun isOpen(id: ClassId): Boolean = open[id] ?: run {
            // Until it is known, for one that leads back to itself.
            open[id] = false
            (provider.getClassLikeSymbolByClassId(id)?.let(::isOpen) ?: false).also { open[id] = it }
        }

        private fun isOpen(symbol: FirClassLikeSymbol<*>): Boolean = when (symbol) {
            is FirClassSymbol<*> -> isOfLibrary(symbol) || symbol.resolvedSuperTypeRefs.any { isOpen(it.coneType) }
            is FirTypeAliasSymbol -> isOpen(symbol.resolvedExpandedTypeRef.coneType)
            else -> false
        }

        /** Whether a library may declare more than what is found of it. */
        private val isLibraryOpen get() = unread.libraries || unread.foreign || unread.java

        /** Whether [symbol], a library's, may be declared otherwise where the code is compiled: for another platform, or in another version. */
        private fun isOther(symbol: FirBasedSymbol<*>) = unread.foreign || unread.java || KotlinLibraryFiles.of(symbol, session)?.let(unread::isOther) == true

        /** Whether [symbol] is a library's: another version of it, or for another platform, may have what the one found has not. */
        private fun isOfLibrary(symbol: FirClassSymbol<*>) = symbol.origin == FirDeclarationOrigin.Library && !isPlatforms(symbol.classId.packageFqName) && isOther(symbol)

        /** Whether [name] is a package of Kotlin's standard library, or of Java's where there is Java. */
        private fun isPlatforms(name: FqName) = name.asString().let { (it == "kotlin" || it.startsWith("kotlin.")) && !it.startsWith("kotlin.test") || !unread.java && (it.startsWith("java.") || it.startsWith("javax.")) }

        /** Whether [type] is not known, or part of it is not. */
        private fun hasUnknown(type: ConeKotlinType): Boolean = type is ConeErrorType || type.typeArguments.any { it is ConeKotlinTypeProjection && hasUnknown(it.type) }

        /** Whether [problem] is said at [range] of code that something not known is part of. */
        private fun isOfUnknown(range: TextRange, problem: KotlinAnalysis.Diagnostic): Boolean {
            val at = file.findElementAt(range.startOffset) ?: return false
            val said = saidOf(at)
            val body = when (said) {
                is KtDeclarationWithBody -> said.bodyBlockExpression
                is KtClassOrObject -> said.body
                else -> null
            }
            // The statement or the declaration it is said of: a declaration without its body.
            if (body != null && !body.textRange.contains(range)) {
                if (isUnknownIn(TextRange(said.textRange.startOffset, body.textRange.startOffset)) || said.children.any { it !== body && hasUnknownType(it) }) return true
            } else if (isUnknownIn(said.textRange) || hasUnknownType(said)) return true
            // What it is given may be of the type asked for by a class not known.
            if (problem.name.endsWith("TYPE_MISMATCH") && hasUnknownSuper(said) || callsOther(said)) return true
            // What the members of a class not all known say, and what they need.
            if (problem.name in OF_CLASSES && isInUnknownClass(at)) return true
            // A lambda's code is what the call it is given to makes of it.
            if (problem.name in OF_LAMBDAS) {
                var inside: PsiElement = said
                while (true) {
                    val lambda = PsiTreeUtil.getParentOfType(inside, KtLambdaExpression::class.java) ?: break
                    inside = saidOf(lambda)
                    if (isUnknownIn(inside.textRange) || hasUnknownType(inside) || callsOther(inside)) return true
                }
            }
            // What is known of a value there may come of a call before it that is not known.
            if (problem.name in OF_FLOW) {
                // Of a literal all is known.
                if (generateSequence(at) { it.parent }.takeWhile { it.textRange in range }.lastOrNull() is KtConstantExpression || at.parent.let { it is KtStringTemplateExpression && it.textRange == range }) return false
                val whole = generateSequence(at) { it.parent }.lastOrNull { it is KtNamedFunction || it is KtPropertyAccessor || it is KtClassInitializer } ?: return false
                return isUnknownIn(whole.textRange)
            }
            return false
        }

        /** The statement or the declaration [at] is in, but none of a lambda itself or its parameters. */
        private fun saidOf(at: PsiElement): PsiElement {
            // A lambda's parameters are of the statement it is in.
            var said = PsiTreeUtil.getParentOfType(at, KtParameterList::class.java)?.parent as? KtFunctionLiteral ?: at
            while (said.parent != null && said !is KtFile) {
                if (said is KtDeclaration && said !is KtFunctionLiteral && !(said is KtParameter && PsiTreeUtil.getParentOfType(said, KtDeclaration::class.java).let { it is KtFunctionLiteral })) return said
                if ((said.parent is KtBlockExpression || said.parent is KtFile)) return said
                said = said.parent
            }
            return said
        }

        private fun isUnknownIn(range: TextRange) = unknown.any(range::contains)

        /**
         * Whether [code] names a value whose type comes of something not known: a variable of a call not known, a lambda's
         * parameter, a loop's. The compiler goes on with a type of its own finding there (`Char`, for an overload it took).
         */
        private fun comesOfUnknown(code: PsiElement): Boolean = PsiTreeUtil.collectElementsOfType(code, KtSimpleNameExpression::class.java).any { name ->
            val value = (resolved.references[name]?.source as? KtPsiSourceElement)?.psi?.let(resolved::psiOf)?.takeIf { it.containingFile === file } ?: return@any false
            origins[value] ?: run {
                // Until it is known, for one that leads back to itself.
                origins[value] = false
                val origin: PsiElement? = when (value) {
                    is KtProperty -> if (value.typeReference != null) null else value.delegateExpressionOrInitializer
                    is KtDestructuringDeclarationEntry -> value.parent.let { (it as? KtDestructuringDeclaration)?.initializer ?: lambdaOf(it) ?: PsiTreeUtil.getParentOfType(it, KtForExpression::class.java)?.loopRange }
                    is KtParameter -> if (value.typeReference != null) null else (value.parent as? KtForExpression)?.loopRange ?: lambdaOf(value)
                    // `it`.
                    is KtFunctionLiteral -> lambdaOf(value)
                    else -> null
                }
                (origin != null && (isUnknownIn(origin.textRange) || hasUnknownType(origin))).also { origins[value] = it }
            }
        }

        /** The statement that gives the lambda [at] is of to a call. */
        private fun lambdaOf(at: PsiElement): PsiElement? = PsiTreeUtil.getParentOfType(at, KtLambdaExpression::class.java, false)?.let(::saidOf)

        private fun hasUnknownType(code: PsiElement): Boolean =
            comesOfUnknown(code) || PsiTreeUtil.collectElements(code) {
                it is KtExpression && resolved.expressionTypes[it]?.let(::hasUnknown) == true || it is KtTypeReference && resolved.types[it]?.let(::hasUnknown) == true ||
                    it is KtSimpleNameExpression && resolved.references[it].let { symbol -> symbol is FirCallableSymbol<*> && saysUnknown(symbol) }
            }.isNotEmpty()

        /** Whether a value in [code] is of a class that extends one not known. */
        private fun hasUnknownSuper(code: PsiElement): Boolean = PsiTreeUtil.collectElements(code) { it is KtExpression && resolved.expressionTypes[it]?.toClassLikeSymbol(session)?.let(::extendsUnknown) == true }.isNotEmpty()

        private fun extendsUnknown(symbol: FirClassLikeSymbol<*>): Boolean =
            symbol is FirClassSymbol<*> && symbol.resolvedSuperTypeRefs.any { of -> of.coneType.let { it is ConeErrorType || it.toClassLikeSymbol(session)?.let(::extendsUnknown) == true } }

        /** Whether [code] uses a library's function or property that may be declared otherwise ([isOther]). */
        private fun callsOther(code: PsiElement): Boolean = PsiTreeUtil.collectElements(code) { of ->
            listOf(resolved.calls[of], resolved.references[of]).any { it is FirCallableSymbol<*> && it.origin == FirDeclarationOrigin.Library && !isPlatforms(it.callableId?.packageName ?: return@any false) && isOther(it) }
        }.isNotEmpty()

        /** Whether what [symbol] is declared as names something not known: its type, its receiver's, its parameters'. */
        private fun saysUnknown(symbol: FirCallableSymbol<*>): Boolean = said.getOrPut(symbol) {
            hasUnknown(symbol.resolvedReturnType) || symbol.resolvedReceiverType?.let(::hasUnknown) == true ||
                symbol is FirFunctionSymbol<*> && symbol.valueParameterSymbols.any { hasUnknown(it.resolvedReturnType) }
        }
    }

    /** What Kotlin/Native declares that needs no import. */
    private val NATIVE = setOf("Platform", "OsFamily", "CpuArchitecture", "MemoryModel", "CName", "ThreadLocal", "SharedImmutable", "ObjCName", "HiddenFromObjC", "ShouldRefineInSwift", "EagerInitialization", "NoInline", "Retain", "TypedArray", "Throws", "identityHashCode", "ImmutableBlob", "BitSet") +
        listOf("UByte", "Char", "Short", "UShort", "Int", "UInt", "Long", "ULong", "Float", "Double").flatMap { listOf("get${it}At", "set${it}At") }

    /** What Kotlin declares for a page that needs no import. */
    private val WEB = setOf(
        "js", "JsAny", "JsArray", "JsBigInt", "JsBoolean", "JsNumber", "JsReference", "JsString", "JsException", "Promise", "JsName", "JsExport", "JsModule", "JsNonModule", "JsQualifier", "JsFun",
        "JsStatic", "WasmImport", "WasmExport", "ExperimentalWasmJsInterop", "ExperimentalWasmInterop", "ExperimentalJsExport", "ExperimentalJsStatic", "definedExternally", "undefined", "console",
        "unsafeCast", "asDynamic", "jsTypeOf", "eval", "parseInt", "parseFloat", "thrownValue", "toJsArray", "toJsBigInt", "toJsBoolean", "toJsNumber", "toJsReference", "toJsString", "toThrowableOrNull",
    )

    /** How a message writes a type that is not known. */
    private val UNKNOWN_IN_WORDS = listOf("??? (", "'uninferred ")

    /** What the compiler says of code for another platform than the one it is compiled for. */
    private val ELSEWHERE = setOf("WRONG_JS_INTEROP_TYPE", "NESTED_EXTERNAL_DECLARATION", "DEPRECATION", "DEPRECATION_ERROR")

    /** What only the whole build says: each platform's part of a declaration, a library that another names, which declarations are another module's, and how the compiler is told to warn. */
    private val ANYWHERE = setOf(
        "SMARTCAST_IMPOSSIBLE",
        "MISSING_DEPENDENCY_CLASS", "MISSING_DEPENDENCY_CLASS_IN_EXPRESSION_TYPE", "MISSING_DEPENDENCY_SUPERCLASS", "MISSING_DEPENDENCY_IN_INFERRED_TYPE_ANNOTATION_ERROR",
        "OPTIONAL_DECLARATION_USAGE_IN_NON_COMMON_SOURCE", "EXPECT_ACTUAL_CLASSIFIERS_ARE_IN_BETA_WARNING", "ACTUAL_WITHOUT_EXPECT", "NO_ACTUAL_FOR_EXPECT",
        "NO_ACTUAL_CLASS_MEMBER_FOR_EXPECTED_CLASS", "EXPECT_ACTUAL_INCOMPATIBLE_CLASS_SCOPE", "EXPECT_ACTUAL_INCOMPATIBLE_RETURN_TYPE",
    )
    private val OF_CLASSES = setOf("NOTHING_TO_OVERRIDE", "ABSTRACT_MEMBER_NOT_IMPLEMENTED", "ABSTRACT_CLASS_MEMBER_NOT_IMPLEMENTED")
    private val OF_LAMBDAS = setOf(
        "CANNOT_INFER_PARAMETER_TYPE", "CANNOT_INFER_VALUE_PARAMETER_TYPE", "CANNOT_INFER_IT_PARAMETER_TYPE", "VALUE_PARAMETER_WITHOUT_EXPLICIT_TYPE", "COMPONENT_FUNCTION_AMBIGUITY",
        "ILLEGAL_SUSPEND_FUNCTION_CALL", "NON_LOCAL_SUSPENSION_POINT", "RETURN_NOT_ALLOWED", "RETURN_TYPE_MISMATCH",
    )
    private val OF_FLOW = setOf(
        "UNSAFE_CALL", "UNSAFE_IMPLICIT_INVOKE_CALL", "UNSAFE_INFIX_CALL", "UNSAFE_OPERATOR_CALL", "SMARTCAST_IMPOSSIBLE", "UNINITIALIZED_VARIABLE", "VAL_REASSIGNMENT",
        "NO_RETURN_IN_FUNCTION_WITH_BLOCK_BODY", "ARGUMENT_TYPE_MISMATCH", "RETURN_TYPE_MISMATCH",
    )
}
