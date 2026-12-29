package ditto.ide.code.kotlin

import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirFile
import org.jetbrains.kotlin.fir.resolve.ScopeSession
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.psi.KtFile
import java.io.File
import java.nio.file.Path
import java.util.ServiceLoader

/**
 * A language written in Kotlin's grammar under a file extension of its own, which the IDE reads, colours, completes and
 * analyses as Kotlin, and which may be checked beyond Kotlin by its own compiler: a shading language whose programs are
 * Kotlin, or effects written as Kotlin scripts. The IDE knows none by name. A library adds one by listing its class in
 * `META-INF/services/ditto.ide.code.kotlin.KotlinDialect` on the IDE's class path; the IDE finds each as it starts
 * ([KotlinDialects]).
 */
interface KotlinDialect {
    /** The extensions its files are written with, without the dot (`msl`), lowercase. */
    val extensions: List<String>

    /**
     * Whether its files are Kotlin scripts (given to the compiler under Kotlin's script extension), else files of
     * declarations (given to it under their name without the extension).
     */
    val script: Boolean get() = false

    /** The name shown for a file of it where the IDE names a file's language (`MSL`). */
    val displayName: String get() = extensions.first().uppercase()

    /** The classes its code is analysed against, added to the classpath of the projects that use it ([usedBy]). */
    val library: List<File> get() = emptyList()

    /**
     * The libraries whose sources the IDE carries for it, by the package their declarations are in, each a zip of
     * `.kt` sources at `/ditto/ide/library-sources/<name>.zip` among the dialect's resources: going to one of their
     * declarations opens its source, read-only, and its documentation shows from it.
     */
    val carriedSources: Map<FqName, String> get() = emptyMap()

    /** Whether the Kotlin at [source] is in a project that uses it (its build applies its plugin), so is analysed with [library]. */
    fun usedBy(source: Path): Boolean = false

    /**
     * The other files [target], one of its own, is compiled with where it is in no module the IDE knows: what the host
     * that opened it says its compiler compiles with it, those it gives from memory ([ditto.ide.GivenSources]) by their paths
     * there. Empty where none.
     */
    fun loneModule(target: Path): List<Path> = emptyList()

    /** Whether [file], resolved to its supertypes in [session], declares code its own compiler checks ([problems]). */
    fun declares(session: FirSession, file: FirFile): Boolean = false

    /**
     * What its compiler finds wrong in [target], one of [files] (the module's files, resolved in [session] as the
     * compiler has them), beyond Kotlin's own errors; null where it could not check. Where [inKotlin], [target] is a
     * `.kt` file rather than one of its own.
     */
    fun problems(
        configuration: CompilerConfiguration, session: FirSession, scopeSession: ScopeSession, files: List<FirFile>, target: FirFile, inKotlin: Boolean,
    ): List<KotlinAnalysis.Diagnostic>? = null

    /**
     * Where the name at [offset] in [file] (whose source is [path]) goes beyond Kotlin's declarations: the file and the
     * offset there, as a binding to code in another language goes to what it binds. Null where it is Kotlin's to say.
     * [declaration] is the Kotlin declaration (or the element) the name resolves to, if any, and [pathOf] gives a module file's source.
     */
    fun definition(file: KtFile, path: Path, offset: Int, declaration: org.jetbrains.kotlin.com.intellij.psi.PsiElement?, pathOf: (KtFile) -> Path?): Pair<Path, Int>? = null
}

/** The [KotlinDialect]s on the IDE's class path, found once. */
object KotlinDialects {
    val all: List<KotlinDialect> by lazy { ServiceLoader.load(KotlinDialect::class.java, KotlinDialect::class.java.classLoader).toList() }

    /** The dialect whose files are named like [name] (`Blur.msl`), if any. */
    fun of(name: String): KotlinDialect? {
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension.isEmpty() || extension == "kt" || extension == "kts") return null
        return all.firstOrNull { extension in it.extensions }
    }

    /** Whether [name] is a file of a dialect of declarations, read with the module's Kotlin. */
    fun isDeclarations(name: String): Boolean = of(name)?.script == false

    /** Whether [name] is a file of a dialect of scripts. */
    fun isScript(name: String): Boolean = of(name)?.script == true

    /** The extensions of every dialect's files. */
    val extensions: List<String> get() = all.flatMap { it.extensions }

    /** The extensions of the files of declarations analysed together with a module's Kotlin. */
    val declarationExtensions: List<String> get() = all.filter { !it.script }.flatMap { it.extensions }
}
