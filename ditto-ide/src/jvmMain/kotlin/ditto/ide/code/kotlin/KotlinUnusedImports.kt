@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class, org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess::class)

package ditto.ide.code.kotlin

import ditto.ide.code.kotlin.KotlinIntentions.Action
import ditto.ide.code.kotlin.KotlinIntentions.Analysis
import ditto.ide.code.kotlin.KotlinIntentions.Intention
import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement
import org.jetbrains.kotlin.com.intellij.psi.PsiRecursiveElementWalkingVisitor
import org.jetbrains.kotlin.config.LanguageFeature
import org.jetbrains.kotlin.diagnostics.Severity
import org.jetbrains.kotlin.fir.declarations.FirResolvedImport
import org.jetbrains.kotlin.fir.declarations.FirTypeAlias
import org.jetbrains.kotlin.fir.languageVersionSettings
import org.jetbrains.kotlin.fir.resolve.lookupSuperTypes
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.kdoc.psi.impl.KDocName
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableReferenceExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtImportList
import org.jetbrains.kotlin.psi.KtLabelReferenceExpression
import org.jetbrains.kotlin.psi.KtPackageDirective
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.KtUserType
import org.jetbrains.kotlin.psi.KtValueArgumentName
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType
import org.jetbrains.kotlin.util.OperatorNameConventions
import toolkit.text.SourceText
import toolkit.text.loc

/**
 * The imports of a file that nothing in it uses, as IntelliJ greys them. An import is said to be unused only where that is
 * certain: no name in the code is written as it is, or each such name stands for something else, and the code calls it by no
 * convention (an operator, a delegate, a destructuring, a loop). A name the analysis did not resolve, or one in a KDoc
 * link, uses every import that could give it.
 */
internal object KotlinUnusedImports {
    const val MESSAGE = "Unused import directive"

    /** Import usage sets collected strictly outside an edited function/accessor body, reused across consecutive edits in it. */
    internal class OutsideUses(
        val written: Set<String>,
        val unknown: Set<String>,
        val named: Set<FqName>,
        val members: Set<String>,
        val owners: Set<ClassId>,
    )

    /** Mutable holder shared across consecutive incremental edits inside the same function/accessor body. */
    internal class OutsideUsesBox {
        var uses: OutsideUses? = null
    }

    /** Count of `of()` calls answered by reusing cached outside import uses, for tests. */
    internal var incrementalImportHits: Int = 0
        private set

    fun of(resolved: KotlinAnalysis.Resolved): List<KtImportDirective> {
        val directives = resolved.file.importDirectives
        if (directives.isEmpty() || suppressed(resolved.file)) return emptyList()
        val errors = resolved.diagnostics.filter { it.severity == Severity.ERROR }
        if (errors.any { it.name == KotlinAnalysis.FAILED }) return emptyList()
        val imports = resolved.fir.imports.mapNotNull { import ->
            if (import !is FirResolvedImport) return@mapNotNull null
            (import.source as? KtPsiSourceElement)?.psi?.let(resolved::psiOf)?.getParentOfType<KtImportDirective>(false)?.let { it to import }
        }.toMap()
        val uses = Uses(resolved, errors.isNotEmpty())
        val ownPackage = resolved.file.packageFqName
        val explicit = directives.filter { !it.isAllUnder && it.aliasName == null }.mapNotNullTo(HashSet()) { it.importedFqName }
        val seen = HashSet<Triple<FqName?, Boolean, String?>>()
        return directives.filter { directive ->
            // One that names nothing is an error of its own.
            val import = imports[directive] ?: return@filter false
            if (errors.any { error -> error.ranges.any { directive.textRange.intersects(it) } }) return@filter false
            val fqName = directive.importedFqName ?: return@filter false
            if (!seen.add(Triple(fqName, directive.isAllUnder, directive.aliasName))) return@filter true
            val parentClass = import.resolvedParentClassId
            if (directive.isAllUnder) {
                if (parentClass != null) !uses.ofClass(parentClass) else fqName == ownPackage || !uses.ofPackage(fqName, explicit)
            } else {
                val name = directive.importedName?.asString() ?: return@filter false
                // Its own package's are there without it, unless it chooses between two of the name.
                val needless = directive.aliasName == null && parentClass == null && fqName.parent() == ownPackage &&
                    directives.none { it !== directive && !it.isAllUnder && it.importedName?.asString() == name }
                needless || !(if (parentClass != null) uses.ofMember(fqName, name) else uses.of(fqName, name))
            }
        }
    }

    /** Whether the file asks not to be told of them, by either name it is known by. */
    private fun suppressed(file: KtFile): Boolean = file.fileAnnotationList?.annotationEntries.orEmpty().any { entry ->
        entry.shortName?.asString() == "Suppress" && entry.valueArguments.any { it.getArgumentExpression()?.text?.trim('"') in SUPPRESSIONS }
    }

    private val SUPPRESSIONS = setOf("UnusedImport", "UNUSED_IMPORT")

    /** What the code of a file uses, by the names it writes and by convention. */
    private class Uses(private val resolved: KotlinAnalysis.Resolved, private val errors: Boolean) {
        private val session = resolved.session
        private val provider = session.symbolProvider

        /** The names written that an import could give. */
        private val written = HashSet<String>()

        /** Those of [written] not known to stand for one declaration of that name: an alias, a KDoc link's, one unresolved. */
        private val unknown = HashSet<String>()

        /** What the other names of [written] stand for. */
        private val named = HashSet<FqName>()

        /**
         * Code of several platforms is analysed as one of them, where a member may stand for what is an extension on another
         * (`Dispatchers.IO`): the names of the members it has after a dot.
         */
        private val members = HashSet<String>()
        private val shared = session.languageVersionSettings.supportsFeature(LanguageFeature.MultiPlatformProjects)

        /** The functions and properties used, by name or by convention, and the classes whose members they are. */
        private val called: Set<CallableId> get() = resolved.called
        private val calledNames = called.mapTo(HashSet<FqName>()) { it.asSingleFqName() }
        private val psiOwners = HashSet<ClassId>()
        private val owners = called.mapNotNullTo(HashSet<ClassId>()) { it.classId }

        init {
            val symbolOf = KotlinColours.symbols(resolved)
            val inc = resolved.incrementalImports
            resolved.incrementalImports = null
            fun walk(root: PsiElement, skip: PsiElement?) {
                root.accept(object : PsiRecursiveElementWalkingVisitor() {
                    override fun visitElement(element: PsiElement) {
                        if (element === skip || element is KtImportList || element is KtPackageDirective || element is KtValueArgumentName) return
                        when (element) {
                            is KDocName -> element.text.split('.').forEach { unknown(it.trim('`')) }
                            is KtLabelReferenceExpression -> {}
                            is KtSimpleNameExpression -> name(element, symbolOf(element))
                            // Code that does not parse: its names are no expressions.
                            is PsiErrorElement -> element.children.ifEmpty { arrayOf(element) }.forEach { unknown(it.text.trim('`')) }
                            else -> if (element.node.elementType == KtTokens.IDENTIFIER && element.parent is PsiErrorElement) unknown(element.text.trim('`'))
                        }
                        super.visitElement(element)
                    }
                })
            }
            if (inc != null) {
                val cached = inc.outside.uses
                if (cached != null) {
                    written.addAll(cached.written)
                    unknown.addAll(cached.unknown)
                    named.addAll(cached.named)
                    members.addAll(cached.members)
                    owners.addAll(cached.owners)
                    walk(inc.newBody, skip = null)
                    incrementalImportHits++
                } else {
                    walk(resolved.file, skip = inc.newBody)
                    inc.outside.uses = OutsideUses(
                        HashSet(written), HashSet(unknown), HashSet(named), HashSet(members), HashSet(psiOwners),
                    )
                    walk(inc.newBody, skip = null)
                }
            } else {
                walk(resolved.file, skip = null)
            }
        }

        private fun unknown(name: String) {
            written += name
            unknown += name
        }

        private fun name(expression: KtSimpleNameExpression, symbol: FirBasedSymbol<*>?) {
            if (expression.getReferencedNameElementType() != KtTokens.IDENTIFIER) return
            val name = expression.getReferencedName()
            if ((expression.parent as? KtUserType)?.qualifier != null) return
            val callee = (expression.parent as? KtCallExpression)?.takeIf { it.calleeExpression === expression }
            val whole = callee ?: expression
            val after = (whole.parent as? KtQualifiedExpression)?.selectorExpression === whole ||
                (whole.parent as? KtCallableReferenceExpression)?.let { it.callableReference === whole && it.receiverExpression != null } == true
            // The value of a function type called: `invoke` is what was found.
            if (symbol == null || callee != null && callee in resolved.implicitInvokes) return unknown(name)
            // What stands after a dot comes of an import only where it takes what is before the dot as its receiver.
            if (shared && after && symbol is FirCallableSymbol<*> && symbol !is FirConstructorSymbol && symbol.receiverParameterSymbol == null) members += name
            if (after && (symbol is FirClassLikeSymbol<*> || symbol is FirConstructorSymbol || symbol is FirCallableSymbol<*> && symbol.receiverParameterSymbol == null)) return
            val fqName = when (symbol) {
                is FirClassLikeSymbol<*> -> symbol.classId.takeIf { !it.isLocal }?.also { owner -> owner.outerClassId?.let { psiOwners += it; owners += it } }?.asSingleFqName()
                is FirConstructorSymbol -> symbol.callableId?.classId?.takeIf { !it.isLocal }?.also { owner -> owner.outerClassId?.let { psiOwners += it; owners += it } }?.asSingleFqName()
                is FirCallableSymbol<*> -> symbol.callableId?.takeIf { !it.isLocal }?.asSingleFqName()
                // A type parameter.
                else -> null
            } ?: return
            if (fqName.isRoot || fqName.shortName().asString() != name) return unknown(name)
            written += name
            named += fqName
        }

        private fun classAt(id: ClassId): FirClassLikeSymbol<*>? = provider.getClassLikeSymbolByClassId(id)

        /** Whether [name] of [packageName] is an alias of a type: what is written by its name resolves to that type. */
        private fun isAlias(packageName: FqName, name: String) = classAt(ClassId(packageName, Name.identifier(name)))?.fir is FirTypeAlias

        private fun isExtension(packageName: FqName, name: Name) = provider.getTopLevelCallableSymbols(packageName, name).any { it.receiverParameterSymbol != null }

        /** Whether [fqName], a package's, imported as [name], is used. */
        fun of(fqName: FqName, name: String): Boolean = name in unknown || fqName in named || fqName in calledNames ||
            name in written && isAlias(fqName.parent(), fqName.shortName().asString()) ||
            name in members && isExtension(fqName.parent(), fqName.shortName()) || errors && isConvention(fqName.shortName())

        /** Whether [fqName], a member of a class (an object's, an enum's entry), imported as [name], is used: which class declares it is not always the one named. */
        fun ofMember(fqName: FqName, name: String): Boolean = name in written || fqName in calledNames && name == fqName.shortName().asString() ||
            isConvention(fqName.shortName()) && (errors || called.any { it.callableName == fqName.shortName() })

        /** Whether something of [packageName] is used that is in none of the [explicit] imports. */
        fun ofPackage(packageName: FqName, explicit: Set<FqName>): Boolean {
            fun needed(fqName: FqName) = !fqName.isRoot && fqName.parent() == packageName && fqName !in explicit
            if (named.any(::needed) || called.any { it.classId == null && needed(it.asSingleFqName()) }) return true
            fun gives(name: Name) = packageName.child(name) !in explicit &&
                (classAt(ClassId(packageName, name)) != null || provider.getTopLevelCallableSymbols(packageName, name).isNotEmpty())
            return unknown.any { Name.isValidIdentifier(it) && gives(Name.identifier(it)) } ||
                written.any { packageName.child(Name.identifier(it)) !in explicit && isAlias(packageName, it) } ||
                members.any { packageName.child(Name.identifier(it)) !in explicit && isExtension(packageName, Name.identifier(it)) } ||
                errors && CONVENTIONS.any(::gives)
        }

        /** Whether a member of the class [id], its own or inherited, is used, or may be. */
        fun ofClass(id: ClassId): Boolean {
            val symbol = classAt(id) as? FirClassSymbol<*> ?: return true
            val classes = listOf(symbol) + lookupSuperTypes(symbol, lookupInterfaces = true, deep = true, session)
                .mapNotNull { type -> type.classId?.takeIf { it.asFqNameString() !in EVERYWHERE }?.let(::classAt) as? FirClassSymbol<*> }
            if (classes.any { it.classId in owners }) return true
            return classes.any { of -> of.fir.declarations.any { declaration ->
                when (val member = declaration.symbol) {
                    is FirCallableSymbol<*> -> member !is FirConstructorSymbol && (member.name.asString() in unknown || errors && isConvention(member.name))
                    is FirClassLikeSymbol<*> -> member.classId.shortClassName.asString() in unknown
                    else -> false
                }
            } }
        }
    }

    /** What many classes have the members of, which no import is needed for. */
    private val EVERYWHERE = setOf("kotlin.Any", "kotlin.Enum", "kotlin.Comparable", "java.lang.Object", "java.lang.Enum", "java.lang.Comparable")

    /** Whether code can call a function of [name] without writing it. */
    private fun isConvention(name: Name): Boolean = name in CONVENTIONS || OperatorNameConventions.COMPONENT_REGEX.matches(name.asString())

    private val CONVENTIONS: Set<Name> = with(OperatorNameConventions) {
        setOf(GET_VALUE, SET_VALUE, PROVIDE_DELEGATE, COMPARE_TO, CONTAINS, INVOKE, ITERATOR, GET, SET, NEXT, HAS_NEXT) + (1..9).map { Name.identifier("component$it") } +
            UNARY_OPERATION_NAMES + BINARY_OPERATION_NAMES + ASSIGNMENT_OPERATIONS
    }

    /** The edit that takes [directive] away, with its line where nothing else is on it. */
    private fun removed(directive: KtImportDirective): KotlinEdit {
        val text = directive.containingFile.text
        fun blank(at: Int) = text[at] == ' ' || text[at] == '\t'
        var start = directive.textRange.startOffset
        var end = directive.textRange.endOffset
        while (end < text.length && (blank(end) || text[end] == ';')) end++
        var from = start
        while (from > 0 && blank(from - 1)) from--
        if ((from == 0 || text[from - 1] == '\n') && (end == text.length || text[end] == '\n')) {
            start = from
            if (end < text.length) end++
        }
        return KotlinEdit(start, end, "")
    }

    private fun removed(directives: List<KtImportDirective>): KotlinChange {
        val edits = directives.map(::removed)
        val file = directives.first().containingKtFile
        if (directives.size < file.importDirectives.size) return KotlinChange(edits)
        // No import is left: nor are the blank lines after them.
        val text = file.text
        val last = edits.last()
        var end = last.end
        while (end < text.length && text[end].isWhitespace()) end++
        end = text.lastIndexOf('\n', end - 1).let { if (it >= last.end) it + 1 else last.end }
        return KotlinChange(edits.dropLast(1) + KotlinEdit(last.start, end, ""))
    }

    /** The unused import the caret is in, taken away. */
    object Remove : Intention<KtImportDirective>(KtImportDirective::class.java) {
        override val family: SourceText = "Remove unused import"
        override val kind = KotlinActionKind.INSPECTION_FIX
        override fun byPsi(element: KtImportDirective) = true
        override fun offer(analysis: Analysis, element: KtImportDirective): Action? =
            if (element !in analysis.resolved.unusedImports) null else action(family.loc, KotlinIntentions.Priority.TOP) { removed(listOf(element)) }
    }

    /** Every unused import of the file taken away, from any one of several. */
    object RemoveAll : Intention<KtImportDirective>(KtImportDirective::class.java) {
        override val family: SourceText = "Remove all unused imports"
        override val kind = KotlinActionKind.INSPECTION_FIX
        override fun byPsi(element: KtImportDirective) = true
        override fun offer(analysis: Analysis, element: KtImportDirective): Action? {
            val unused = analysis.resolved.unusedImports
            return if (unused.size < 2 || element !in unused) null else action(family.loc, KotlinIntentions.Priority.HIGH) { removed(unused) }
        }
    }
}
