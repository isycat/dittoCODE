package ditto.ide

import toolkit.files.FilePath
import toolkit.ui.model.Edit

/**
 * A file a change renamed, [from] to [to] (a module renamed with its file), undone and redone with the change's step:
 * its document, where open, follows it. Only where the file is still where the change left it (or, redone, found it)
 * and nothing stands in its new place, never over a change made since.
 */
internal class MovedFile(private val documents: CodeDocuments, val from: FilePath, val to: FilePath, override val name: String) : Edit {
    override fun apply() = move(from, to)
    override fun revert() = move(to, from)

    private fun move(source: FilePath, target: FilePath) {
        check(Disk.isFile(source) && !Disk.exists(target)) { "it changed since" }
        Disk.move(source, target)
        documents.documents.firstOrNull { it.file == source }?.let { documents.renamedTo(it, target) }
    }
}
