package ditto.ide

import com.isycat.editormodule.bridge.ModuleBridge
import com.isycat.editormodule.services.ServiceCodec
import com.isycat.editormodule.services.ServicePart
import kotlinx.coroutines.runBlocking
import toolkit.files.FileKind
import toolkit.files.FilePath
import toolkit.files.Product
import toolkit.files.programDirectory
import toolkit.files.systemFiles

/**
 * The JVM the native program starts inside itself on its first call (the module bridge), where the language tools that
 * run on the JVM run: the JVM program's app directory and Java runtime beside it, as jpackage lays them out, run as the
 * JVM program's launcher runs them, with the jars and Java options its .cfg names ([Launch]). The JVM is told the
 * program's product and the person's directory of it, as the JVM program's launcher tells it, and opens no window. None
 * where the program carries no app directory, as a test's program does not.
 */
internal object JvmPart {
    private class Carried(val bridge: ModuleBridge, val classPath: List<String>)

    // The JVM program's launcher's .cfg, with the directory the program is in; null where the program carries none.
    private val launch: Pair<FilePath, Launch>? by lazy {
        runBlocking {
            val root = programDirectory() ?: return@runBlocking null
            val app = APP_DIRECTORIES.map(root::resolve).firstOrNull { systemFiles.kind(it.resolve(LAUNCH)) == FileKind.FILE } ?: return@runBlocking null
            root to Launch.read(systemFiles.read(app.resolve(LAUNCH)).decodeToString(), app = app.text, root = root.text)
        }
    }

    /** The Java options of the JVM program's launcher, as its .cfg names them; none where the program carries none. */
    val options: List<String> get() = launch?.second?.options.orEmpty()

    /** The JVM program's jars, as its .cfg names them, read without starting the JVM; none where the program carries none. */
    val classPath: List<String> get() = launch?.second?.classPath.orEmpty()

    private val carried: Carried? by lazy {
        runBlocking {
            val (root, launch) = launch ?: return@runBlocking null
            val runtime = RUNTIME_DIRECTORIES.map(root::resolve).firstOrNull { systemFiles.kind(it) == FileKind.DIRECTORY }?.text
            val options = launch.options + listOf(
                "-Dtoolkit.product=${Product.id}", "-Dtoolkit.company=${Product.company}",
                "-D${Product.id}.preferences.home=${Product.home().text}", "-Djava.awt.headless=true",
            )
            Carried(ModuleBridge(runtime, options), launch.classPath)
        }
    }

    /** The service [codec] speaks for, its JVM end [implementation]; null where the program carries no JVM. */
    fun <S : Any> service(codec: ServiceCodec<S>, implementation: String): S? =
        carried?.let { it.bridge.service(codec, ServicePart.Jvm(it.classPath, implementation)) }

    // The JVM program's launcher's options, in its app directory, as jpackage lays one out on Windows and on Linux.
    private const val LAUNCH = "ditto-ide.cfg"
    private val APP_DIRECTORIES = listOf("app", "lib/app")
    private val RUNTIME_DIRECTORIES = listOf("runtime", "lib/runtime")
}

/**
 * What a jpackage launcher's .cfg says to run: its jars in order ([classPath], one a line, the main jar first) and its
 * Java options, with `$APPDIR` (its app directory, [app]) and `$ROOTDIR` (the image, [root]) put in as its launcher puts them.
 */
internal class Launch(val classPath: List<String>, val options: List<String>) {
    companion object {
        fun read(cfg: String, app: String, root: String): Launch {
            fun placed(value: String) = value.replace("\$APPDIR", app).replace("\$ROOTDIR", root)
            val classPath = ArrayList<String>()
            val options = ArrayList<String>()
            var section = ""
            for (raw in cfg.lineSequence()) {
                val line = raw.trim()
                if (line.startsWith("[") && line.endsWith("]")) { section = line; continue }
                val key = line.substringBefore('=', "").trim()
                val value = line.substringAfter('=', "").trim()
                when {
                    section == "[Application]" && (key == "app.mainjar" || key == "app.classpath") ->
                        classPath += placed(value)
                    section == "[JavaOptions]" && key == "java-options" -> options += placed(value)
                }
            }
            return Launch(classPath.distinct(), options)
        }
    }
}
