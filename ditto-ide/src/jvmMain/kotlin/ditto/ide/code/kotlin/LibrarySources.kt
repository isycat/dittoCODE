package ditto.ide.code.kotlin

import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.types.ConeClassLikeType
import org.jetbrains.kotlin.fir.types.ConeFlexibleType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.ConeKotlinTypeProjection
import org.jetbrains.kotlin.fir.types.ConeStarProjection
import org.jetbrains.kotlin.fir.types.ConeTypeParameterType
import org.jetbrains.kotlin.fir.types.abbreviatedType
import org.jetbrains.kotlin.fir.types.isMarkedNullable
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtTypeReference
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlin.io.path.isDirectory
import kotlin.io.path.readText

/**
 * The sources of libraries Kotlin is analysed against, which the IDE carries: going to a library declaration opens its
 * source, read-only, and pointing at a name shows its documentation from there. A [KotlinDialect]'s libraries are
 * carried ([KotlinDialect.carriedSources]), so their declarations are a click away.
 *
 * A library's declaration is found in its source as IntelliJ finds a compiled declaration's: by its class's or
 * package's name and its own, then among overloads by receiver and parameter types. [parse] makes a source's tree, in
 * the analysis' environment, on the analysis' thread, and each source is parsed once.
 */
class LibrarySources(
    private val parse: (name: String, text: String) -> KtFile,
    /** The jars Kotlin is analysed against, whose sources are found as IntelliJ attaches them ([JarSources]). */
    classpath: List<java.io.File> = emptyList(),
) {
    /** A library's sources: each file's path, where it is opened from, the package it declares, and its tree, parsed when first read. */
    private class Library(val files: List<Source>)

    private inner class Source(val path: Path, val packageName: FqName) {
        val file: KtFile by lazy { parse(path.fileName.toString(), path.readText().replace("\r\n", "\n")) }
    }

    private val read = HashMap<String, Library?>()
    private val jars = JarSources(classpath)

    /**
     * Where [symbol], a library's declaration, is declared in its source: the file, and the declaration there. A jar's
     * sources not on the machine are fetched only where [fetch].
     */
    fun declaration(symbol: FirBasedSymbol<*>, fetch: Boolean = true): Pair<Path, KtDeclaration>? {
        val packageName = when (symbol) {
            is FirClassLikeSymbol<*> -> symbol.classId.packageFqName
            is FirCallableSymbol<*> -> symbol.callableId?.packageName
            else -> null
        } ?: return null
        val carried = carriedOf(packageName)
        val files = if (carried != null) read.getOrPut(carried.second) { root(carried.second, carried.first)?.let(::load) }?.files
        else jars.sourcesOf(symbol, fetch)?.let { root -> read.getOrPut(root.toString()) { load(root) }?.files }
        files ?: return null
        return when (symbol) {
            is FirClassLikeSymbol<*> -> classNamed(files, symbol.classId.asSingleFqName())
            is FirConstructorSymbol -> constructor(files, symbol)
            is FirCallableSymbol<*> -> callable(files, symbol)
            else -> null
        }
    }

    /**
     * [root]'s Kotlin sources, the JVM's of a multiplatform library's (`commonMain` and `jvmMain`, not `jsMain` or
     * `nativeMain`), each by the package its first lines declare, parsed only when a declaration is looked for in it.
     */
    private fun load(root: Path): Library = Library(
        Files.walk(root).use { paths -> paths.filter { it.toString().endsWith(".kt") }.sorted().toList() }
            .filter { path -> root.relativize(path).firstOrNull()?.toString().let { it == null || !it.endsWith("Main") || it == "commonMain" || it == "jvmMain" } }
            .map { Source(it, packageOf(it)) },
    )

    private fun classNamed(files: List<Source>, name: FqName): Pair<Path, KtDeclaration>? {
        // The platform's own (`actual class String`) over what all platforms share (`expect class String`).
        var shared: Pair<Path, KtDeclaration>? = null
        for (source in files) {
            if (!name.startsWith(source.packageName)) continue
            val (path, file) = source.path to source.file
            val found = file.collectDescendantsOfType<KtClassOrObject>().firstOrNull { it.fqName == name }
                ?: file.declarations.filterIsInstance<org.jetbrains.kotlin.psi.KtTypeAlias>().firstOrNull { it.fqName == name } ?: continue
            if (!found.hasModifier(org.jetbrains.kotlin.lexer.KtTokens.EXPECT_KEYWORD)) return path to found
            if (shared == null) shared = path to found
        }
        return shared
    }

    private fun constructor(files: List<Source>, symbol: FirConstructorSymbol): Pair<Path, KtDeclaration>? {
        val owner = symbol.callableId.classId ?: return null
        val (path, type) = classNamed(files, owner.asSingleFqName()) ?: return null
        val declared = (type as? KtClassOrObject ?: return path to type).let { listOfNotNull(it.primaryConstructor) + it.secondaryConstructors }
        val count = symbol.valueParameterSymbols.size
        return path to (declared.firstOrNull { it.valueParameters.size == count } ?: type)
    }

    private fun callable(files: List<Source>, symbol: FirCallableSymbol<*>): Pair<Path, KtDeclaration>? {
        val id = symbol.callableId ?: return null
        val name = id.callableName.asString()
        val candidates = ArrayList<Pair<Path, KtCallableDeclaration>>()
        val owner = id.classId
        if (owner != null) {
            val (path, found) = classNamed(files, owner.asSingleFqName()) ?: return null
            val type = found as? KtClassOrObject ?: return null
            type.declarations.filterIsInstance<KtCallableDeclaration>().filter { it.name == name }.forEach { candidates += path to it }
            type.primaryConstructorParameters.filter { it.name == name && it.hasValOrVar() }.forEach { candidates += path to it }
        } else {
            for (source in files) {
                if (source.packageName != id.packageName) continue
                val (path, file) = source.path to source.file
                file.declarations.filterIsInstance<KtCallableDeclaration>().filter { it.name == name }.forEach { candidates += path to it }
            }
        }
        val function = symbol is FirFunctionSymbol<*>
        val kind = candidates.filter { (_, d) -> if (function) d is KtNamedFunction else d is KtProperty || d is KtParameter }
        return kind.maxByOrNull { (_, d) -> agreement(symbol, d) } ?: candidates.firstOrNull()
    }

    /** How far [declaration] agrees with [symbol] in its receiver's and parameters' types: the most is the one. */
    private fun agreement(symbol: FirCallableSymbol<*>, declaration: KtCallableDeclaration): Int {
        // The platform's own (`actual`) over what all platforms share (`expect`).
        var score = if (declaration.hasModifier(org.jetbrains.kotlin.lexer.KtTokens.EXPECT_KEYWORD)) 0 else 1
        val receiver = symbol.resolvedReceiverType
        if ((receiver == null) == (declaration.receiverTypeReference == null)) score += 2
        if (receiver != null && declaration.receiverTypeReference?.let(::written) in forms(receiver)) score += 4
        if (symbol is FirFunctionSymbol<*>) {
            val parameters = symbol.valueParameterSymbols
            if (parameters.size == declaration.valueParameters.size) {
                score += 2
                for ((parameter, written) in parameters.zip(declaration.valueParameters)) {
                    if (!parameter.isVararg && written.typeReference?.let(::written) in forms(parameter.resolvedReturnType)) score++
                }
            }
        } else if (symbol is FirPropertySymbol && declaration is KtProperty && declaration.typeReference?.let(::written) in forms(symbol.resolvedReturnType)) {
            score++
        }
        return score
    }

    companion object {
        /** The carried library whose declarations [packageName] holds, with the dialect that carries it. */
        private fun carriedOf(packageName: FqName): Pair<KotlinDialect, String>? = KotlinDialects.all.firstNotNullOfOrNull { dialect ->
            dialect.carriedSources.entries.firstOrNull { (prefix, _) -> packageName == prefix || packageName.startsWith(prefix) }?.let { dialect to it.value }
        }

        /** The package [path], a Kotlin source, declares in its first lines (its root where it declares none). */
        private fun packageOf(path: Path): FqName {
            Files.newBufferedReader(path).use { reader ->
                for (line in generateSequence { reader.readLine() }.take(200)) {
                    val trimmed = line.trim()
                    if (trimmed.startsWith("package ")) return FqName(trimmed.removePrefix("package ").substringBefore(';').substringBefore("//").trim().replace("`", ""))
                    if (trimmed.startsWith("import ") || trimmed.startsWith("class ") || trimmed.startsWith("fun ") || trimmed.startsWith("public ")) break
                }
            }
            return FqName.ROOT
        }

        /** Whether [path] is a carried library's source, which opens read-only. */
        fun isLibrarySource(path: Path): Boolean = path.toAbsolutePath().normalize().startsWith(cache().toAbsolutePath().normalize())

        /** Where a library's sources are unpacked: the IDE's cache, `library-sources` in it. */
        internal fun sourcesCache(): Path = cache()

        /**
         * Where [library]'s sources are on disk: unpacked once from [dialect]'s resources into the cache, in a directory
         * named for their content, so a new build's sources never mix with an old one's. Null where it carries none.
         */
        @Synchronized
        fun root(library: String, dialect: KotlinDialect): Path? {
            val bytes = dialect.javaClass.getResourceAsStream("/ditto/ide/library-sources/$library.zip")?.use { it.readBytes() } ?: return null
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).take(8).joinToString("") { "%02x".format(it) }
            val directory = cache().resolve("$library-$digest")
            if (directory.isDirectory()) return directory
            Files.createDirectories(directory.parent)
            val making = Files.createTempDirectory(directory.parent, ".$library-")
            try {
                ZipInputStream(bytes.inputStream()).use { zip ->
                    generateSequence { zip.nextEntry }.filter { !it.isDirectory }.forEach { entry ->
                        val target = making.resolve(entry.name).normalize()
                        require(target.startsWith(making)) { "${entry.name} is outside its library" }
                        Files.createDirectories(target.parent)
                        Files.copy(zip, target)
                        // Library sources are read, never edited.
                        target.toFile().setReadOnly()
                    }
                }
                runCatching { Files.move(making, directory, StandardCopyOption.ATOMIC_MOVE) }
                    .onFailure { if (!directory.isDirectory()) throw it }
                // An earlier build's sources of the library are no longer read.
                Files.list(directory.parent).use { entries ->
                    entries.filter { it != directory && it.fileName.toString().matches(Regex("""${Regex.escape(library)}-[0-9a-f]{16}""")) }.toList()
                }.forEach { old -> runCatching { old.toFile().walkBottomUp().forEach { it.setWritable(true); it.delete() } } }
            } finally {
                if (Files.exists(making)) making.toFile().walkBottomUp().forEach { it.setWritable(true); it.delete() }
            }
            return directory
        }

        /** `library-sources` in the IDE's cache, with the install ([toolkit.files.Install.cache]). */
        private fun cache(): Path = toolkit.files.Install.cache(ditto.ide.LibrarySourcesPlace.NAME)

        /** The ways a declaration may write [type]: as it is, and by the alias it was written as (`Float3`). */
        private fun forms(type: ConeKotlinType): Set<String> = setOfNotNull(shown(type), type.abbreviatedType?.let(::shown))

        /** [type] as a declaration writes it, short names only: `Vector<Float,N>`. */
        internal fun shown(type: ConeKotlinType): String = when (type) {
            is ConeFlexibleType -> shown(type.lowerBound)
            is ConeClassLikeType -> type.lookupTag.classId.shortClassName.asString() +
                (if (type.typeArguments.isEmpty()) "" else type.typeArguments.joinToString(",", "<", ">") { argument ->
                    when (argument) {
                        is ConeStarProjection -> "*"
                        is ConeKotlinTypeProjection -> argument.kind.name.let { if (it == "IN") "in" else if (it == "OUT") "out" else "" } + shown(argument.type)
                        else -> argument.toString()
                    }
                })
            is ConeTypeParameterType -> type.lookupTag.name.asString()
            else -> type.toString()
        } + if (type.isMarkedNullable) "?" else ""

        /** A written type in [shown]'s form: no spaces, no package qualifiers. */
        internal fun written(type: KtTypeReference): String = type.text.replace(Regex("""\s+"""), "").replace(Regex("""(?<![\w.])(?:[a-z_]\w*\.)+(?=[A-Z])"""), "")
    }
}
