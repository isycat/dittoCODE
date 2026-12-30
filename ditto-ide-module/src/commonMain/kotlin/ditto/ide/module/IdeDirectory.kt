package ditto.ide.module

import ditto.ide.tell
import com.isycat.compose.ditto.Tone
import ditto.ide.Disk
import ditto.ide.DiskFailure
import ditto.ide.gradle.CodeRoot
import ditto.ide.gradle.ProjectBuilds
import toolkit.files.FilePath
import androidx.compose.ui.input.key.KeyEvent
import com.isycat.editormodule.Command
import com.isycat.editormodule.extension.DocumentContext
import toolkit.appshell.keys.KeyChord
import toolkit.appshell.keys.KeyCodes
import toolkit.appshell.keys.KeyContext
import toolkit.appshell.keys.KeyDeclaration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.withContext

/**
 * The directory a host works in, as the IDE's file tree shows it ([FileTree]): its files made, renamed, copied and deleted,
 * the code documents open of them following, through the host's [context]; its source roots, as its build says or
 * `src/main/kotlin` names one; its README, previewed as it opens. One a context ([of]).
 */
class IdeDirectory internal constructor(private val context: DocumentContext, private val code: IdeCode, private val toTrash: (FilePath) -> Boolean) {
    /** The directory, as the host works in it. */
    val dir: FilePath = checkNotNull(context.workspace) { "the host works in no directory" }

    /**
     * The directory opened: a Gradle build's code is Kotlin, so its parser is made ready before the person opens a file of
     * it. Whether it is one is read off the interface's thread.
     */
    internal suspend fun opened() = withContext(ditto.ide.ioDispatcher) { if (ProjectBuilds.inBuild(dir)) ProjectBuilds.opened(dir) }

    /** The file of the document in front, read as state. */
    val front: FilePath? get() = context.documentInFront?.file

    /** The keys [command] has in the person's keymap, for a menu to show. */
    fun label(command: Command): String? = context.keys(command)

    /** The file tree's command [event] runs in the person's keymap, where it runs one. */
    fun commandOf(event: KeyEvent): FileCommand? = FileCommand.entries.firstOrNull { command ->
        command.command?.let { context.runs(it, event) } ?: context.runs(command.declaration!!, event)
    }

    /**
     * What [dir] is as a source root, whose directories are packages: one its build names ([ditto.ide.gradle.GradleBuilds]),
     * a source set's or a test set's; else, before the build is read, `kotlin` or `java` in a source set's directory of
     * `src`, a test set's where that set is named as Gradle's are (`test`, `<name>Test`). Null where it is none.
     */
    fun sourceRootOf(dir: FilePath): CodeRoot? {
        ProjectBuilds.codeRootOf(dir)?.let { return it }
        val name = dir.name
        val set = dir.parent?.takeIf { it.parent?.name == "src" }?.name ?: return null
        if (name != "kotlin" && name != "java") return null
        return if (set == "test" || set.endsWith("Test")) CodeRoot.TEST else CodeRoot.SOURCE
    }

    /** A click on [file]: its tab in front as a preview, the keyboard staying in the tree. */
    fun preview(file: FilePath) = code.preview(file)

    /** Makes [file]'s tab one of its own (its entry double clicked, or Enter on it), in front. */
    fun keep(file: FilePath) {
        context.open(file)
        context.keep(file)
    }

    /**
     * Opens the README.md at the directory's root as a preview, where it has one and nothing is open or opening, as VS Code
     * and IntelliJ IDEA do: rendered whole, to be read. Looked for off the interface's thread.
     */
    suspend fun previewReadme() {
        if (shows()) return
        val readme = withContext(ditto.ide.ioDispatcher) { readmeOf(dir) } ?: return
        // A file the person opened meanwhile keeps it away.
        if (!shows()) code.preview(readme, read = true)
    }

    /** Whether anything is open or opening. */
    private fun shows(): Boolean = context.documentInFront != null || code.tabs.isNotEmpty() || code.opening != null

    /**
     * Makes [name] in [dir]: a file, opened in a tab, or a directory where [directory]; a name with `/` in it (`a/b.kt`)
     * makes the directories on its way too, as IntelliJ's New File does. Null, and why said, where it cannot.
     */
    fun create(dir: FilePath, name: String, directory: Boolean): FilePath? {
        val path = checkedName(dir, name) ?: return null
        return try {
            if (directory) Disk.createDirectories(path) else {
                path.parent?.let(Disk::createDirectories)
                Disk.createFile(path)
                context.open(path)
            }
            path
        } catch (failure: DiskFailure) {
            code.documents.tell("Could not make ${path.relativeTo(dir)}: ${failure.message ?: failure::class.simpleName}", Tone.Failed)
            null
        }
    }

    /** Gives [path] the name [name] beside it; its tabs follow it, each in its place. Null, and why said, where it cannot (a tab under it unsaved). */
    fun rename(path: FilePath, name: String): FilePath? {
        if (name.trim().trim('/', '\\') == path.name) return path
        val to = checkedName(path.parent ?: return null, name, renaming = path) ?: return null
        val under = code.tabs.filter { it.file.startsWith(path) }
        under.firstOrNull { it.dirty }?.let {
            code.documents.tell("${it.title} has unsaved changes: save it before renaming ${path.name}", Tone.Warning)
            return null
        }
        return try {
            Disk.move(path, to)
            // The languages its files were set to follow them.
            ditto.ide.code.FileLanguages.shared.moved(path, to)
            // Detach open documents whose path only changed case so code.open opens the renamed path rather than reusing the old-case document on case-insensitive FilePath equality.
            for (tab in under) {
                val moved = to.resolve(tab.file.relativeTo(path))
                if (moved == tab.file && moved.text != tab.file.text) tab.document.close()
            }
            val replaced = HashMap<FilePath, com.isycat.editormodule.extension.EditorDocument>()
            for (tab in under) {
                val moved = to.resolve(tab.file.relativeTo(path))
                val next = replaced[moved]?.anotherView?.invoke() ?: code.open(moved)?.also { replaced[moved] = it }
                next?.let { context.replace(tab, it) } ?: context.close(tab)
            }
            to
        } catch (failure: DiskFailure) {
            code.documents.tell("Could not rename ${path.name}: ${failure.message ?: failure::class.simpleName}", Tone.Failed)
            null
        }
    }

    /**
     * Copies [from] (a file, or a directory with all it holds) into [dir], as IntelliJ's paste does: where the name is
     * taken, `name copy.ext`, then `name copy 2.ext`. The copy's path, or null, and why said, where it cannot.
     */
    fun copy(from: FilePath, dir: FilePath): FilePath? {
        if (!Disk.exists(from)) return null
        if (Disk.isDirectory(from) && dir.startsWith(from)) {
            code.documents.tell("${from.name} cannot be copied into itself", Tone.Failed)
            return null
        }
        val full = from.name
        val dot = full.lastIndexOf('.').takeIf { it > 0 && !Disk.isDirectory(from) } ?: full.length
        val stem = full.substring(0, dot)
        val extension = full.substring(dot)
        var to = dir.resolve(full)
        var n = 0
        while (Disk.exists(to)) {
            n++
            to = dir.resolve("$stem copy${if (n > 1) " $n" else ""}$extension")
        }
        return try {
            Disk.copyTree(from, to)
            to
        } catch (failure: DiskFailure) {
            code.documents.tell("Could not copy ${from.name}: ${failure.message ?: failure::class.simpleName}", Tone.Failed)
            null
        }
    }

    /** The file or directory the person asked to delete, which the files panel asks about before it goes; null while none is. */
    var deleting: List<FilePath> by androidx.compose.runtime.mutableStateOf(emptyList())

    /** The code documents open under [path] with unsaved changes, which deleting it loses. */
    fun unsavedUnder(paths: List<FilePath>): List<IdeTab> = code.tabs.filter { tab -> tab.dirty && paths.any { tab.file.startsWith(it) } }.distinctBy { it.file }

    /** Deletes [path], to the system's recycle bin where it has one; its tabs close. */
    fun delete(path: FilePath) {
        code.tabs.filter { it.file.startsWith(path) }.forEach(context::close)
        if (toTrash(path)) return
        try {
            Disk.deleteTree(path)
        } catch (failure: DiskFailure) {
            code.documents.tell("Could not delete ${path.name}: ${failure.message ?: failure::class.simpleName}", Tone.Failed)
        }
    }

    /** [name] in [dir], where it is a name there that is not taken; null, and why said, where it is not. */
    private fun checkedName(dir: FilePath, name: String, renaming: FilePath? = null): FilePath? {
        val trimmed = name.trim().trim('/', '\\')
        val path = dir.resolve(trimmed)
        val caseOnlyRename = renaming != null &&
            renaming.parent == path.parent &&
            renaming.name != path.name &&
            renaming.name.equals(path.name, ignoreCase = true) &&
            Disk.list(dir).none { it.name == path.name }
        return when {
            trimmed.isEmpty() -> null
            path == dir || !path.startsWith(dir) -> null.also { code.documents.tell("$name is not a name for a file there", Tone.Failed) }
            !caseOnlyRename && Disk.exists(path) -> null.also { code.documents.tell("${path.relativeTo(dir)} is there already", Tone.Failed) }
            else -> path
        }
    }

    companion object {
        /** The directory [context] works in, as the file tree shows it; null where it works in none. */
        fun of(context: DocumentContext): IdeDirectory? {
            if (context.workspace == null) return null
            return context.shared(IdeDirectory::class) { IdeDirectory(context, IdeCode.of(context), ::systemTrash) }
        }

        /** Where the Kotlin sources of the directory at [dir] are: its `src`, else the directory itself. */
        fun sourceDirectoryOf(dir: FilePath): FilePath = dir.resolve("src").takeIf { Disk.isDirectory(it) } ?: dir

        /**
         * The README.md at [dir]'s root, that name first, else one named so in another case; null where there is none.
         * Its name as the directory lists it, which a file system that ignores case (Windows', macOS') keeps as it was made.
         */
        fun readmeOf(dir: FilePath): FilePath? {
            val named = Disk.list(dir).filter { it.name.equals(README, ignoreCase = true) && Disk.isFile(it) }
            return named.firstOrNull { it.name == README } ?: named.minByOrNull { it.name }
        }

        private const val README = "README.md"
    }
}

/** The keys of the IDE's file tree, on its keys page. */
val FILE_KEYS = KeyContext("files", "Files")

/** What the file tree runs while it has the keyboard, on the file chosen: the host's editing commands, and opening it. */
enum class FileCommand(val command: Command?, val declaration: KeyDeclaration?) {
    /** The file chosen in a tab of its own, kept, or the directory chosen opened or closed. */
    OPEN_CHOSEN(null, KeyDeclaration("open-chosen", "Open the file chosen", "Opens the file chosen in the files in a tab, or opens or closes the directory chosen", FILE_KEYS, listOf(KeyChord(KeyCodes.ENTER)))),
    COPY(Command.COPY, null),
    PASTE(Command.PASTE, null),
    RENAME(Command.RENAME, null),
    DELETE(Command.DELETE, null),
}
