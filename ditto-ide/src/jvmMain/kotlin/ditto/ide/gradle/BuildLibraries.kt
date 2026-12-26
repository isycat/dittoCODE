package ditto.ide.gradle

import ditto.ide.code.kotlin.KotlinColouring
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * Where the libraries come from that a build known by its files' text names ([GradleText]), as no Gradle says which files
 * they are. A library is written `group:name:version`, a module of libraries `group:name`.
 */
interface BuildLibraries {
    /** The versions of [module] there are here; empty where there is none. */
    fun versions(module: String): List<String>

    /** The libraries [library] itself gives its users. */
    fun uses(library: String): List<String>

    /** The files [library]'s declarations are read from; empty where they can't be had. */
    fun files(library: String): List<String>

    /** Told that the files of all of [libraries] are read next: what has to fetch them can do so at once. */
    fun ready(libraries: List<String>) {}

    companion object {
        /** Stands for a library that a build uses and whose name its files' text doesn't tell. */
        internal const val UNNAMED = ""

        /** A version's numbers, by which versions are ordered. */
        private fun numbers(version: String): List<Int> = version.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }

        internal val ORDER: Comparator<String> = Comparator<String> { a, b ->
            val (left, right) = numbers(a) to numbers(b)
            (0 until maxOf(left.size, right.size)).firstNotNullOfOrNull { i -> compareValues(left.getOrElse(i) { 0 }, right.getOrElse(i) { 0 }).takeIf { it != 0 } } ?: 0
        }.thenByDescending { '-' in it }.thenComparing(naturalOrder())

        /**
         * The version of [held] nearest to [wanted], the newest where none is wanted: itself; else of its own minor version;
         * else the next later one of its major version, as what is later has what was there before; else the last before it.
         */
        fun nearest(held: List<String>, wanted: String): String? {
            if (wanted in held) return wanted
            val sorted = held.sortedWith(ORDER)
            if (wanted.isEmpty()) return sorted.lastOrNull()
            val of = numbers(wanted)
            fun same(count: Int) = sorted.filter { numbers(it).take(count) == of.take(count) }
            fun next(among: List<String>) = among.firstOrNull { ORDER.compare(it, wanted) >= 0 }
            return same(2).let { next(it) ?: it.lastOrNull() } ?: next(same(1)) ?: sorted.lastOrNull { ORDER.compare(it, wanted) < 0 } ?: sorted.firstOrNull()
        }
    }
}

/** The libraries of [named] there are here, with all they give their users, each once: in its newest version asked for, as Gradle picks it. */
internal fun BuildLibraries.resolved(named: Collection<String>): List<String> {
    val picked = LinkedHashMap<String, String>()
    val waiting = ArrayDeque(named)
    while (waiting.isNotEmpty()) {
        val library = waiting.removeFirst()
        if (library == BuildLibraries.UNNAMED) continue
        val module = library.substringBeforeLast(':')
        val version = BuildLibraries.nearest(versions(module), library.substringAfterLast(':')) ?: continue
        val before = picked[module]
        if (before != null && BuildLibraries.ORDER.compare(before, version) >= 0) continue
        picked[module] = version
        waiting += uses("$module:$version")
    }
    return picked.map { (module, version) -> "$module:$version" }
}

/** What [named] is analysed with, found as it is first read: only the libraries of the code that is looked at are fetched. */
internal class LaterClasspath(private val before: List<String>, private val named: Collection<String>, private val libraries: BuildLibraries) : AbstractList<String>() {
    private val resolved by lazy { libraries.resolved(named) }
    private val all by lazy { (before + resolved.also(libraries::ready).flatMap(libraries::files)).distinct() }

    /** Says of the library [file] is read from that it is another version than the build names; null where it is that, or none is named. */
    fun otherVersion(file: String): String? {
        // Written with either separator on Windows; what follows the library's own path is inside it.
        val path = file.replace('\\', '/')
        val library = resolved.firstOrNull { library ->
            libraries.files(library).map { it.replace('\\', '/') }.any { path.startsWith(it) && (path.length == it.length || path[it.length] in "/!") }
        } ?: return null
        val (_, name, version) = library.split(':')
        val asked = named.filter { it.substringBeforeLast(':') == library.substringBeforeLast(':') }.map { it.substringAfterLast(':') }.filter { it.isNotEmpty() }.maxWithOrNull(BuildLibraries.ORDER) ?: return null
        // One held that another library asked a later version of is what Gradle would take too.
        return if (asked == version || version.startsWith("$asked.") || asked in libraries.versions(library.substringBeforeLast(':'))) null else "$name $version, the build names $asked"
    }

    /** Whether every library named is here in the very version named (`2.4` is any of it), or in one that another of them asks for. */
    val isWhole: Boolean by lazy {
        val versions = resolved.associate { it.substringBeforeLast(':') to it.substringAfterLast(':') }
        named.all { library ->
            val version = library.substringAfterLast(':')
            library != BuildLibraries.UNNAMED && versions[library.substringBeforeLast(':')].let { it != null && (it == version || it.startsWith("$version.") || version in libraries.versions(library.substringBeforeLast(':'))) }
        } && resolved.all { libraries.files(it).isNotEmpty() }
    }
    override val size: Int get() = all.size
    override fun get(index: Int): String = all[index]
}

/** The libraries Gradle's builds fetched to this computer before, for code of Java's platform: what a build names it mostly has here. */
internal object FetchedLibraries : BuildLibraries {
    private val directory: Path by lazy {
        Path.of(System.getenv("GRADLE_USER_HOME") ?: "${System.getProperty("user.home")}/.gradle").resolve("caches/modules-2/files-2.1")
    }

    /** The names a module's library for Java is published under, by the target it was compiled as. */
    private val VARIANTS = listOf("", "-jvm", "-desktop")

    override fun versions(module: String): List<String> =
        if (!KotlinColouring.platform.jvm) emptyList() else VARIANTS.flatMap { variant -> directoriesOf(directory.resolve(module.replace(':', '/') + variant)).map { it.name } }
            .distinct().filter { files("$module:$it").isNotEmpty() }

    override fun files(library: String): List<String> {
        val (group, name, version) = library.split(':')
        return VARIANTS.firstNotNullOfOrNull { variant -> held("$group/$name$variant/$version", "$name$variant-$version.jar") }?.let { listOf(it.toString()) }.orEmpty()
    }

    override fun uses(library: String): List<String> {
        val (group, name, version) = library.split(':')
        val pom = VARIANTS.reversed().firstNotNullOfOrNull { variant -> held("$group/$name$variant/$version", "$name$variant-$version.pom") } ?: return emptyList()
        val text = runCatching { pom.readText() }.getOrDefault("").substringAfterLast("</dependencyManagement>")
        return DEPENDENCY.findAll(text).mapNotNull { found ->
            fun of(tag: String) = Regex("<$tag>([^<$]*)</$tag>").find(found.value)?.groupValues?.get(1)?.trim()
            if (of("scope").let { it != null && it != "compile" }) return@mapNotNull null
            val used = of("artifactId") ?: return@mapNotNull null
            "${of("groupId") ?: return@mapNotNull null}:${VARIANTS.firstOrNull { it.isNotEmpty() && used.endsWith(it) }?.let(used::removeSuffix) ?: used}:${of("version").orEmpty().trim('[', ']')}"
        }.toList()
    }

    /** The file called [name] of the module kept in [at], each of whose files lies in a directory named by its hash. */
    private fun held(at: String, name: String): Path? = directoriesOf(directory.resolve(at)).map { it.resolve(name) }.firstOrNull { it.exists() }

    private fun directoriesOf(at: Path): List<Path> =
        if (!at.isDirectory()) emptyList() else runCatching { Files.list(at).use { list -> list.filter { it.isDirectory() }.toList() } }.getOrDefault(emptyList())

    private val DEPENDENCY = Regex("<dependency>.*?</dependency>", RegexOption.DOT_MATCHES_ALL)
}
