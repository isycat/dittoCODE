package ditto.ide

import com.isycat.editormodule.bridge.JvmBeside
import com.isycat.editormodule.services.ServiceCodec
import kotlin.concurrent.Volatile

/**
 * The JVM the native program starts inside itself on its first call (the module bridge), where the language tools that
 * run on the JVM run: dittoCODE's JVM program carried beside it, as its `ditto-ide` launcher runs it, opening no window,
 * unless the program gives another ([configureEditorRuntime]).
 */
internal var jvmPart = JvmPart(JvmBeside("ditto-ide", listOf("-Djava.awt.headless=true")))

/** [beside] as the editor asks it, which knows whether it was [asked] for a service: what answered then answers from then on. */
internal class JvmPart(private val beside: JvmBeside) {
    @Volatile
    var asked = false
        private set

    val carried: Boolean get() = beside.carried
    val launcherOptions: List<String> get() = beside.launcherOptions
    val classPath: List<String> get() = beside.classPath

    fun <S : Any> service(codec: ServiceCodec<S>, implementation: String): S? {
        asked = true
        return beside.service(codec, implementation)
    }
}

/** Configure the single shared VM before the first language or editor service uses it: its [options], and the [jars] at the end of its class path. */
fun configureEditorRuntime(options: List<String>, jars: List<String> = emptyList()) =
    configureEditorRuntime(JvmBeside("ditto-ide", options, jars))

/**
 * Has the editor use [jvm], the JVM a program that embeds it runs beside itself, as a process holds one: Kotlin's
 * analysis, folding and formatting, Go to Symbol and the Gradle builds are answered there. Its class path holds
 * ditto-ide's JVM jars, and the program's Kotlin dialects. The editor's own settings (`ditto.ide.rustAnalyzer`) are read
 * from its launcher's Java options. Called as the program starts, before a document opens; it does not start the JVM.
 */
fun configureEditorRuntime(jvm: JvmBeside) {
    check(!jvmPart.asked) { "the editor's JVM is given before the first language or editor service uses it" }
    jvmPart = JvmPart(jvm)
}

fun <S : Any> editorService(codec: ServiceCodec<S>, implementation: String): S =
    checkNotNull(jvmPart.service(codec, implementation)) { "This installation has no JVM runtime" }
