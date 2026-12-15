package ditto.ide

import com.isycat.editormodule.bridge.JvmBeside

/**
 * The JVM the native program starts inside itself on its first call (the module bridge), where the language tools that
 * run on the JVM run: dittoCODE's JVM program carried beside it, as its `ditto-ide` launcher runs it, opening no window.
 */
internal val jvmPart = JvmBeside("ditto-ide", listOf("-Djava.awt.headless=true"))
