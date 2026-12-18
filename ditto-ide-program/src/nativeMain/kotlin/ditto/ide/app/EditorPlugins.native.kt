package ditto.ide.app

import com.isycat.editormodule.bridge.JvmBeside
import com.isycat.editormodule.bridge.JvmLaunch
import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.extension.EditorExtensionHost
import com.isycat.editormodule.extension.EditorModuleApi
import com.isycat.editormodule.extension.FileDocumentType
import com.isycat.editormodule.frame.DocumentServiceCodec
import com.isycat.editormodule.frame.EmbeddedDocument
import ditto.ide.Disk
import ditto.ide.plugins.Plugins
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import toolkit.ui.Icons

internal object EditorPlugins : EditorExtension, FileDocumentType {
    override val id = "ditto.ide.pluginEditors"
    override val apiVersion = EditorModuleApi.VERSION
    override val name = "Editor plugins"
    override val icon get() = Icons.File
    override var extensions: List<String> = emptyList()
        private set
    private val service by lazy { ditto.ide.editorService(DocumentServiceCodec, "ditto.ide.app.JvmPluginDocuments") }

    override fun install(host: EditorExtensionHost) {
        if (extensions.isNotEmpty()) host.files(this)
    }

    override suspend fun open(context: DocumentContext, file: FilePath): EditorDocument {
        val documents = withContext(Dispatchers.IO) { service }
        return EmbeddedDocument.open(documents, file, context.workspace, context.scope) {
            context.log.error("Editor failed for ${file.name}", it)
        }
    }

    /** Read manifests and prepare VM options. The native window never waits for a JVM to start. */
    fun configure() {
        val single = Disk.environment("TOOLKIT_SINGLE_FILE")
        val launcher = single?.let(FilePath::of)?.takeIf {
            it.isAbsolute && (it.name == "ditto-ide" || it.name.equals("ditto-ide.exe", ignoreCase = true))
        }
        val beside = launcher?.parent?.resolve(Plugins.DIRECTORY)
        val extra = listOfNotNull(beside) - Plugins.directories().toSet()
        val plugins = (Plugins.read(extra) + Plugins.all).filter { it.editorExtensions.isNotEmpty() }
        if (plugins.isEmpty()) return

        val program = JvmBeside("ditto-ide")
        if (!program.carried) return
        val options = mutableListOf<String>()
        val jars = mutableListOf<String>()
        for (plugin in plugins) {
            val dir = plugin.directory
            val cfg = Disk.text(dir.resolve("editor.cfg")) ?: continue
            val runtime = JvmLaunch.read(cfg, dir.text, dir.text)
            // A plugin can bring tools that require a jar on the application class path. Its editor stays isolated.
            for (entry in runtime.classPath) {
                val jar = FilePath.of(entry)
                if (jar.startsWith(dir) && jar.extension == "jar" && Disk.isFile(jar)) jars += jar.text
            }
            options += runtime.options.filter { it.startsWith("-D") && '=' in it && !it.startsWith("-Djava.") }
        }
        if (jars.isNotEmpty()) {
            // The packaged cache was trained on the original application class path.
            if (program.launcherOptions.any { it.startsWith("-XX:AOTCache=") }) options += "-XX:AOTMode=off"
            options += "-Djava.class.path=" + (program.classPath + jars).joinToString(Disk.pathSeparator.toString())
        }
        if (launcher != null) options += "-Djpackage.app-path=$single"
        val desktop = when {
            Disk.windows -> "sun.awt.windows"
            Disk.mac -> "sun.lwawt.macosx"
            else -> "sun.awt.X11"
        }
        options += "--add-exports=java.desktop/$desktop=ALL-UNNAMED"
        ditto.ide.configureEditorRuntime(options)
        extensions = plugins.flatMap { it.editorExtensions }.distinct()
    }
}
