package ditto.ide.plugins

import ditto.ide.Disk
import ditto.ide.IdeSettings
import ditto.ide.code.Language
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
    /** Where plugins are found, in order: the program's own (shipped beside it), then the person's (`~/.dittocode/plugins`). */
    fun directories(): List<FilePath> = listOfNotNull(toolkit.files.programDirectory()?.resolve(DIRECTORY), IdeSettings.dittoHome().resolve(DIRECTORY))

    /** Every plugin in [directories], each read once. */
    val all: List<Plugin> by lazy { read(directories()) }

    /**
     * The plugins in [directories]: each directory in them that holds a `package.json` that reads. One whose manifest does
     * not read is left out and said, as VS Code leaves out an extension it cannot read.
     */
    fun read(directories: List<FilePath>): List<Plugin> = directories.flatMap { root ->
        Disk.list(root).filter { Disk.isFile(it.resolve(MANIFEST)) }.sortedBy { it.name }.mapNotNull { dir ->
            runCatching { Plugin(dir, READER.parseToJsonElement(Disk.text(dir.resolve(MANIFEST))!!.trimStart('﻿')).jsonObject) }
                .onFailure { println("dittoCODE: plugin $dir left out: its $MANIFEST does not read (${it.message})") }
                .getOrNull()
        }
    }

    /** The modules [plugins] bring, given the languages the program's own modules have ([known]): each plugin's, where it brings any. */
    fun modules(plugins: List<Plugin>, known: List<Language>): List<PluginModule> = plugins.mapNotNull { PluginModule.of(it, known) }

    const val DIRECTORY = "plugins"
    const val MANIFEST = "package.json"

    /** JSON as VS Code reads its manifests and language configurations: comments and trailing commas allowed. */
    internal val READER = Json { isLenient = true; allowTrailingComma = true; allowComments = true; ignoreUnknownKeys = true }
}
