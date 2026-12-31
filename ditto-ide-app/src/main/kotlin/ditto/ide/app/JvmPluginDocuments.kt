package ditto.ide.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import com.isycat.editormodule.Command
import com.isycat.editormodule.Log
import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.frame.EditorBounds
import com.isycat.editormodule.frame.EmbeddedKey
import com.isycat.editormodule.frame.JvmDocumentService
import com.isycat.editormodule.host.HOST_COMMANDS
import ditto.ide.module.NewerPluginApi
import ditto.ide.module.sayLeftOut
import ditto.ide.plugins.Plugin
import ditto.ide.plugins.Plugins
import kotlin.reflect.KClass
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.swing.Swing
import toolkit.appshell.keys.DoubleTaps
import toolkit.appshell.keys.KeyCodes
import toolkit.appshell.keys.KeyScope
import toolkit.appshell.keys.chordOf
import toolkit.appshell.keys.tapOf
import toolkit.files.FilePath
import toolkit.text.loc
import toolkit.ui.EditorTheme
import toolkit.ui.InterfaceSetup
import toolkit.ui.host.LocalSceneWindow

/** Loaded on the first request for a file type owned by an installed JVM extension. */
class JvmPluginDocuments : JvmDocumentService() {
    private val product = DittoCode.product()
    private val program = ideProgram(product)
    /** The plugins whose editors this program cannot run, and why. */
    private val leftOut = mutableMapOf<Plugin, Throwable>()
    private val parts = run {
        val thread = Thread.currentThread()
        val previous = thread.contextClassLoader
        try {
            thread.contextClassLoader = javaClass.classLoader
            toolkit.files.Product.start(product.id, product.company)
            installDittoCodeLanguages()
            InterfaceSetup.prepare()
            IdeParts.of(program, leftOut = { plugin, failure ->
                sayLeftOut(plugin, failure)
                leftOut.putIfAbsent(plugin, failure)
            })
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
        // Loading it (a plant's model) can leave hundreds of megabytes, with no analysis after it to have them given back.
        ditto.ide.HeapRest.start()
        val context = synchronized(workspaces) { workspaces.getOrPut(directory) { Workspace(directory) } }
        for (type in parts.extensions.typesFor(file)) {
            if (type.extensions.any { it.equals(file.extension, ignoreCase = true) }) {
                try {
                    type.open(context, file)?.let { return it }
                } catch (failure: LinkageError) {
                    throw doesNotRun(Plugins.all.firstOrNull { it.edits(file) }, failure)
                }
            }
        }
        leftOut.entries.firstOrNull { (plugin, _) -> plugin.edits(file) }?.let { (plugin, failure) -> throw doesNotRun(plugin, failure) }
        error("No installed editor accepted ${file.name}")
    }

    /** What it shows is first drawn as it is placed, and a plugin may only then call what this version has not. */
    override suspend fun place(handle: Long, bounds: EditorBounds?) = try {
        super.place(handle, bounds)
    } catch (failure: LinkageError) {
        throw IllegalStateException("it and this version of {program} do not fit, one of them needs an update".loc("program" to product.name), failure)
    }

    /** What the person reads where [plugin] was made for another version of dittoCODE: which of the two needs an update, where that is known. */
    private fun doesNotRun(plugin: Plugin?, failure: Throwable): Exception {
        val said = when (failure) {
            is NewerPluginApi -> "the plugin {plugin} needs a newer version of {program}"
            is LinkageError -> "the plugin {plugin} does not run in this version of {program}: one of them needs an update"
            else -> "the plugin {plugin} does not run in this version of {program}: it needs a newer version of its own"
        }
        return IllegalStateException(said.loc("plugin" to plugin?.name, "program" to product.name), failure)
    }

    @Composable
    override fun Content(document: EditorDocument) {
        val view = checkNotNull(LocalSceneWindow.current)
        // A focused child HWND receives its own key events. Intercept host-level shortcuts (Ctrl+W, Ctrl+S, Ctrl+P,
        // Ctrl+Tab, etc.) before the embedded scene, then give the embedded editor first refusal, and forward any
        // remaining shortcut chords back to the host window's InputRouter.
        DisposableEffect(view, document) {
            val beforePreview = view.onPreviewKeyEvent
            val beforeKey = view.onKeyEvent
            val scopes = setOf(KeyScope.DOCUMENT, KeyScope.EVERYWHERE)
            val taps = DoubleTaps()
            val started = TimeSource.Monotonic.markNow()
            view.onPreviewKeyEvent = preview@{ event ->
                val tap = tapOf(taps, event, started.elapsedNow().inWholeMilliseconds)
                if (tap != null && parts.settings.keymap.command(tap) != null) {
                    forwardKey(document, EmbeddedKey(tap.key, preview = true, doubleTap = true))
                    return@preview true
                }
                if (event.type == KeyEventType.KeyDown) {
                    val chord = chordOf(event)
                    if (chord != null) {
                        val command = parts.settings.keymap.command(chord)
                        if (command != null && command in HOST_COMMANDS) {
                            forwardKey(
                                document,
                                EmbeddedKey(
                                    key = chord.key,
                                    control = chord.control,
                                    shift = chord.shift,
                                    alt = chord.alt,
                                    macControl = chord.macControl,
                                    preview = true,
                                ),
                            )
                            return@preview true
                        }
                    }
                }
                beforePreview(event)
            }
            view.onKeyEvent = key@{ event ->
                if (document.keyLeft(event) || beforeKey(event)) return@key true
                if (event.type != KeyEventType.KeyDown) return@key false
                val chord = chordOf(event) ?: return@key false
                fun runs(command: Command) = parts.settings.keymap.runs(command, chord, scopes)
                when {
                    runs(Command.UNDO) -> document.undo?.undo() != null
                    runs(Command.REDO) -> document.undo?.redo() != null
                    chord.control || chord.alt || chord.macControl || chord.key in KeyCodes.F1..KeyCodes.F12 -> {
                        forwardKey(
                            document,
                            EmbeddedKey(
                                key = chord.key,
                                control = chord.control,
                                shift = chord.shift,
                                alt = chord.alt,
                                macControl = chord.macControl,
                                preview = false,
                            ),
                        )
                        true
                    }
                    else -> false
                }
            }
            onDispose {
                view.onPreviewKeyEvent = beforePreview
                view.onKeyEvent = beforeKey
            }
        }
        CompositionLocalProvider(LocalIdeProduct provides product) {
            EditorTheme {
                Box(Modifier.fillMaxSize()) {
                    document.Content(Modifier.fillMaxSize())
                }
            }
        }
    }
}
