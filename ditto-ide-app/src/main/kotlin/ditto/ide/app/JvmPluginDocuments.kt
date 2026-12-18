package ditto.ide.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import com.isycat.editormodule.Command
import com.isycat.editormodule.Log
import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.SaveOutcome
import com.isycat.editormodule.extension.saveToItsFile
import com.isycat.editormodule.frame.JvmDocumentService
import kotlin.reflect.KClass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import toolkit.appshell.keys.KeyScope
import toolkit.appshell.keys.chordOf
import toolkit.files.FilePath
import toolkit.files.systemFiles
import toolkit.ui.EditorTheme
import toolkit.ui.InterfaceSetup
import toolkit.ui.host.LocalSceneWindow

/** Loaded on the first request for a file type owned by an installed JVM extension. */
class JvmPluginDocuments : JvmDocumentService() {
    private val product = DittoCode.product()
    private val program = ideProgram(product)
    private val parts = run {
        val thread = Thread.currentThread()
        val previous = thread.contextClassLoader
        try {
            thread.contextClassLoader = javaClass.classLoader
            toolkit.files.Product.start(product.id, product.company)
            ditto.ide.module.DittoLanguages.install()
            InterfaceSetup.prepare()
            IdeParts.of(program)
        } finally {
            thread.contextClassLoader = previous
        }
    }

    private class Workspace(override val workspace: FilePath?) : DocumentContext {
        override val log = Log()
        override val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
        private val values = mutableMapOf<KClass<*>, Any>()
        @Suppress("UNCHECKED_CAST")
        override fun <T : Any> shared(type: KClass<T>, make: () -> T) =
            synchronized(values) { values.getOrPut(type, make) as T }
        override fun show(document: EditorDocument) = error("Opening another tab requires the host")
        override fun close(document: EditorDocument) = document.close()
    }

    private val workspaces = mutableMapOf<FilePath?, Workspace>()
    override suspend fun read(file: FilePath, directory: FilePath?): EditorDocument {
        val context = synchronized(workspaces) { workspaces.getOrPut(directory) { Workspace(directory) } }
        for (type in parts.extensions.typesFor(file)) {
            if (type.extensions.any { it.equals(file.extension, ignoreCase = true) }) {
                type.open(context, file)?.let { return it }
            }
        }
        error("No installed editor accepted ${file.name}")
    }

    @Composable
    override fun Content(document: EditorDocument) {
        val view = checkNotNull(LocalSceneWindow.current)
        val scope = rememberCoroutineScope()
        var problem by remember(document) { mutableStateOf<String?>(null) }
        // A focused child receives its own key events. Give the editor first refusal, then use the person's keymap.
        DisposableEffect(view, document) {
            val before = view.onKeyEvent
            val scopes = setOf(KeyScope.DOCUMENT, KeyScope.EVERYWHERE)
            view.onKeyEvent = key@{ event ->
                if (document.keyLeft(event) || before(event)) return@key true
                if (event.type != KeyEventType.KeyDown) return@key false
                val chord = chordOf(event) ?: return@key false
                fun runs(command: Command) = parts.settings.keymap.runs(command, chord, scopes)
                when {
                    runs(Command.SAVE) -> {
                        scope.launch {
                            problem = (document.saveToItsFile(systemFiles) as? SaveOutcome.NotSaved)?.why
                        }
                        true
                    }
                    runs(Command.UNDO) -> document.undo?.undo() != null
                    runs(Command.REDO) -> document.undo?.redo() != null
                    else -> false
                }
            }
            onDispose { view.onKeyEvent = before }
        }
        CompositionLocalProvider(LocalIdeProduct provides product, toolkit.ui.LocalColors provides checkNotNull(program.colors)) {
            EditorTheme {
                Box(Modifier.fillMaxSize()) {
                    document.Content(Modifier.fillMaxSize())
                    problem?.let { toolkit.ui.EmptyMessage(it) }
                }
            }
        }
    }
}
