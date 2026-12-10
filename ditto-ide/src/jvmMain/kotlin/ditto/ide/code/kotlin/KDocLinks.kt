@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class, org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess::class)

package ditto.ide.code.kotlin

import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.fir.declarations.FirCallableDeclaration
import org.jetbrains.kotlin.fir.declarations.FirClass
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.declarations.FirTypeAlias
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.fir.types.FirResolvedTypeRef
import org.jetbrains.kotlin.kdoc.psi.impl.KDocName
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtTypeParameterListOwner
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType

/**
 * What a KDoc link names, and whether it names anything, as the Kotlin Analysis API's `KDocReferenceResolver` (Kotlin 2.3.10, Apache 2.0)
 * resolves it for IntelliJ; IntelliJ marks a link that names nothing as a warning. Names are looked up in: the documented declaration's own names (itself, its type
 * and value parameters, a class's primary constructor's), the members of the classes around it and their companions',
 * explicit imports, the file's package, star imports and Kotlin's default imports, extensions qualified by their
 * receiver type, packages, and fully qualified names.
 */
internal class KDocLinks(private val resolved: KotlinAnalysis.Resolved) {
    private val session = resolved.session
    private val provider = session.symbolProvider

    /** Whether [name] resolves; a qualifier inside a link resolves as the whole link does, or alone where that fails. */
    fun resolves(name: KDocName): Boolean {
        val selected = name.getQualifiedNameAsFqName()
        var whole = generateSequence(name) { it.parent as? KDocName }.last().getQualifiedNameAsFqName()
        while (true) {
            if (resolve(whole, name) != null) return true
            if (whole == selected || whole.isRoot) return false
            whole = whole.parent()
        }
    }

    /** What [name] (the link up to and with it) names: nothing for a package or a receiver's `this`. */
    fun symbols(name: KDocName): List<FirBasedSymbol<*>> = resolve(name.getQualifiedNameAsFqName(), name).orEmpty()

    /** What [fqName] names, found as `KDocReferenceResolver` looks: null where it names nothing. */
    private fun resolve(fqName: FqName, context: KDocName): List<FirBasedSymbol<*>>? {
        if (fqName.isRoot) return null
        val declaration = PsiTreeUtil.getContextOfType(context, KtDeclaration::class.java, false)
        val segments = fqName.pathSegments()
        if (segments.size == 1 && segments[0].asString() == "this") {
            val owner = context.getParentOfType<KtDeclaration>(false)
            if (owner is KtCallableDeclaration && owner.receiverTypeReference != null) return emptyList()
        }
        fromScopes(fqName, declaration)?.let { return it }
        typeQualifiedExtension(fqName, declaration)?.let { return it }
        if (provider.hasPackage(fqName)) return emptyList()
        byFullName(fqName)?.let { return it }
        // A Java getter named as its property (`[Foo.bar]` for `getBar`).
        val short = fqName.shortName().asString()
        if (short.isNotEmpty()) {
            val capitalised = short.replaceFirstChar { it.uppercaseChar() }
            for (getter in listOf("get$capitalised", "is$capitalised")) fromScopes(fqName.parent().child(Name.identifier(getter)), declaration)?.let { return it }
        }
        return null
    }

    /** What a scope holds by name: classes, callables, and the receivers of the extensions among them. */
    private interface Scope {
        fun classifiers(name: Name): List<FirClassLikeSymbol<*>>
        fun callables(name: Name): List<FirCallableSymbol<*>>
        fun extensions(name: Name): List<FirCallableSymbol<*>> = emptyList()
    }

    /** What [fqName] names in the nearest scope that has it: the scopes `getSymbolsFromScopes` searches, in its order. */
    private fun fromScopes(fqName: FqName, declaration: KtDeclaration?): List<FirBasedSymbol<*>>? {
        if (declaration != null) {
            var d: KtDeclaration? = declaration
            while (d != null) {
                if (fqName.pathSegments().size == 1) declared(fqName.shortName(), d).ifEmpty { null }?.let { return it }
                if (d is KtClassOrObject) {
                    val symbol = d.getClassId()?.let { provider.getClassLikeSymbolByClassId(it) } as? FirClassSymbol<*>
                    if (symbol != null) inScope(fqName, memberScope(symbol))?.let { return it }
                }
                d = d.getParentOfType<KtDeclaration>(true)
            }
        }
        for (scope in fileScopes()) inScope(fqName, scope)?.let { return it }
        return null
    }

    /** `getSymbolsFromDeclaration`: the declaration's own name, type parameters, value parameters, primary constructor's. */
    private fun declared(name: Name, owner: KtDeclaration): List<FirBasedSymbol<*>> {
        val out = ArrayList<FirBasedSymbol<*>>()
        fun own(psi: org.jetbrains.kotlin.com.intellij.psi.PsiElement) = resolved.declarations[psi].orEmpty().take(1)
        if (owner is KtNamedDeclaration && owner.nameAsName == name) out += own(owner)
        if (owner is KtTypeParameterListOwner) owner.typeParameters.filter { it.nameAsName == name }.forEach { out += own(it) }
        if (owner is KtCallableDeclaration) owner.valueParameters.filter { it.nameAsName == name }.forEach { out += own(it) }
        if (owner is KtClassOrObject) owner.primaryConstructor?.let { out += declared(name, it) }
        // A name declared where the analysis kept no symbol (another file's) still resolves.
        if (out.isEmpty() && declares(name, owner)) out += listOfNotNull(resolved.declarations[owner]?.firstOrNull())
        return out
    }

    private fun declares(name: Name, owner: KtDeclaration): Boolean {
        if (owner is KtNamedDeclaration && owner.nameAsName == name) return true
        if (owner is KtTypeParameterListOwner && owner.typeParameters.any { it.nameAsName == name }) return true
        if (owner is KtCallableDeclaration && owner.valueParameters.any { it.nameAsName == name }) return true
        if (owner is KtClassOrObject) owner.primaryConstructor?.let { if (declares(name, it)) return true }
        return false
    }

    /** `getSymbolsFromMemberScope`: classes along the qualifier, then the last name as callables or a class. */
    private fun inScope(fqName: FqName, scope: Scope): List<FirBasedSymbol<*>>? {
        var scopes = listOf(scope)
        for (part in fqName.pathSegments().dropLast(1)) {
            scopes = scopes.flatMap { s -> s.classifiers(part) }.filterIsInstance<FirClassSymbol<*>>().map(::memberScope)
            if (scopes.isEmpty()) return null
        }
        val short = fqName.shortName()
        val found = scopes.flatMap { it.callables(short) + it.classifiers(short) }
        return found.ifEmpty { null }
    }

    /** A class's members and its supertypes', with its companion's (`getCompositeCombinedMemberAndCompanionObjectScope`). */
    private fun memberScope(symbol: FirClassSymbol<*>): Scope {
        val classes = LinkedHashSet<FirClassSymbol<*>>()
        fun collect(s: FirClassSymbol<*>) {
            if (!classes.add(s)) return
            for (superType in s.fir.superTypeRefs) {
                val classId = ((superType as? FirResolvedTypeRef)?.coneType as? ConeClassLikeType)?.lookupTag?.classId ?: continue
                (provider.getClassLikeSymbolByClassId(classId) as? FirClassSymbol<*>)?.let(::collect)
            }
        }
        collect(symbol)
        (symbol as? FirRegularClassSymbol)?.fir?.companionObjectSymbol?.let { classes += it }
        return object : Scope {
            override fun classifiers(name: Name) = classes.flatMap { c ->
                c.fir.declarations.mapNotNull { d ->
                    when (d) {
                        is FirRegularClass -> d.symbol.takeIf { d.name == name }
                        is FirTypeAlias -> d.symbol.takeIf { d.name == name }
                        else -> null
                    }
                }
            }

            override fun callables(name: Name) = classes.flatMap { c ->
                c.fir.declarations.filter { it is FirCallableDeclaration && it.symbol !is FirConstructorSymbol && it.symbol.callableId?.callableName == name }
                    .map { (it as FirCallableDeclaration).symbol }
            }
        }
    }

    /** A package's top-level classes and callables. */
    private fun packageScope(packageName: FqName): Scope = object : Scope {
        override fun classifiers(name: Name) = listOfNotNull(provider.getClassLikeSymbolByClassId(ClassId(packageName, name)))
        override fun callables(name: Name) = provider.getTopLevelCallableSymbols(packageName, name)
        override fun extensions(name: Name) = provider.getTopLevelCallableSymbols(packageName, name).filter { it.fir.receiverParameter != null }
    }

    /** The file's scopes after the declarations around a link: explicit imports, its package, star imports, Kotlin's defaults. */
    private fun fileScopes(): List<Scope> = scopes

    private val scopes: List<Scope> by lazy { makeFileScopes() }

    private fun makeFileScopes(): List<Scope> {
        val file = resolved.file
        val imports = file.importDirectives
        val explicit = object : Scope {
            private fun matching(name: Name) = imports.filter { !it.isAllUnder && it.importedName == name }.mapNotNull { it.importedFqName }

            override fun classifiers(name: Name) = matching(name).flatMap { fq -> classesNamed(fq) }
            override fun callables(name: Name) = matching(name).flatMap { fq -> callablesNamed(fq) }
        }
        val stars = imports.filter { it.isAllUnder }.mapNotNull { it.importedFqName }.map { fq ->
            classesNamed(fq).filterIsInstance<FirClassSymbol<*>>().firstOrNull()?.let(::memberScope) ?: packageScope(fq)
        }
        return listOf(explicit, packageScope(file.packageFqName)) + stars + DEFAULT_IMPORTS.map(::packageScope)
    }

    /** The classes [fqName] names, read as a package and a class path in each way it splits. */
    private fun classesNamed(fqName: FqName): List<FirClassLikeSymbol<*>> {
        val parts = fqName.pathSegments()
        return (0 until parts.size).mapNotNull { split ->
            val packageName = FqName.fromSegments(parts.subList(0, split).map { it.asString() })
            val relative = FqName.fromSegments(parts.subList(split, parts.size).map { it.asString() })
            provider.getClassLikeSymbolByClassId(ClassId(packageName, relative, false))
        }
    }

    /** The callables [fqName] names: top-level, or members of a class it names. */
    private fun callablesNamed(fqName: FqName): List<FirCallableSymbol<*>> {
        if (fqName.isRoot) return emptyList()
        provider.getTopLevelCallableSymbols(fqName.parent(), fqName.shortName()).ifEmpty { null }?.let { return it }
        return classesNamed(fqName.parent()).filterIsInstance<FirClassSymbol<*>>().flatMap { memberScope(it).callables(fqName.shortName()) }
    }

    /** `getNonImportedSymbolsByFullyQualifiedName`: a package, a class or a callable by its full name. */
    private fun byFullName(fqName: FqName): List<FirBasedSymbol<*>>? {
        if (provider.hasPackage(fqName)) return emptyList()
        return (classesNamed(fqName) + callablesNamed(fqName)).ifEmpty { null }
    }

    /** `getTypeQualifiedExtensions`: `[Receiver.extension]`, the extensions the scopes see on that receiver's type. */
    private fun typeQualifiedExtension(fqName: FqName, declaration: KtDeclaration?): List<FirBasedSymbol<*>>? {
        val receiverName = fqName.parent()
        if (receiverName.isRoot) return null
        val receivers = receiverClasses(receiverName, declaration)
        if (receivers.isEmpty()) return null
        val extensions = fileScopes().flatMap { it.extensions(fqName.shortName()) }
        if (extensions.isEmpty()) return null
        val supertypes = receivers.flatMap(::supertypes).toSet()
        return extensions.filter { extension ->
            val receiver = ((extension.fir.receiverParameter?.typeRef as? FirResolvedTypeRef)?.coneType as? ConeClassLikeType)?.lookupTag?.classId
            receiver == null || receiver in supertypes || receiver == ANY
        }.ifEmpty { null }
    }

    private fun receiverClasses(fqName: FqName, declaration: KtDeclaration?): List<FirClassSymbol<*>> {
        val found = ArrayList<FirClassSymbol<*>>()
        for (scope in fileScopes()) if (fqName.pathSegments().size == 1) found += scope.classifiers(fqName.shortName()).filterIsInstance<FirClassSymbol<*>>()
        if (found.isEmpty() && declaration != null) found += classesNamed(fqName).filterIsInstance<FirClassSymbol<*>>()
        return found
    }

    private fun supertypes(symbol: FirClassSymbol<*>): Set<ClassId> {
        val out = HashSet<ClassId>()
        fun collect(s: FirClassSymbol<*>) {
            if (!out.add(s.classId)) return
            for (superType in (s.fir as FirClass).superTypeRefs) {
                val classId = ((superType as? FirResolvedTypeRef)?.coneType as? ConeClassLikeType)?.lookupTag?.classId ?: continue
                (provider.getClassLikeSymbolByClassId(classId) as? FirClassSymbol<*>)?.let(::collect)
            }
        }
        collect(symbol)
        return out
    }

    private companion object {
        val ANY = ClassId.topLevel(FqName("kotlin.Any"))

        /** Kotlin/JVM's default star imports. */
        val DEFAULT_IMPORTS = listOf(
            "kotlin", "kotlin.annotation", "kotlin.collections", "kotlin.comparisons", "kotlin.io", "kotlin.ranges",
            "kotlin.sequences", "kotlin.text", "kotlin.jvm", "java.lang",
        ).map(::FqName)
    }
}
