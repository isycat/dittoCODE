package ditto.ide.textmate

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * The TextMate grammars code is coloured with under a VS Code theme, found as VS Code finds its own: each from an
 * extension's `package.json` (`contributes.grammars`: its language, scope, file, injections and embedded languages).
 * The person's own VS Code comes first, its built-in grammars and the extensions they installed, so code looks as it
 * does there; The IDE's bundled grammars (VS Code's own, and the Kotlin and Slang extensions') stand in where there is
 * no VS Code.
 */
class Grammars private constructor(private val entries: Map<String, Entry>, private val languages: Map<String, String>, private val injectionsTo: Map<String, List<String>>) {
    /** A grammar: where it is read from, and the language ids its embedded scopes stand for. */
    class Entry(val scope: String, val read: () -> String, val fileName: String, val embedded: Map<String, String>, val source: String)

    /** The scope of [language]'s grammar (`kotlin` → `source.kotlin`), or null where none is known. */
    fun scopeOf(language: String): String? = languages[language]

    fun entry(scope: String): Entry? = entries[scope]

    /** The scopes of the grammars that inject themselves into [scope]'s. */
    fun injectionsOf(scope: String): List<String> = injectionsTo[scope].orEmpty()

    /** A registry reading these grammars, its tokens styled by [theme]. */
    fun registry(theme: TextMateTheme): Registry = Registry(theme, ::raw, { injectionsTo[it].orEmpty() })

    // Each grammar as read, once for every registry: grammars only read what they are given. One that would not read is
    // tried again the next time it is wanted, as a file being written at that moment reads later.
    private val parsed = java.util.concurrent.ConcurrentHashMap<String, Map<String, Any?>>()

    /** [scope]'s grammar as read from its file, or null where there is none or it will not read. */
    fun raw(scope: String): Map<String, Any?>? {
        parsed[scope]?.let { return it }
        val entry = entries[scope] ?: return null
        val read = runCatching { RawData.parse(entry.read(), entry.fileName) }.getOrNull() ?: return null
        return parsed.putIfAbsent(scope, read) ?: read
    }

    /** [language]'s grammar in [registry], its embedded languages numbered as VS Code numbers them, or null. */
    fun grammar(registry: Registry, language: String): Grammar? {
        val scope = languages[language] ?: return null
        var id = 2
        val embedded = entries[scope]?.embedded.orEmpty().keys.associateWith { id++ }
        return registry.grammar(scope, 1, embedded)
    }

    companion object {
        /** The bundled grammars, then those of the person's VS Code over them. */
        val installed: Grammars by lazy { load(listOfNotNull(bundled()) + vsCodeExtensionDirectories()) }

        /** Grammars from these extension directories, later ones over earlier ones, as VS Code lets an extension override a built-in. */
        fun load(sources: List<ExtensionSource>): Grammars {
            val entries = LinkedHashMap<String, Entry>()
            val languages = LinkedHashMap<String, String>()
            val injections = LinkedHashMap<String, MutableList<String>>()
            for (source in sources) {
                for (extension in source.extensions()) {
                    @Suppress("UNCHECKED_CAST")
                    val manifest = runCatching { RawData.json(extension.manifest()) as Map<String, Any?> }.getOrNull() ?: continue
                    @Suppress("UNCHECKED_CAST")
                    val contributes = manifest["contributes"] as? Map<String, Any?> ?: continue
                    @Suppress("UNCHECKED_CAST")
                    for (grammar in (contributes["grammars"] as? List<Map<String, Any?>>).orEmpty()) {
                        val scope = grammar["scopeName"] as? String ?: continue
                        val path = grammar["path"] as? String ?: continue
                        if (!extension.has(path)) continue
                        @Suppress("UNCHECKED_CAST")
                        entries[scope] = Entry(scope, { extension.read(path) }, path.substringAfterLast('/'), (grammar["embeddedLanguages"] as? Map<String, String>).orEmpty(), source.name)
                        (grammar["language"] as? String)?.let { language -> if (languages[language] == null || source.overrides) languages[language] = scope }
                        @Suppress("UNCHECKED_CAST")
                        for (target in (grammar["injectTo"] as? List<String>).orEmpty()) injections.getOrPut(target) { ArrayList() }.let { if (scope !in it) it += scope }
                    }
                }
            }
            return Grammars(entries, languages, injections)
        }

        /** The IDE's own copies of the grammars it colours its languages with. */
        fun bundled(): ExtensionSource = ResourceSource

        /** Orders directory names by the version at their end, as `kotlin-1.7.1` before `kotlin-1.10.0`. */
        private val VERSION_ORDER: Comparator<String> = Comparator { a, b ->
            val va = Regex("""(\d+(?:\.\d+)+)""").findAll(a).lastOrNull()?.value?.split('.')?.map { it.toInt() }.orEmpty()
            val vb = Regex("""(\d+(?:\.\d+)+)""").findAll(b).lastOrNull()?.value?.split('.')?.map { it.toInt() }.orEmpty()
            for (i in 0 until maxOf(va.size, vb.size)) {
                val c = va.getOrElse(i) { 0 }.compareTo(vb.getOrElse(i) { 0 })
                if (c != 0) return@Comparator c
            }
            0
        }

        /** The person's VS Code: its built-in extensions and those they installed, where VS Code is found. */
        fun vsCodeExtensionDirectories(): List<ExtensionSource> {
            val out = ArrayList<ExtensionSource>()
            VsCodeInstall.find()?.let { app -> out += DirectorySource("VS Code ${app.version}", app.extensions) }
            VsCodeInstall.userExtensions()?.let { out += DirectorySource("VS Code extensions", it) }
            return out
        }
    }

    /** Somewhere extensions are found. */
    interface ExtensionSource {
        val name: String

        /** Whether its grammars name languages over earlier sources' grammars for them. */
        val overrides: Boolean get() = true

        fun extensions(): List<Extension>
    }

    /** One extension: its manifest and its files. */
    interface Extension {
        fun manifest(): String
        fun has(path: String): Boolean
        fun read(path: String): String
    }

    private class DirectorySource(override val name: String, private val directory: Path) : ExtensionSource {
        override fun extensions(): List<Extension> {
            if (!directory.isDirectory()) return emptyList()
            // Several versions of one extension: the newest, as VS Code runs it.
            val all = directory.listDirectoryEntries().filter { it.isDirectory() && it.resolve("package.json").exists() }
            val newest = all.groupBy { it.name.substringBeforeLast('-').takeIf { _ -> Regex("""-\d+\.\d+""").containsMatchIn(it.name) } ?: it.name }
                .values.map { versions -> versions.maxWith(compareBy(VERSION_ORDER) { it.name }) }
            return newest.map { dir ->
                object : Extension {
                    override fun manifest() = dir.resolve("package.json").readText()
                    override fun has(path: String) = dir.resolve(path).normalize().exists()
                    override fun read(path: String) = dir.resolve(path).normalize().readText()
                }
            }
        }
    }

    private object ResourceSource : ExtensionSource {
        override val name = "ditto"
        override val overrides = false
        private const val ROOT = "/ditto/ide/grammars/"

        override fun extensions(): List<Extension> {
            val index = Grammars::class.java.getResourceAsStream(ROOT + "index.txt")?.bufferedReader()?.readLines().orEmpty().filter { it.isNotBlank() }
            return index.map { directory ->
                object : Extension {
                    override fun manifest() = text("$directory/package.json")!!
                    override fun has(path: String) = Grammars::class.java.getResource(ROOT + "$directory/" + clean(path)) != null
                    override fun read(path: String) = text("$directory/" + clean(path))!!
                }
            }
        }

        private fun clean(path: String) = path.removePrefix("./")
        private fun text(path: String): String? = Grammars::class.java.getResourceAsStream(ROOT + path)?.use { it.readAllBytes().decodeToString() }
    }

}

/** Where VS Code is installed: its version, and its built-in extensions and themes. */
class VsCodeInstall(val app: Path, val version: String) {
    val extensions: Path get() = app.resolve("extensions")

    companion object {
        /**
         * Whether the machine's VS Code is read: off (`-Dditto.ide.vscode.read=false`, as the IDE's own tests run), its
         * grammars and themes are not, and only those the IDE carries colour, as on a machine without VS Code.
         */
        private val reads = System.getProperty("ditto.ide.vscode.read") != "false"

        /** The person's own VS Code extensions (`~/.vscode/extensions`); null for none, or where VS Code is not read. */
        fun userExtensions(): Path? = Path.of(System.getProperty("user.home"), ".vscode", "extensions").takeIf { reads && it.isDirectory() }

        /** VS Code as found on this machine: through `code` on the path, then where it installs by default; null for none. */
        fun find(): VsCodeInstall? {
            if (!reads) return null
            val candidates = ArrayList<Path>()
            System.getenv("PATH")?.split(File.pathSeparator)?.forEach { dir ->
                val bin = runCatching { Path.of(dir) }.getOrNull() ?: return@forEach
                if (bin.name.equals("bin", ignoreCase = true) && (bin.resolve("code.cmd").exists() || bin.resolve("code").exists())) bin.parent?.let { candidates.add(it) }
            }
            System.getenv("LOCALAPPDATA")?.let { candidates.add(Path.of(it, "Programs", "Microsoft VS Code")) }
            System.getenv("ProgramFiles")?.let { candidates.add(Path.of(it, "Microsoft VS Code")) }
            candidates.add(Path.of("/Applications/Visual Studio Code.app/Contents/Resources"))
            candidates.add(Path.of("/usr/share/code/resources"))
            for (root in candidates) {
                if (!root.isDirectory()) continue
                // Newer installs keep each version in a directory of its own; the current is the newest.
                val apps = listOf(root.resolve("resources/app"), root.resolve("app")) +
                    root.listDirectoryEntries().filter { it.isDirectory() }.sortedByDescending { Files.getLastModifiedTime(it) }.map { it.resolve("resources/app") }
                val app = apps.firstOrNull { it.resolve("package.json").exists() && it.resolve("extensions").isDirectory() } ?: continue
                @Suppress("UNCHECKED_CAST")
                val version = runCatching { (RawData.json(app.resolve("package.json").readText()) as Map<String, Any?>)["version"] as String }.getOrDefault("?")
                return VsCodeInstall(app, version)
            }
            return null
        }
    }
}
