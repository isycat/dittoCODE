package ditto.ide.code

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import toolkit.files.FilePath
import toolkit.files.Preferences

/**
 * The language each file was set to by hand, from the status bar's language picker, as IntelliJ IDEA's Override File
 * Type keeps one: the file opens in it again until it is set back to auto detect. A file no choice names is read in the
 * language every file with its extension was set to ([associate]), as VS Code's file associations, else in the one its
 * name says ([Language.forFile]). Both are kept among the editor's preferences: a file's by its absolute path, the
 * newest [LIMIT], following a file or directory the IDE renames.
 */
class FileLanguages(private val store: () -> Preferences?, private val limit: Int = LIMIT) {
    constructor(preferences: Preferences?, limit: Int = LIMIT) : this({ preferences }, limit)

    private val preferences: Preferences? get() = store()

    // The choices as last read or written, oldest first: each file's absolute path, normalized, to its language's id.
    // Compose state, so what shows a file's language (the file tree's icons) follows a choice as it is made.
    private var chosen: Map<FilePath, String> by mutableStateOf(read())

    // Each extension set to a language, lowercase and without the dot, to its language's id.
    private var associations: Map<String, String> by mutableStateOf(readAssociations())

    /** Every choice as it stands, as state: what was read by them is read again as this changes. */
    val choices: Any get() = chosen to associations

    /** The language [file] was set to by hand, as last read, or null where it was not, or its language is no longer known. */
    fun chosen(file: FilePath): Language? = chosen[file]?.let(::byId)

    /** The language [file] is read in: the one it was set to, else the one its name says ([detected]). */
    fun languageOf(file: FilePath): Language = chosen(file) ?: detected(file)

    /**
     * The language [file] is read in where it was not set to one itself: the one every file with its extension was set
     * to ([associated]), else the one its name says ([Language.forFile]).
     */
    fun detected(file: FilePath): Language {
        val name = file.name
        return extensionOf(name)?.let(::associated) ?: Language.forFile(name)
    }

    /** The language every file ending in [extension] (lowercase, without the dot) was set to, or null where none was. */
    fun associated(extension: String): Language? = associations[extension.lowercase()]?.let(::byId)

    /**
     * Reads every file ending in [extension] in [language] from now on, as VS Code's file associations do, where the
     * file was not set to one itself; null sets them back to the language their name says.
     */
    fun associate(extension: String, language: Language?) {
        val associating = LinkedHashMap(readAssociations())
        associating.remove(extension.lowercase())
        if (language != null) associating[extension.lowercase()] = language.id
        associations = associating
        preferences?.write(EXTENSIONS_KEY, associating.entries.joinToString("") { (ending, id) -> "$id\t$ending\n" })
    }

    /** Reads the choices again, as a file opens, so one made in another window since holds here too. */
    fun refresh() {
        chosen = read()
        associations = readAssociations()
    }

    /** Sets [file] to [language] from now on; null sets it back to the language it is [detected] in. */
    fun choose(file: FilePath, language: Language?) = change { choices ->
        choices.remove(file)
        if (language != null) choices[file] = language.id
    }

    /** [from], a file or a directory, moved to [to]: the choices of it and of every file under it are those of their new places. */
    fun moved(from: FilePath, to: FilePath) {
        if (chosen.keys.none { it.startsWith(from) }) return
        change { choices ->
            val under = choices.keys.filter { it.startsWith(from) }
            for (file in under) choices[to.resolve(file.relativeTo(from))] = choices.remove(file)!!
        }
    }

    // Read again first, so a choice another window kept meanwhile stays. The newest [limit] are kept, so files gone are
    // forgotten in time without a look at each; a path with a line break in it, which one line cannot hold, is not kept.
    private fun change(edit: (MutableMap<FilePath, String>) -> Unit) {
        val choices = LinkedHashMap(read())
        edit(choices)
        choices.keys.removeAll { file -> file.text.any { it == '\n' || it == '\r' } }
        while (choices.size > limit) choices.remove(choices.keys.first())
        chosen = choices
        preferences?.write(KEY, choices.entries.joinToString("") { (file, id) -> "$id\t$file\n" })
    }

    // One choice a line: the language's id, a tab, then the file's path, which runs to the line's end.
    private fun read(): Map<FilePath, String> {
        val text = preferences?.read(KEY) ?: return emptyMap()
        val choices = LinkedHashMap<FilePath, String>()
        for (line in text.lineSequence()) {
            val tab = line.indexOf('\t')
            if (tab <= 0 || tab == line.lastIndex) continue
            val file = runCatching { FilePath.of(line.substring(tab + 1)) }.getOrNull() ?: continue
            choices[file] = line.substring(0, tab)
        }
        return choices
    }

    // One extension a line: the language's id, a tab, then the extension.
    private fun readAssociations(): Map<String, String> {
        val text = preferences?.read(EXTENSIONS_KEY) ?: return emptyMap()
        val associating = LinkedHashMap<String, String>()
        for (line in text.lineSequence()) {
            val tab = line.indexOf('\t')
            if (tab <= 0 || tab == line.lastIndex) continue
            associating[line.substring(tab + 1)] = line.substring(0, tab)
        }
        return associating
    }

    companion object {
        private const val KEY = "ide-file-languages"
        private const val EXTENSIONS_KEY = "ide-extension-languages"

        /** The extension of the file [name], lowercase and without the dot; null where it has none (`Makefile`, `.gitignore`). */
        fun extensionOf(name: String): String? = name.substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() && name.lastIndexOf('.') > 0 }

        /** How many files' choices are kept by default: the newest. */
        const val LIMIT = 2000

        /** The choices every code editor keeps, in the editor's preferences. */
        val shared: FileLanguages by lazy { FileLanguages({ ditto.ide.EditorSettings.store }) }

        /** The language whose [Language.id] is [id], or null where none is. */
        fun byId(id: String): Language? = Language.all.firstOrNull { it.id == id }
    }
}
