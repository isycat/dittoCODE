package ditto.ide.gradle

import ditto.ide.code.kotlin.KotlinColouring
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * A build's model as far as its files say it without Gradle: until Gradle has read it, where Gradle can't, and where none
 * runs (a page). Its projects, by its settings
 * and its directories; their source sets, by their directories, targets, hierarchy and `dependsOn`; and the projects each
 * uses. Scripts are read as text, those of the plugins the build writes itself among them. Libraries are not found: each
 * source set says so ([GradleModel.Unread]), and is analysed as code of no build is ([KotlinColouring.platform]), whatever
 * its target.
 */
object GradleText {
    /** Where the libraries a build names are taken from. */
    @Volatile
    var libraries: BuildLibraries = FetchedLibraries

    fun read(root: Path, platform: GradleModel.Platform = KotlinColouring.platform, classpath: List<String> = KotlinColouring.classpath().map { it.toString() }): GradleModel {
        val build = TextBuild(root)
        // A build it includes is a build of its own, read beside it; its projects stand in for the libraries they are published as.
        val included = build.included.map { TextBuild(it) }
        val sets = TextSourceSets(build, included, platform, classpath).all()
        return GradleModel(root.toString(), "", (listOf(build) + included).flatMap { it.files }.map { it.toString() }, included.map { it.root.toString() }, sets, emptyList())
    }

    /** Whether a model depends on what a file named [name] holds. */
    fun reads(name: String): Boolean = name.endsWith(".gradle.kts") || name.endsWith(".gradle") || name.endsWith(".versions.toml")
}

/** A project of a build read as text: its [path] (`:core:ui`), its [directory], and its build [scripts], its own and those applied to it. */
internal class TextProject(val build: TextBuild, val path: String, val directory: Path) {
    val name: String get() = path.substringAfterLast(':').ifEmpty { build.name }

    private val own: List<BuildScriptText> = listOf("build.gradle.kts", "build.gradle", "${directory.name}.gradle.kts", "${directory.name}.gradle")
        .map(directory::resolve).firstOrNull { it.isRegularFile() }?.let { listOf(build.script(it)) }.orEmpty()

    /** The plugins it applies, by their ids, those applied by the build's own plugins among them. */
    val plugins = LinkedHashSet<String>()

    /** Those of them the build does not write itself. */
    val unwritten = LinkedHashSet<String>()

    val scripts: List<BuildScriptText> by lazy {
        val all = ArrayList<BuildScriptText>()
        fun add(script: BuildScriptText) {
            all += script
            for (id in appliedBy(script)) if (plugins.add(id)) (build.plugin(id) ?: emptyList<BuildScriptText>().also { unwritten += id }).forEach(::add)
            for (statement in script.statements) APPLIED_FILE.find(statement.head)?.let { found ->
                val file = build.path(found.groupValues[1], directory)
                if (file != null && file.isRegularFile()) add(build.script(file))
            }
        }
        // What the scripts of the projects above it say of those below them.
        for (above in build.above(path)) for (block in above.own.flatMap { it.blocks("allprojects") + it.blocks("subprojects") }) add(block)
        own.forEach(::add)
        own.flatMap { it.blocks("allprojects") }.forEach(::add)
        all
    }

    private fun appliedBy(script: BuildScriptText): List<String> {
        val declared = script.blocks("plugins").flatMap { it.statements }.filter { !NOT_APPLIED.containsMatchIn(it.head) }.mapNotNull { statement ->
            val head = statement.head
            KOTLIN_PLUGIN.find(head)?.let { return@mapNotNull "org.jetbrains.kotlin." + it.groupValues[1] }
            ALIAS.find(head)?.let { return@mapNotNull build.catalogPlugins[accessor(it.groupValues[1])] }
            if (head.startsWith("id")) BuildScriptText.strings(head).firstOrNull() else head.trim('`').takeIf { PLUGIN_NAME.matches(it) }
        }
        // `apply plugin: "x"`, `apply(plugin = "x")` and a plugin class' `pluginManager.apply("x")`.
        val applied = script.all().flatMap { statement -> APPLY.findAll(statement.head).map { it.groupValues[1] } }
        return declared + applied
    }

    private companion object {
        val NOT_APPLIED = Regex("""\bapply[ (]\s*false""")
        val KOTLIN_PLUGIN = Regex("""^kotlin\(\s*"([^"]+)"""")
        val ALIAS = Regex("""^alias\(\s*\w+\.plugins\.([\w.]+?)(?:\.asProvider\(\))?\s*\)""")
        val PLUGIN_NAME = Regex("""[\w.-]+""")
        val APPLY = Regex("""\bapply\s*\(?\s*(?:plugin\s*[:=]\s*)?["']([\w.-]+)["']""")
        val APPLIED_FILE = Regex("""^apply\s*\(?\s*from\s*[:=]\s*(.+?)\)?$""")
    }
}

/** How a catalog's alias is written in a script: `kotlin-multiplatform` as `kotlin.multiplatform`. */
private fun accessor(alias: String) = alias.replace('-', '.').replace('_', '.')

/** The build at [root], read as text: its projects, its version catalog and the plugins it writes. */
internal class TextBuild(val root: Path) {
    private val scripts = HashMap<Path, BuildScriptText>()

    fun script(file: Path): BuildScriptText = scripts.getOrPut(file) { BuildScriptText.of(runCatching { file.readText() }.getOrDefault("")) }

    /** The files read of it so far. */
    val files: List<Path> get() = scripts.keys.toList() + catalogs

    private val settings: BuildScriptText = GRADLE_SETTINGS.map(root::resolve).firstOrNull { it.isRegularFile() }?.let(::script) ?: BuildScriptText.of("")

    val name: String = settings.statements.firstNotNullOfOrNull { ROOT_NAME.find(it.head)?.groupValues?.get(1) } ?: root.fileName?.toString().orEmpty()

    /** The builds it includes, and its `buildSrc`. */
    val included: List<Path> = (
        settings.all().filter { INCLUDE_BUILD.containsMatchIn(it.head) }.flatMap { BuildScriptText.strings(it.head).take(1) }.map { root.resolve(it).normalize() }.toList() + listOf(root.resolve("buildSrc"))
        ).filter { it != root && it.isDirectory() }.distinct()

    /** Where the build's catalogs say what an accessor stands for: a plugin's id, a library's `group:name:version`, its version empty where none is said, and a bundle's of them. */
    val catalogPlugins = HashMap<String, String>()
    val catalogLibraries = HashMap<String, String>()
    val catalogBundles = HashMap<String, List<String>>()
    val catalogVersions = HashMap<String, String>()

    /** The version of Compose Multiplatform's plugin, which its `compose.` accessors stand for libraries of; empty where none is said. */
    val compose: String get() = composeVersion ?: writtenCompose.orEmpty()

    /** The Kotlin it is compiled with (`2.4`), where a catalog or a script says: a plugin's version is no other's. */
    val kotlin: String? get() = kotlinVersion ?: writtenKotlin

    private val catalogs: List<Path>
    private var kotlinVersion: String? = null
    private var composeVersion: String? = null
    private val writtenCompose: String? by lazy { written(COMPOSE_VERSION) }
    private val writtenKotlin: String? by lazy { written(KOTLIN_VERSION) }

    /** What [version] finds first in the settings or a script. */
    private fun written(version: Regex): String? =
        (listOf(settings) + scripts.values.toList() + BUILD_SCRIPTS.map(root::resolve).filter { it.isRegularFile() }.map(::script))
            .firstNotNullOfOrNull { script -> script.all().firstNotNullOfOrNull { version.find(it.head) } }?.groupValues?.get(1)

    init {
        catalogs = runCatching { Files.list(root.resolve("gradle")).use { list -> list.filter { it.name.endsWith(".versions.toml") }.sorted().toList() } }.getOrDefault(emptyList())
        for (file in catalogs) catalog(runCatching { file.readText() }.getOrDefault(""))
    }

    private fun catalog(text: String) {
        var table = ""
        val versions = HashMap<String, String>()
        // A list goes on over lines (a bundle's).
        for (written in LIST.replace(text) { it.value.replace('\n', ' ') }.lineSequence()) {
            val line = written.trim()
            if (line.startsWith('[')) table = line.trim('[', ']', ' ')
            val alias = line.substringBefore('=').trim().trim('"').takeIf { it.isNotEmpty() && '=' in line && !line.startsWith('#') } ?: continue
            val value = line.substringAfter('=').trim()
            fun of(key: String) = Regex("""\b$key\s*=\s*["']([^"']+)""").find(value)?.groupValues?.get(1)
            val short = value.takeIf { it.startsWith('"') || it.startsWith('\'') }?.drop(1)?.takeWhile { it != '"' && it != '\'' }
            fun version() = Regex("""version\.ref\s*=\s*["']([^"']+)""").find(value)?.groupValues?.get(1)?.let(versions::get) ?: of("version") ?: of("strictly") ?: of("require")
            when (table) {
                "versions" -> (short ?: of("strictly") ?: of("require") ?: of("prefer"))?.let {
                    versions[alias] = it
                    catalogVersions[accessor(alias)] = it
                }
                "plugins" -> (of("id") ?: short?.substringBefore(':'))?.let { id ->
                    catalogPlugins[accessor(alias)] = id
                    val version = version() ?: short?.substringAfter(':')
                    if (id == "org.jetbrains.compose" && version != null) composeVersion = version
                    if (id.startsWith("org.jetbrains.kotlin.") && version != null) VERSION.find(version)?.let { kotlinVersion = it.value }
                }
                "libraries" -> ((of("module") ?: of("group")?.let { group -> of("name")?.let { "$group:$it" } })?.let { "$it:${version().orEmpty()}" } ?: short?.takeIf { it.count { c -> c == ':' } == 2 })
                    ?.let { catalogLibraries[accessor(alias)] = it }
                "bundles" -> catalogBundles[accessor(alias)] = BuildScriptText.strings(value).map(::accessor)
            }
        }
    }

    /** The projects its settings name, and every other directory with a build script: settings may name them by code. */
    val projects: Map<String, TextProject> = LinkedHashMap<String, TextProject>().also { projects ->
        val directories = LinkedHashMap<String, Path>()
        directories[":"] = root
        for (statement in settings.all()) {
            if (!INCLUDE.containsMatchIn(statement.head)) continue
            for (path in BuildScriptText.strings(statement.head)) {
                // Each project above it is one too.
                var above = ""
                for (part in path.split(':', '/').filter { it.isNotEmpty() }) {
                    val outer = above.ifEmpty { ":" }
                    above += ":$part"
                    directories.getOrPut(above) { directories.getValue(outer).resolve(part) }
                }
            }
        }
        for (statement in settings.all()) {
            val (_, path, at) = PROJECT_DIRECTORY.find(statement.head)?.groupValues ?: continue
            val directory = path(at, root) ?: continue
            val before = directories[path] ?: continue
            for ((below, was) in directories.toList()) if (below == path || below.startsWith("$path:")) directories[below] = directory.resolve(before.relativize(was)).normalize()
        }
        val known = directories.values.toHashSet()
        fun look(directory: Path, path: String) {
            for (child in directoriesIn(directory)) {
                if (child in included || child.name == "src" || GRADLE_SETTINGS.any { child.resolve(it).isRegularFile() }) continue
                val below = "$path:${child.name}"
                if (child !in known && below !in directories && BUILD_SCRIPTS.any { child.resolve(it).isRegularFile() }) directories[below] = child
                look(child, below)
            }
        }
        look(root, "")
        for ((path, directory) in directories) projects[path] = TextProject(this, path, directory)
    }

    /** The projects above the one at [path], outermost first. */
    fun above(path: String): List<TextProject> {
        if (path == ":") return emptyList()
        val parts = path.split(':').drop(1).dropLast(1)
        return (listOf(":") + parts.indices.map { ":" + parts.take(it + 1).joinToString(":") }).mapNotNull(projects::get)
    }

    /** The scripts of the plugin [id], where the build, its `buildSrc` or a build it includes writes it: a script of its own, or its class' code. Null where none does. */
    fun plugin(id: String): List<BuildScriptText>? = written[id]

    private val written: Map<String, List<BuildScriptText>> by lazy {
        val found = HashMap<String, List<BuildScriptText>>()
        val classes = HashMap<String, Path>()
        val ids = ArrayList<Pair<String, String>>()
        for (build in included) {
            fun look(directory: Path, inside: Boolean) {
                val files = runCatching { Files.list(directory).use { it.sorted().toList() } }.getOrDefault(emptyList())
                for (file in files) when {
                    file.isDirectory() -> if (!BuildFiles.isMade(file.name)) look(file, inside || file.name == "src")
                    inside && (file.name.endsWith(".gradle.kts") || file.name.endsWith(".gradle")) -> {
                        val name = file.name.removeSuffix(".kts").removeSuffix(".gradle")
                        // A precompiled script's plugin is named by its package too.
                        val inPackage = runCatching { file.readText() }.getOrDefault("").lineSequence().firstOrNull { it.startsWith("package ") }?.removePrefix("package ")?.trim()
                        found[if (inPackage == null) name else "$inPackage.$name"] = listOf(script(file))
                    }
                    inside && file.name.endsWith(".kt") -> classes[file.name.removeSuffix(".kt")] = file
                    !inside && file.name in BUILD_SCRIPTS -> for (statement in script(file).all()) {
                        val text = statement.statements.map { it.head }
                        val named = text.firstNotNullOfOrNull { PLUGIN_ID.find(it) }?.groupValues?.get(1) ?: continue
                        val by = text.firstNotNullOfOrNull { PLUGIN_CLASS.find(it) }?.groupValues?.get(1) ?: continue
                        ids += (catalogPlugins[accessor(named.removePrefix("libs.plugins.").substringBefore(".get()"))] ?: named.trim('"', '\'')) to by.substringAfterLast('.')
                    }
                }
            }
            look(build, false)
        }
        for ((id, by) in ids) classes[by]?.let { found[id] = listOf(script(it)) }
        found
    }

    /** The path [written] in a script of the project at [directory], or null where it is worked out by code. */
    fun path(written: String, directory: Path): Path? {
        PROJECT_PATH.find(written)?.let { found -> return projects[found.groupValues[1]]?.let { path(written.substring(found.range.last + 1), it.directory) } }
        val string = STRING.find(written)?.groupValues?.get(1) ?: return null
        val inRoot = ROOT_IN_CODE.containsMatchIn(written.substringBefore(string))
        val put = string.replace(ROOT_IN_STRING, "$root/").replace(DIRECTORY_IN_STRING, "$directory/")
        if ('$' in put || GENERATED.containsMatchIn(put)) return null
        return runCatching { (if (inRoot) root else directory).resolve(put).normalize() }.getOrNull()
    }

    private companion object {
        val ROOT_NAME = Regex("""^rootProject\.name\s*=\s*["']([^"']+)""")
        val INCLUDE = Regex("""(?:^|[^\w.])include\b""")
        val INCLUDE_BUILD = Regex("""\bincludeBuild\b""")
        val PROJECT_DIRECTORY = Regex("""project\(\s*["']([^"']+)["']\s*\)\.projectDir\s*=\s*(.+)""")
        val LIST = Regex("""=\s*\[[^\]]*\]""")
        val VERSION = Regex("""^\d+\.\d+""")
        val COMPOSE_VERSION = Regex("""["']org\.jetbrains\.compose["']\s*\)?\s*\.?version\s*\(?\s*["']([^"'$]+)""")
        val KOTLIN_VERSION = Regex("""\bkotlin\b.*\bversion\s*\(?\s*["'](\d+\.\d+)""")
        val PROJECT_PATH = Regex("""\bproject\(\s*["'](:[^"']*)["']\s*\)""")
        val STRING = Regex("""["']([^"']+)["']""")
        val PLUGIN_ID = Regex("""^id\s*=\s*(.+)""")
        val PLUGIN_CLASS = Regex("""^implementationClass\s*=\s*["']([^"']+)""")
        val ROOT_IN_CODE = Regex("""\b(rootDir|rootProject|settingsDir)\b""")
        val ROOT_IN_STRING = Regex("""\$\{?(rootDir|rootProject\.projectDir|rootProject\.rootDir|settingsDir)(\.\w+)?\}?/?""")
        val DIRECTORY_IN_STRING = Regex("""\$\{?(project\.)?projectDir(\.\w+)?\}?/?""")
        val GENERATED = Regex("""(^|/)build/""")
        val BUILD_SCRIPTS = listOf("build.gradle.kts", "build.gradle")
    }
}

/** The directories in [directory] that may hold a build's code, in their order. */
internal fun directoriesIn(directory: Path): List<Path> = runCatching {
    Files.list(directory).use { list -> list.filter { it.isDirectory() && !it.name.startsWith('.') && !BuildFiles.isMade(it.name) }.sorted().toList() }
}.getOrDefault(emptyList())
