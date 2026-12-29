package ditto.ide.plugins

import ditto.ide.Disk
import ditto.ide.IdeSettings
import ditto.ide.code.Language
import ditto.ide.installDirectories
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import toolkit.files.FilePath

/**
 * A plugin: a directory holding a VS Code extension's `package.json` and the files it names, which adds languages to the
 * code editors, or adds to those they have, without a rebuild (docs/plugins.md). VS Code's `contributes.languages` and
 * `contributes.grammars` as VS Code reads them, so a VS Code language extension's directory is one as it is; dittoCODE's
 * own `dittocode` section names the programs that serve them: language servers and formatters.
 */
class Plugin(val directory: FilePath, val manifest: JsonObject) {
    /** Its name, as its manifest gives it: `displayName`, else `name`, else its directory's. */
    val name: String = manifest.string("displayName") ?: manifest.string("name") ?: directory.name

    /** What tells it from other plugins: its `publisher` and `name`, as VS Code tells extensions apart, else its directory's name. */
    val id: String = manifest.string("name")?.let { name -> listOfNotNull(manifest.string("publisher"), name).joinToString(".").lowercase() } ?: directory.name

    /** Jars providing editor extensions and their dependencies, relative to this plugin. */
    val editorJars: List<String> get() = (manifest["dittocode"] as? JsonObject)?.strings("editorJars").orEmpty()

    /** File claims available to the native host without starting the JVM or inspecting jars. */
    val editorExtensions: List<String> by lazy {
        if (editorJars.isEmpty()) emptyList() else (manifest["dittocode"] as? JsonObject)
            ?.strings("editorExtensions").orEmpty().map { it.removePrefix(".").lowercase() }
            .filter { it.isNotBlank() && it.none { c -> c in "./\\*" } }.distinct()
    }

    fun edits(file: FilePath): Boolean = file.extension.lowercase() in editorExtensions

    /** The file at [path] in it (`./syntaxes/go.tmLanguage.json`). */
    fun file(path: String): FilePath = directory.resolve(path.removePrefix("./"))

    override fun toString(): String = "$name ($directory)"
}

/** The plugins the code editors have, read once as the program starts, and the modules they bring. */
object Plugins {
    /** Where plugins are found, in order: the program's own (shipped with it or beside it), then the person's (`~/.dittocode/plugins`). */
    fun directories(): List<FilePath> = (installDirectories() + IdeSettings.dittoHome()).map { it.resolve(DIRECTORY) }.distinct()

    /** Every plugin in [directories], each read once. */
    val all: List<Plugin> by lazy { read(directories()) }

    /**
     * The plugins in [directories]: each directory in them that holds a `package.json` that reads. One whose manifest does
     * not read is left out and said, as VS Code leaves out an extension it cannot read. A plugin found in two of them is the
     * later one's, so a person's own copy stands for the one shipped.
     */
    fun read(directories: List<FilePath>): List<Plugin> = directories.map(::readIn).fold(emptyList()) { earlier, later ->
        val ids = later.mapTo(HashSet()) { it.id }
        earlier.filter { it.id !in ids } + later
    }

    private fun readIn(root: FilePath): List<Plugin> =
        Disk.list(root).filter { Disk.isFile(it.resolve(MANIFEST)) }.sortedBy { it.name }.mapNotNull { dir ->
            runCatching { Plugin(dir, READER.parseToJsonElement(Disk.text(dir.resolve(MANIFEST))!!.trimStart('\uFEFF')).jsonObject) }
                .onFailure { println("dittoCODE: plugin $dir left out: its $MANIFEST does not read (${it.message})") }
                .getOrNull()
        }

    /**
     * The modules [plugins] bring, given the languages the program's own modules have ([known]): each plugin's, where it
     * brings any. A language two plugins name is the first's, and what the other names for it adds to it, as VS Code reads
     * two extensions of one language.
     */
    fun modules(plugins: List<Plugin>, known: List<Language>): List<PluginModule> {
        val languages = known.toMutableList()
        return plugins.mapNotNull { plugin -> PluginModule.of(plugin, languages)?.also { languages += it.languages } }
    }

    const val DIRECTORY = "plugins"
    const val MANIFEST = "package.json"

    /** JSON as VS Code reads its manifests and language configurations: comments and trailing commas allowed. */
    internal val READER = Json { isLenient = true; allowTrailingComma = true; allowComments = true; ignoreUnknownKeys = true }
}
