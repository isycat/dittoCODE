package ditto.ide

import com.isycat.editormodule.bridge.JvmBeside

/**
 * The JVM the native program starts inside itself on its first call (the module bridge), where the language tools that
 * run on the JVM run: dittoCODE's JVM program carried beside it, as its `ditto-ide` launcher runs it, opening no window.
 */
internal var jvmPart = JvmBeside("ditto-ide", listOf("-Djava.awt.headless=true"))
    private set

/** Configure the single shared VM before the first language or editor service uses it: its [options], and the [jars] at the end of its class path. */
fun configureEditorRuntime(options: List<String>, jars: List<String> = emptyList()) {
    jvmPart = JvmBeside("ditto-ide", options, jars)
}

fun <S : Any> editorService(codec: com.isycat.editormodule.services.ServiceCodec<S>, implementation: String): S =
    checkNotNull(jvmPart.service(codec, implementation)) { "This installation has no JVM runtime" }
