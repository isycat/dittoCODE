package ditto.ide.app

import toolkit.files.filePath
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.window.WindowState
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.SessionHome
import com.isycat.editormodule.frame.HostScreen
import com.isycat.editormodule.host.hostKeys
import com.isycat.editormodule.host.hostSearchables
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import ditto.ide.CodeDocument
import ditto.ide.module.IdeCode
import ditto.ide.module.IdeDirectory
import ditto.ide.module.IdeTab
import java.nio.file.Path

/**
 * The standalone IDE's window as [runIde] makes it, drawn by a test ([Content]) in the program's own colours: its documents, keys and interface
 * settings kept in memory alone, its files opened at once and no dialog asked; working in [directory] where one is given.
 */
internal class IdeTestWindow(directory: Path? = null, dialogs: HostDialogs = NO_DIALOGS, firstStart: Boolean = false, home: SessionHome = SessionHome.NOTHING) : AutoCloseable {
    val program = ideProgram(TestIde)

    val documents: HostDocuments = ideSession(
        program, CoroutineScope(Dispatchers.Unconfined), IdeParts.of(program, shared = null), home, dialogs = dialogs, platform = com.isycat.editormodule.host.DesktopHost(Dispatchers.Unconfined),
    ).documents.also { documents ->
        // A person who has started the IDE before, unless the test is of the first start, which asks which keys they want.
        if (!firstStart) documents.settings.keymap.startWith(toolkit.appshell.keys.Keymap.STANDARD)
        directory?.let { documents.openDirectory(it.toAbsolutePath().normalize().filePath) }
    }

    val code: IdeCode get() = IdeCode.of(documents.documentContext)

    val files: IdeDirectory get() = checkNotNull(IdeDirectory.of(documents.documentContext)) { "no directory open" }

    /** The code documents open, in their tabs' order. */
    val tabs: List<CodeDocument> get() = documents.documents.filterIsInstance<IdeTab>().map { it.document }

    /** The code document in front; set, its tab brought to the front. */
    var front: CodeDocument?
        get() = (documents.front as? IdeTab)?.document
        set(document) = documents.show(code.tabOf(checkNotNull(document)))

    /** Whether [document]'s tab is the preview, its name in italics. */
    fun previews(document: CodeDocument): Boolean = documents.previews(code.tabOf(document))

    fun open(file: Path) = documents.open(file.filePath)

    /** What the window last said went wrong, as its status shows it. */
    val said: String? get() = documents.log.entries.lastOrNull { it.level != com.isycat.editormodule.Log.Level.INFO }?.message

    /** Whether quick search is open, as Alt+Space opens it. */
    var searching by mutableStateOf(false)

    /** The colours the window draws in: the program's own over the host's base, as its frame provides them around it. */
    var colors: toolkit.ui.EditorColors = checkNotNull(program.colors)

    /** The window's content with its key hook, as its window has them. */
    @Composable
    fun Content() {
        val search = { searching = true }
        // The window's keys, routed with its own text fields' ([com.isycat.editormodule.host.InputRouter]).
        val keys = androidx.compose.runtime.remember { com.isycat.editormodule.host.InputRouter(documents, toolkit.ui.TextFocus(), search) }
        CompositionLocalProvider(LocalIdeProduct provides TestIde, toolkit.ui.LocalColors provides colors, toolkit.ui.LocalCommandFailures provides documents.log.failures, toolkit.ui.LocalTextFocus provides keys.text) {
            Box(Modifier.onKeyEvent(hostKeys(keys))) {
                HostScreen(documents, program, null, WindowState(), search, searching)
                if (searching) toolkit.ui.QuickSearchLayer({ hostSearchables(documents, program, search) }, documents.log.failures) { searching = false }
                toolkit.appshell.SavePrompt(documents.open, null)
            }
        }
    }

    override fun close() = documents.documentContext.close()

    companion object {
        val NO_DIALOGS = object : HostDialogs {
            override suspend fun openFile(title: String, directory: toolkit.files.FilePath?, patterns: List<String>, description: String): toolkit.files.FilePath? = null
            override suspend fun saveFile(title: String, suggested: toolkit.files.FilePath, patterns: List<String>, description: String): toolkit.files.FilePath? = null
        }
    }
}
