@file:OptIn(org.jetbrains.kotlin.fir.symbols.SymbolInternals::class)

package ditto.ide.code.kotlin

import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.declarations.FirTypeParameter
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirTypeAliasSymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.fir.types.ConeDefinitelyNotNullType
import org.jetbrains.kotlin.fir.types.ConeFlexibleType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.ConeKotlinTypeProjectionIn
import org.jetbrains.kotlin.fir.types.ConeKotlinTypeProjectionOut
import org.jetbrains.kotlin.fir.types.ConeStarProjection
import org.jetbrains.kotlin.fir.types.ConeTypeParameterType
import org.jetbrains.kotlin.fir.types.ConeTypeProjection
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.isExtensionFunctionType
import org.jetbrains.kotlin.fir.types.isMarkedNullable
import org.jetbrains.kotlin.fir.types.typeApproximator
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.types.TypeApproximatorConfiguration

/**
 * A type written as IntelliJ's Kotlin plugin writes it into code: approximated to what a public declaration may name,
 * rendered with qualified names, then shortened as its reference shortener shortens them (a class the file names the
 * same way already is written short; one the file does not see by its short name is imported and written short; one
 * whose short name names something else stays qualified).
 */
internal class KotlinTypeText(private val resolved: KotlinAnalysis.Resolved) {
    private val session = resolved.session
    private val provider = session.symbolProvider
    private val file = resolved.file

    /** The imports a rendering needs that the file lacks. */
    val imports = LinkedHashSet<FqName>()

    private var importsIndexed = false
    private var explicitImports: HashMap<String, ArrayList<FqName>>? = null
    private var starImports: List<FqName> = emptyList()
    private val visibleCache = HashMap<Name, ClassId?>()
    private val expandCache = HashMap<ClassId, ClassId>()
    private val ownParamsCache = HashMap<ClassId, Int?>()

    /** `approximateToSuperPublicDenotableOrSelf`, local types approximated too. */
    fun approximate(type: ConeKotlinType): ConeKotlinType =
        session.typeApproximator.approximateToSuperType(type, TypeApproximatorConfiguration.PublicDeclaration.ApproximateAnonymousTypes) ?: type

    /** [type] as code: a platform type as its lower bound, as IntelliJ writes it (`KClass<out Any!>` → `KClass<out Any>`). */
    fun render(type: ConeKotlinType): String = when (type) {
        is ConeFlexibleType -> render(type.lowerBound)
        is ConeDefinitelyNotNullType -> "${render(type.original)} & Any"
        is ConeTypeParameterType -> type.lookupTag.name.asString() + if (type.isMarkedNullable) "?" else ""
        is ConeClassLikeType -> classType(type)
        else -> type.toString()
    }

    private var qualifiedNames = false

    /** [type] with every class written in full, as IntelliJ has it before it shortens the references. */
    fun renderQualified(type: ConeKotlinType): String {
        qualifiedNames = true
        try { return render(type) } finally { qualifiedNames = false }
    }

    private fun classType(type: ConeClassLikeType): String {
        val classId = type.lookupTag.classId
        val nullable = type.isMarkedNullable
        val suffix = if (nullable) "?" else ""
        if (type.typeArguments.isEmpty()) return name(classId) + suffix
        functionType(type, classId)?.let { return if (nullable) "($it)?" else it }
        return qualified(classId, type.typeArguments.toList()) + suffix
    }

    /** `A<T>.B<U>`: an inner class's arguments follow its own, and are written on the class they belong to. */
    private fun qualified(classId: ClassId, arguments: List<ConeTypeProjection>): String {
        val outer = classId.outerClassId ?: return name(classId) + arguments(arguments)
        val own = ownTypeParameters(classId)
        if (own == null || own >= arguments.size) return name(classId) + arguments(arguments)
        return qualified(outer, arguments.drop(own)) + "." + classId.shortClassName.asString() + arguments(arguments.take(own))
    }

    private fun arguments(arguments: List<ConeTypeProjection>) = if (arguments.isEmpty()) "" else arguments.joinToString(", ", "<", ">") { argument(it) }

    /** The type parameters a class declares itself (an inner class also has its outer classes'). */
    private fun ownTypeParameters(classId: ClassId): Int? {
        if (ownParamsCache.containsKey(classId)) return ownParamsCache[classId]
        val symbol = provider.getClassLikeSymbolByClassId(classId) as? FirRegularClassSymbol
        val count = symbol?.fir?.typeParameters?.count { it is FirTypeParameter }
        ownParamsCache[classId] = count
        return count
    }

    /** `(A, B) -> C`, `R.(A) -> C`, `suspend () -> C`, for function types. */
    private fun functionType(type: ConeClassLikeType, classId: ClassId): String? {
        val simple = classId.shortClassName.asString()
        val suspend = classId.packageFqName.asString() == "kotlin.coroutines" && simple.startsWith("SuspendFunction")
        if (!suspend && !(classId.packageFqName.asString() == "kotlin" && simple.startsWith("Function"))) return null
        if (simple.removePrefix("SuspendFunction").removePrefix("Function").toIntOrNull() == null) return null
        val types = type.typeArguments.map { (it as? ConeKotlinType) ?: (it as? ConeKotlinTypeProjectionOut)?.type ?: (it as? ConeKotlinTypeProjectionIn)?.type ?: return null }
        val result = render(types.last())
        var parameters = types.dropLast(1)
        var receiver = ""
        if (type.isExtensionFunctionType && parameters.isNotEmpty()) {
            val r = parameters.first()
            receiver = (if (r is ConeClassLikeType && functionType(r, r.lookupTag.classId) != null) "(${render(r)})" else render(r)) + "."
            parameters = parameters.drop(1)
        }
        return (if (suspend) "suspend " else "") + receiver + parameters.joinToString(", ", "(", ")") { render(it) } + " -> " + result
    }

    private fun argument(projection: ConeTypeProjection): String = when (projection) {
        is ConeStarProjection -> "*"
        is ConeKotlinTypeProjectionIn -> "in " + render(projection.type)
        is ConeKotlinTypeProjectionOut -> "out " + render(projection.type)
        is ConeKotlinType -> render(projection)
        else -> projection.toString()
    }

    /** A class's name as the file can write it: short where that names it, else qualified. */
    private fun name(classId: ClassId): String {
        if (classId.isLocal) return classId.relativeClassName.asString()
        if (qualifiedNames) return classId.asSingleFqName().asString()
        val outer = classId.outermostClassId
        val relative = classId.relativeClassName.asString()
        val short = outer.shortClassName
        return when (val seen = visible(short)) {
            null -> {
                // Not seen by its name: imported, unless its package is the file's own.
                if (outer.packageFqName != file.packageFqName) imports += outer.asSingleFqName()
                relative
            }
            else -> if (seen == expand(outer)) relative else classId.asSingleFqName().asString()
        }
    }

    /** The class an id names, a type alias followed to what it stands for. */
    private fun expand(classId: ClassId, preloaded: org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol<*>? = null): ClassId {
        expandCache[classId]?.let { return it }
        val symbol = preloaded ?: provider.getClassLikeSymbolByClassId(classId)
        val result = if (symbol is FirTypeAliasSymbol) {
            (symbol.fir.expandedTypeRef.coneType as? ConeClassLikeType)?.lookupTag?.classId ?: classId
        } else {
            classId
        }
        expandCache[classId] = result
        return result
    }

    private fun ensureImportsIndexed() {
        if (importsIndexed) return
        importsIndexed = true
        val directives = file.importDirectives
        if (directives.isEmpty()) return
        val explicit = HashMap<String, ArrayList<FqName>>()
        var stars: ArrayList<FqName>? = null
        for (directive in directives) {
            val fq = directive.importedFqName ?: continue
            if (directive.isAllUnder) {
                if (stars == null) stars = ArrayList()
                stars.add(fq)
            } else {
                val key = directive.aliasName ?: fq.shortName().asString()
                explicit.getOrPut(key) { ArrayList(1) }.add(fq)
            }
        }
        if (explicit.isNotEmpty()) explicitImports = explicit
        if (stars != null) starImports = stars
    }

    /** What [name] names in the file, as Kotlin resolves a short class name there: imports, its package, star and default imports. */
    private fun visible(name: Name): ClassId? {
        if (visibleCache.containsKey(name)) return visibleCache[name]
        val found = resolveVisible(name)
        visibleCache[name] = found
        return found
    }

    private fun resolveVisible(name: Name): ClassId? {
        ensureImportsIndexed()
        fun found(classId: ClassId): ClassId? = provider.getClassLikeSymbolByClassId(classId)?.let { expand(classId, it) }
        explicitImports?.get(name.asString())?.let { list ->
            for (fq in list) ClassId.topLevel(fq).let(::found)?.let { return it }
        }
        found(ClassId(file.packageFqName, name))?.let { return it }
        for (fq in starImports) found(ClassId(fq, name))?.let { return it }
        for (pkg in DEFAULT_IMPORTS) found(ClassId(pkg, name))?.let { return it }
        return null
    }

    private companion object {
        val DEFAULT_IMPORTS = listOf(
            "kotlin", "kotlin.annotation", "kotlin.collections", "kotlin.comparisons", "kotlin.io", "kotlin.ranges",
            "kotlin.sequences", "kotlin.text", "kotlin.jvm", "java.lang",
        ).map(::FqName)
    }
}
