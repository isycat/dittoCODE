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

    /** The files of [library] in that exact version without listing all [versions], or null to fall back to [versions]. */
    fun exactFiles(library: String): List<String>? = null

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

/**
 * The libraries of what a build names that there are here, with all they give their users, each once: in its newest version
 * asked for, as Gradle picks it.
 */
internal class ResolvedLibraries(named: Collection<String>, libraries: BuildLibraries) {
    private val picked = LinkedHashMap<String, String>()
    private val others = HashSet<String>()

    /** Whether each one asked for is here, in some version. */
    var isWhole = true
        private set

    init {
        val versionsByModule = HashMap<String, List<String>>()
        val waiting = ArrayDeque(named.map { it to false })
        while (waiting.isNotEmpty()) {
            val (library, other) = waiting.removeFirst()
            val module = library.substringBeforeLast(':')
            val asked = library.substringAfterLast(':')
            val version = when {
                library == BuildLibraries.UNNAMED -> null
                asked.isNotEmpty() && libraries.exactFiles(library) != null -> asked
                else -> BuildLibraries.nearest(versionsByModule.getOrPut(module) { libraries.versions(module) }, asked)
            }
            if (version == null) {
                isWhole = false
                continue
            }
            // `2.4` is any of it. What another version uses may be other than what the one asked for does.
            val isOther = other || version != asked && !version.startsWith("$asked.")
            val before = picked[module]
            if (before != null && BuildLibraries.ORDER.compare(before, version) >= 0) {
                if (before == version && isOther) others += module
                continue
            }
            picked[module] = version
            if (isOther) others += module else others -= module
            libraries.uses("$module:$version").mapTo(waiting) { it to isOther }
        }
    }

    /** Each as `group:name:version`. */
    val all: List<String> = picked.map { (module, version) -> "$module:$version" }

    /** Whether [library] is here in another version than its users ask for. */
    fun isOther(library: String) = library.substringBeforeLast(':') in others
}

/** What [named] is analysed with, found as it is first read: only the libraries of the code that is looked at are fetched. */
internal class LaterClasspath(private val before: List<String>, private val named: Collection<String>, private val libraries: BuildLibraries) : AbstractList<String>() {
    private val resolved by lazy { ResolvedLibraries(named, libraries) }
    private val files by lazy { resolved.all.also(libraries::ready).associateWith(libraries::files) }
    private val all by lazy { (before + files.values.flatten()).distinct() }
    override val size: Int get() = all.size
    override fun get(index: Int): String = all[index]

    /** Whether every library the code uses is here in the version asked for, with all they use. */
    val isWhole: Boolean by lazy { resolved.isWhole && files.all { (library, files) -> files.isNotEmpty() && !resolved.isOther(library) } }

    /** Whether [file] is of a library that is here in another version than asked for. */
    fun isOther(file: String): Boolean = libraryOf(file)?.let(resolved::isOther) ?: false

    /** Says of the library [file] is read from that it is another version than the build names; null where it is that, or none is named. */
    fun otherVersion(file: String): String? {
        val library = libraryOf(file)?.takeIf(resolved::isOther) ?: return null
        val (_, name, version) = library.split(':')
        val asked = named.filter { it.substringBeforeLast(':') == library.substringBeforeLast(':') }.map { it.substringAfterLast(':') }.filter { it.isNotEmpty() && it != version }.maxWithOrNull(BuildLibraries.ORDER) ?: return null
        return "$name $version, the build names $asked"
    }

    private fun libraryOf(file: String): String? {
        // Written with either separator on Windows; what follows the library's own path is inside it.
        val path = file.replace('\\', '/')
        return files.entries.firstOrNull { (_, own) -> own.map { it.replace('\\', '/') }.any { path.startsWith(it) && (path.length == it.length || path[it.length] in "/!") } }?.key
    }
}

/**
 * Memoizes [delegate]'s [versions], [uses] and [files] lookups across all source sets of one [GradleText] model,
 * avoiding repeated filesystem scans and POM reads when dozens of source sets share transitive dependencies.
 */
internal class CachedBuildLibraries(private val delegate: BuildLibraries) : BuildLibraries {
    private val versionsCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
    private val usesCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
    private val filesCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    override fun versions(module: String): List<String> = versionsCache.computeIfAbsent(module, delegate::versions)

    override fun uses(library: String): List<String> = usesCache.computeIfAbsent(library, delegate::uses)

    override fun files(library: String): List<String> = filesCache.computeIfAbsent(library, delegate::files)

    override fun exactFiles(library: String): List<String>? {
        filesCache[library]?.let { return it.takeIf { it.isNotEmpty() } }
        val found = delegate.exactFiles(library) ?: return null
        filesCache.putIfAbsent(library, found)
        return found
    }

    override fun ready(libraries: List<String>) {
        // A provider that fetches files lazily in ready() may now return non-empty results for previously empty entries.
        for (library in libraries) if (filesCache[library]?.isEmpty() == true) filesCache.remove(library)
        delegate.ready(libraries)
    }
}

/** The libraries Gradle's builds fetched to this computer before, for code of Java's platform: what a build names it mostly has here. */
internal object FetchedLibraries : BuildLibraries {
    private val directory: Path by lazy {
        Path.of(System.getenv("GRADLE_USER_HOME") ?: "${System.getProperty("user.home")}/.gradle").resolve("caches/modules-2/files-2.1")
    }

    /** The names a module's library for Java is published under, by the target it was compiled as. */
    private val VARIANTS = listOf("", "-jvm", "-desktop")

    override fun versions(module: String): List<String> {
        if (!KotlinColouring.platform.jvm) return emptyList()
        val group = module.substringBefore(':')
        val name = module.substringAfter(':')
        val found = LinkedHashSet<String>()
        for (variant in VARIANTS) {
            for (dir in directoriesOf(directory.resolve("$group/$name$variant"))) {
                val version = dir.name
                if (version !in found && heldIn(dir, "$name$variant-$version.jar") != null) found += version
            }
        }
        return found.toList()
    }

    override fun files(library: String): List<String> {
        val (group, name, version) = library.split(':')
        return VARIANTS.firstNotNullOfOrNull { variant -> held("$group/$name$variant/$version", "$name$variant-$version.jar") }?.let { listOf(it.toString()) }.orEmpty()
    }

    override fun exactFiles(library: String): List<String>? =
        if (!KotlinColouring.platform.jvm) null else files(library).takeIf { it.isNotEmpty() }

    override fun uses(library: String): List<String> {
        val (group, name, version) = library.split(':')
        // Its annotations are of the framework that runs the tests, whose part of it Kotlin's plugin adds: which one isn't known.
        val framework = if (library.startsWith("$KOTLIN_TEST:")) listOf("-junit5", "-junit").map { "$KOTLIN_TEST$it:$version" } else emptyList()
        val pom = VARIANTS.reversed().firstNotNullOfOrNull { variant -> held("$group/$name$variant/$version", "$name$variant-$version.pom") } ?: return framework
        val text = runCatching { pom.readText() }.getOrDefault("").substringAfterLast("</dependencyManagement>")
        return framework + DEPENDENCY.findAll(text).mapNotNull { found ->
            val block = found.value
            val scope = SCOPE.find(block)?.groupValues?.get(1)?.trim()
            if (scope != null && scope != "compile") return@mapNotNull null
            val used = ARTIFACT_ID.find(block)?.groupValues?.get(1)?.trim() ?: return@mapNotNull null
            val groupId = GROUP_ID.find(block)?.groupValues?.get(1)?.trim() ?: return@mapNotNull null
            val ver = VERSION.find(block)?.groupValues?.get(1)?.trim().orEmpty().trim('[', ']')
            "$groupId:${VARIANTS.firstOrNull { it.isNotEmpty() && used.endsWith(it) }?.let(used::removeSuffix) ?: used}:$ver"
        }.toList()
    }

    /** The file called [name] of the module kept in [at], each of whose files lies in a directory named by its hash. */
    private fun held(at: String, name: String): Path? = heldIn(directory.resolve(at), name)

    private fun heldIn(at: Path, name: String): Path? = directoriesOf(at).map { it.resolve(name) }.firstOrNull { it.exists() }

    private fun directoriesOf(at: Path): List<Path> =
        if (!at.isDirectory()) emptyList() else runCatching { Files.list(at).use { list -> list.filter { it.isDirectory() }.toList() } }.getOrDefault(emptyList())

    private const val KOTLIN_TEST = "org.jetbrains.kotlin:kotlin-test"
    private val DEPENDENCY = Regex("<dependency>.*?</dependency>", RegexOption.DOT_MATCHES_ALL)
    private val SCOPE = Regex("<scope>([^<$]*)</scope>")
    private val ARTIFACT_ID = Regex("<artifactId>([^<$]*)</artifactId>")
    private val GROUP_ID = Regex("<groupId>([^<$]*)</groupId>")
    private val VERSION = Regex("<version>([^<$]*)</version>")
}
