package ditto.ide.module

import toolkit.files.FilePath
import com.isycat.editormodule.Log
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import ditto.ide.CodeDocument

/**
 * A host working in [directory] with the IDE on it, as the standalone IDE is: its documents opened at once, no dialog
 * asked, and deleting outright, never into the recycle bin of whoever runs the tests.
 */
internal class DirectoryHost(private val directory: FilePath) : AutoCloseable {
    val documents = HostDocuments(
        "Test IDE", HostExtensions.of(listOf(IdeModule())), Log(), NO_DIALOGS,
        CoroutineScope(Dispatchers.Unconfined), platform = testPlatform(),
    ).also { it.openDirectory(directory) }

    val code: IdeCode get() = IdeCode.of(documents.documentContext)

    val files: IdeDirectory = documents.documentContext.shared(IdeDirectory::class) { IdeDirectory(documents.documentContext, code) { false } }

    /** The code documents open, in their tabs' order. */
    val tabs: List<CodeDocument> get() = documents.documents.filterIsInstance<IdeTab>().map { it.document }

    /** The code document in front. */
    val front: CodeDocument? get() = (documents.front as? IdeTab)?.document

    /** Whether [document]'s tab is the host's preview, its name in italics. */
    fun previews(document: CodeDocument): Boolean = documents.previews(code.tabOf(document))

    /** What the host last said went wrong. */
    val said: String? get() = documents.log.entries.lastOrNull { it.level != Log.Level.INFO }?.message

    fun open(file: FilePath) = documents.open(file)

    /** The tab [name], a file of the directory, opens in. */
    fun opened(name: String): IdeTab {
        val file = directory.resolve(name)
        open(file)
        return documents.documents.filterIsInstance<IdeTab>().first { it.file == file }
    }

    override fun close() = documents.documentContext.close()

    companion object {
        val NO_DIALOGS = object : HostDialogs {
            override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? = null
            override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = null
        }
    }
}
