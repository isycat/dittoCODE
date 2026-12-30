package ditto.ide

import com.isycat.editormodule.bridge.JvmBeside
import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCalls
import com.isycat.editormodule.services.ServiceCodec
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import toolkit.files.Product

/**
 * The JVM the native program starts inside itself on its first call (the module bridge), where the language tools that
 * run on the JVM run: dittoCODE's JVM program carried beside it, as its `ditto-ide` launcher runs it, opening no window,
 * unless the program gives another ([configureEditorRuntime]).
 */
internal var jvmPart = ownPart(emptyList(), emptyList(), drawing = false)

/** dittoCODE's own Java, [drawing] where a plugin's editor draws in the program's window: headless, it could not. */
private fun ownPart(options: List<String>, jars: List<String>, drawing: Boolean): JvmPart {
    val given = if (drawing) options else listOf("-Djava.awt.headless=true") + options
    val beside = JvmBeside("ditto-ide", given, jars)
    // Jars a plugin puts on the program's own class path may change what Kotlin is read as, and only Java can load them.
    if (jars.isNotEmpty()) return JvmPart(beside)
    // Java counts builds read from above all the library did: what waits for the next has it as Java takes over.
    return JvmPart(beside, options, JvmBeside("ditto-ide", given + "-Dditto.ide.revisions=1000000"))
}

/**
 * [beside] as the editor asks it, which knows whether it was [asked] for a service: what answered then answers from then
 * on. Where the program carries the same code compiled natively ([AnalysisLibrary]), that answers the analysis' services
 * ([AnalysisMessages.services]), and Java, not started, once it can't: [behind] it then. Any other service is Java's.
 * Not where [libraryOptions], what the library is told besides, is null. It is beside the program's jars, if not at
 * [libraryFile].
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

    /** Starts loading the native analysis library (if present) off the UI thread; never starts Java. */
    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
    fun warmLibrary() {
        GlobalScope.launch(Dispatchers.IO) { library?.warm() }
    }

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

    private val lock = SynchronizedObject()
    private val calls = HashMap<String, ServiceCalls>()

    /** The service [codec] speaks for, on the JVM [implementation]; null where the program carries no JVM. Nothing starts before its first call. */
    fun <S : Any> service(codec: ServiceCodec<S>, implementation: String): S? = if (carried) codec.client(calls(codec, implementation)) else null

    /** [service]'s calls, as messages. */
    fun <S : Any> calls(codec: ServiceCodec<S>, implementation: String): ServiceCalls = synchronized(lock) { calls.getOrPut(codec.id) { answered(codec, implementation) } }

    private fun <S : Any> answered(codec: ServiceCodec<S>, implementation: String): ServiceCalls {
        val java by lazy { behind.service(codec, implementation) }
        val taking = Mutex()
        // Starting either, and looking for the library, takes a while: never on the thread that asks.
        suspend fun java(method: Int, request: ByteArray): ByteArray {
            val service = checkNotNull(withContext(Dispatchers.IO) { java }) { "This installation has no JVM runtime" }
            return MessageWriter().also { codec.dispatch(service, method, MessageReader(request), it) }.toBytes()
        }
        return ServiceCalls { method, request ->
            asked = true
            // Java starts beside the library for a service of its own, a plugin's editor: Kotlin stays the library's.
            val library = if (codec in AnalysisMessages.services) withContext(Dispatchers.IO) { library } else null
            library?.call(codec, method, request) ?: run {
                // What the library was asked to follow, Java follows from here on.
                if (library != null) taking.withLock { for (followed in library.followed(codec)) java(0, followed) }
                java(method, request)
            }
        }
    }
}

/** Configure the single shared VM before the first language or editor service uses it: its [options], and the [jars] at the end of its class path. */
fun configureEditorRuntime(options: List<String>, jars: List<String> = emptyList()) =
    configureEditorRuntime(ownPart(options, jars, drawing = true))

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

/** Pre-warms the native Kotlin analysis library (if carried) in parallel with window startup; never starts Java. */
fun warmEditorAnalysis() {
    jvmPart.warmLibrary()
}
