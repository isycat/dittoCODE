package ditto.ide.code

import ditto.ide.Disk
import toolkit.files.FilePath

/**
 * Where clang-format is: on `PATH`; in [beside], a directory a language's own tools carry it in; else in VS Code's
 * C/C++ extension (the last `ms-vscode.cpptools-*` directory by name). Null where none is.
 */
fun findClangFormat(beside: FilePath? = null): String? {
    val name = if (Disk.windows) "clang-format.exe" else "clang-format"
    val onPath = Disk.environment("PATH").orEmpty().split(Disk.pathSeparator).asSequence().filter { it.isNotEmpty() }.map { FilePath.of(it).resolve(name) }
    val besides = sequenceOf(beside).filterNotNull().map { it.resolve(name) }
    val extensions = Disk.environment("VSCODE_EXTENSIONS")?.let(FilePath::of) ?: Disk.home.resolve(".vscode/extensions")
    val inExtensions = sequence {
        yieldAll(Disk.list(extensions).filter { "ms-vscode.cpptools-" in it.name }.sortedByDescending { it.name.lowercase() }.map { it.resolve("LLVM/bin/$name") })
    }
    return (onPath + besides + inExtensions).firstOrNull { Disk.isFile(it) }?.let(Programs::systemPath)
}
