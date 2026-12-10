package ditto.ide.module

import ditto.ide.gradle.GradleBuilds
import ditto.ide.gradle.GradleBuilds.CodeRoot
import toolkit.files.path
import toolkit.files.filePath
import androidx.compose.ui.input.key.KeyEvent
import com.isycat.editormodule.Command
import com.isycat.editormodule.extension.DocumentContext
import toolkit.appshell.keys.KeyChord
import toolkit.appshell.keys.KeyContext
import toolkit.appshell.keys.KeyDeclaration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory

/**
 * The directory a host works in, as the IDE's file tree shows it ([FileTree]): its files made, renamed, copied and deleted,
 * the code documents open of them following, through the host's [context]; its source roots, as its build says or
 * `src/main/kotlin` names one; its README, previewed as it opens. One a context ([of]).
 */
class IdeDirectory internal constructor(private val context: DocumentContext, private val code: IdeCode, private val toTrash: (Path) -> Boolean) {
    /** The directory, as the host works in it. */
    val dir: Path = checkNotNull(context.workspace?.path) { "the host works in no directory" }.toAbsolutePath().normalize()

    init {
        // A Gradle build's code is Kotlin: its parser made ready before the person opens a file of it.
        if (GradleBuilds.inBuild(dir)) ditto.ide.code.kotlin.KotlinParsing.prepare()
    }

    /** The file of the document in front, read as state. */
    val front: Path? get() = context.documentInFront?.file?.path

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
    fun sourceRootOf(dir: Path): CodeRoot? {
        GradleBuilds.codeRootOf(dir)?.let { return it }
        val name = dir.fileName?.toString()
        val set = dir.parent?.takeIf { it.parent?.fileName?.toString() == "src" }?.fileName?.toString() ?: return null
        if (name != "kotlin" && name != "java") return null
        return if (set == "test" || set.endsWith("Test")) CodeRoot.TEST else CodeRoot.SOURCE
    }

    /** A click on [file]: its tab in front as a preview, the keyboard staying in the tree. */
    fun preview(file: Path) = code.preview(file.filePath)

    /** Makes [file]'s tab one of its own (its entry double clicked, or Enter on it), in front. */
    fun keep(file: Path) {
        context.open(file.filePath)
        context.keep(file.filePath)
    }

    /** Opens the README.md at the directory's root as a preview, where it has one and nothing is open, as VS Code and IntelliJ IDEA do. */
    fun previewReadme() {
        if (context.documentInFront != null || code.tabs.isNotEmpty()) return
        readmeOf(dir)?.let(::preview)
    }

    /**
     * Makes [name] in [dir]: a file, opened in a tab, or a directory where [directory]; a name with `/` in it (`a/b.kt`)
     * makes the directories on its way too, as IntelliJ's New File does. Null, and why said, where it cannot.
     */
    fun create(dir: Path, name: String, directory: Boolean): Path? {
        val path = checkedName(dir, name) ?: return null
        return try {
            if (directory) Files.createDirectories(path) else {
                Files.createDirectories(path.parent)
                Files.createFile(path)
                context.open(path.filePath)
            }
            path
        } catch (failure: java.io.IOException) {
            context.log.warning("Could not make ${dir.relativize(path)}: ${failure.message ?: failure::class.simpleName}")
            null
        }
    }

    /** Gives [path] the name [name] beside it; its tabs follow it, each in its place. Null, and why said, where it cannot (a tab under it unsaved). */
    fun rename(path: Path, name: String): Path? {
        if (name == path.fileName.toString()) return path
        val to = checkedName(path.parent, name) ?: return null
        val under = code.tabs.filter { it.file.path.startsWith(path) }
        under.firstOrNull { it.dirty }?.let {
            context.log.warning("${it.title} has unsaved changes: save it before renaming ${path.fileName}")
            return null
        }
        return try {
            Files.move(path, to)
            // The languages its files were set to follow them.
            ditto.ide.code.FileLanguages.shared.moved(path.toAbsolutePath().filePath, to.toAbsolutePath().filePath)
            for (tab in under) {
                val moved = to.resolve(path.relativize(tab.file.path))
                code.open(moved.filePath)?.let { context.replace(tab, it) } ?: context.close(tab)
            }
            to
        } catch (failure: java.io.IOException) {
            context.log.warning("Could not rename ${path.fileName}: ${failure.message ?: failure::class.simpleName}")
            null
        }
    }

    /**
     * Copies [from] (a file, or a directory with all it holds) into [dir], as IntelliJ's paste does: where the name is
     * taken, `name copy.ext`, then `name copy 2.ext`. The copy's path, or null, and why said, where it cannot.
     */
    fun copy(from: Path, dir: Path): Path? {
        if (!Files.exists(from)) return null
        if (Files.isDirectory(from) && dir.startsWith(from)) {
            context.log.warning("${from.fileName} cannot be copied into itself")
            return null
        }
        val full = from.fileName.toString()
        val dot = full.lastIndexOf('.').takeIf { it > 0 && !Files.isDirectory(from) } ?: full.length
        val stem = full.substring(0, dot)
        val extension = full.substring(dot)
        var to = dir.resolve(full)
        var n = 0
        while (Files.exists(to)) {
            n++
            to = dir.resolve("$stem copy${if (n > 1) " $n" else ""}$extension")
        }
        return try {
            from.toFile().copyRecursively(to.toFile(), overwrite = false)
            to
        } catch (failure: java.io.IOException) {
            context.log.warning("Could not copy ${from.fileName}: ${failure.message ?: failure::class.simpleName}")
            null
        }
    }

    /** The file or directory the person asked to delete, which the files panel asks about before it goes; null while none is. */
    var deleting: Path? by androidx.compose.runtime.mutableStateOf(null)

    /** The code documents open under [path] with unsaved changes, which deleting it loses. */
    fun unsavedUnder(path: Path): List<IdeTab> = code.tabs.filter { it.dirty && it.file.path.startsWith(path) }

    /** Deletes [path], to the system's recycle bin where it has one; its tabs close. */
    fun delete(path: Path) {
        code.tabs.filter { it.file.path.startsWith(path) }.forEach(context::close)
        if (toTrash(path)) return
        try {
            path.toFile().walkBottomUp().forEach { Files.delete(it.toPath()) }
        } catch (failure: java.io.IOException) {
            context.log.warning("Could not delete ${path.fileName}: ${failure.message ?: failure::class.simpleName}")
        }
    }

    /** [name] in [dir], where it is a name there that is not taken; null, and why said, where it is not. */
    private fun checkedName(dir: Path, name: String): Path? {
        val trimmed = name.trim().trim('/', '\\')
        val path = runCatching { dir.resolve(trimmed).normalize() }.getOrNull()
        return when {
            trimmed.isEmpty() -> null
            path == null || !path.startsWith(dir) -> null.also { context.log.warning("$name is not a name for a file there") }
            Files.exists(path) -> null.also { context.log.warning("${dir.relativize(path)} is there already") }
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
        fun sourceDirectoryOf(dir: Path): Path = dir.resolve("src").takeIf { it.isDirectory() } ?: dir

        /**
         * The README.md at [dir]'s root, that name first, else one named so in another case; null where there is none.
         * Its name as the directory lists it, which a file system that ignores case (Windows', macOS') keeps as it was made.
         */
        fun readmeOf(dir: Path): Path? {
            val named = runCatching {
                Files.list(dir).use { files -> files.filter { it.fileName.toString().equals(README, ignoreCase = true) && Files.isRegularFile(it) }.toList() }
            }.getOrDefault(emptyList())
            return named.firstOrNull { it.fileName.toString() == README } ?: named.minByOrNull { it.fileName.toString() }
        }

        private const val README = "README.md"

        /** The system's recycle bin, where it has one: [path] moved there. */
        fun systemTrash(path: Path): Boolean {
            val desktop = runCatching { java.awt.Desktop.getDesktop() }.getOrNull() ?: return false
            return desktop.isSupported(java.awt.Desktop.Action.MOVE_TO_TRASH) && runCatching { desktop.moveToTrash(path.toFile()) }.getOrDefault(false)
        }
    }
}

/** The keys of the IDE's file tree, on its keys page. */
val FILE_KEYS = KeyContext("files", "Files")

/** What the file tree runs while it has the keyboard, on the file chosen: the host's editing commands, and opening it. */
enum class FileCommand(val command: Command?, val declaration: KeyDeclaration?) {
    /** The file chosen in a tab of its own, kept, or the directory chosen opened or closed. */
    OPEN_CHOSEN(null, KeyDeclaration("open-chosen", "Open the file chosen", "Opens the file chosen in the files in a tab, or opens or closes the directory chosen", FILE_KEYS, listOf(KeyChord(java.awt.event.KeyEvent.VK_ENTER)))),
    COPY(Command.COPY, null),
    PASTE(Command.PASTE, null),
    RENAME(Command.RENAME, null),
    DELETE(Command.DELETE, null),
}
