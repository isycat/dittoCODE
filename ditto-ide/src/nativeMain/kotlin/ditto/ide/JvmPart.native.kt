package ditto.ide

import com.isycat.editormodule.bridge.JvmBeside
import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCodec
import kotlin.concurrent.Volatile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import toolkit.files.FilePath
import toolkit.files.Product

/**
 * The JVM the native program starts inside itself on its first call (the module bridge), where the language tools that
 * run on the JVM run: dittoCODE's JVM program carried beside it, as its `ditto-ide` launcher runs it, opening no window,
 * unless the program gives another ([configureEditorRuntime]).
 */
internal var jvmPart = ownPart(emptyList(), emptyList())

private fun ownPart(options: List<String>, jars: List<String>): JvmPart {
    val given = listOf("-Djava.awt.headless=true") + options
    val beside = JvmBeside("ditto-ide", given, jars)
    // A plugin's jars are loaded as the program runs, which only Java can.
    if (jars.isNotEmpty()) return JvmPart(beside)
    // Java counts builds read from above all the library did: what waits for the next has it as Java takes over.
    return JvmPart(beside, options, JvmBeside("ditto-ide", given + "-Dditto.ide.revisions=1000000"))
}

/**
 * [beside] as the editor asks it, which knows whether it was [asked] for a service: what answered then answers from then
 * on. Where the program carries the same code compiled natively ([AnalysisLibrary]), that answers, and Java, not started,
 * once it can't: [behind] it then. Not where [libraryOptions], what the library is told besides, is null. It is beside
 * the program's jars, if not at [libraryFile].
 */
internal class JvmPart(
    private val beside: JvmBeside, private val libraryOptions: List<String>? = null, private val behind: JvmBeside = beside,
    private val libraryFile: FilePath? = null,
) {
    @Volatile
    var asked = false
        private set

    /** Whether the analysis library answers, not Java. */
    val libraryAnswers: Boolean get() = library?.gone == false

    val carried: Boolean get() = beside.carried
    val launcherOptions: List<String> get() = beside.launcherOptions
    val classPath: List<String> get() = beside.classPath

    private val library: AnalysisLibrary? by lazy {
        val options = libraryOptions ?: return@lazy null
        val app = classPath.firstOrNull()?.let(FilePath::of)?.parent ?: return@lazy null
        val file = libraryFile ?: app.resolve(AnalysisLibrary.FILE)
        if (!Disk.isFile(file)) return@lazy null
        // jpackage's runtime, beside the app directory; a bundle's in a bundle of its own.
        val runtime = app.parent?.resolve(if (Disk.mac) "runtime/Contents/Home" else "runtime")
        // Those Java takes from the environment too.
        val environment = listOf("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS").flatMap { Disk.environment(it).orEmpty().split(' ') }
        val given = (launcherOptions + options + environment).filter { it.startsWith("-D") && '=' in it }.associate { it.removePrefix("-D").substringBefore('=') to it.substringAfter('=') }
        val own = mapOf(
            "java.home" to runtime?.text.orEmpty(), "java.class.path" to classPath.joinToString(Disk.pathSeparator.toString()),
            "toolkit.product" to Product.id, "toolkit.company" to Product.company, "${Product.id}.preferences.home" to Product.home().text,
        )
        AnalysisLibrary(file, own + given) { behind.service(GradleRunnerCodec, GradleRunnerCodec.IMPLEMENTATION) }
    }

    fun <S : Any> service(codec: ServiceCodec<S>, implementation: String): S? {
        asked = true
        val library = library ?: return beside.service(codec, implementation)
        val java by lazy { behind.service(codec, implementation) }
        val taking = Mutex()
        return codec.client { method, request ->
            library.call(codec, method, request) ?: run {
                val java = checkNotNull(java) { "This installation has no JVM runtime" }
                suspend fun ask(method: Int, request: ByteArray) = MessageWriter().also { codec.dispatch(java, method, MessageReader(request), it) }.toBytes()
                // What the library was asked to follow, Java follows from here on.
                taking.withLock { for (followed in library.followed(codec)) ask(0, followed) }
                ask(method, request)
            }
        }
    }
}

/** Configure the single shared VM before the first language or editor service uses it: its [options], and the [jars] at the end of its class path. */
fun configureEditorRuntime(options: List<String>, jars: List<String> = emptyList()) =
    configureEditorRuntime(ownPart(options, jars))

/**
 * Has the editor use [jvm], the JVM a program that embeds it runs beside itself, as a process holds one: Kotlin's
 * analysis, folding and formatting, Go to Symbol and the Gradle builds are answered there. Its class path holds
 * ditto-ide's JVM jars, and the program's Kotlin dialects. The editor's own settings (`ditto.ide.rustAnalyzer`) are read
 * from its launcher's Java options. Called as the program starts, before a document opens; it does not start the JVM.
 */
fun configureEditorRuntime(jvm: JvmBeside) = configureEditorRuntime(JvmPart(jvm))

private fun configureEditorRuntime(part: JvmPart) {
    check(!jvmPart.asked) { "the editor's JVM is given before the first language or editor service uses it" }
    jvmPart = part
}

fun <S : Any> editorService(codec: ServiceCodec<S>, implementation: String): S =
    checkNotNull(jvmPart.service(codec, implementation)) { "This installation has no JVM runtime" }
