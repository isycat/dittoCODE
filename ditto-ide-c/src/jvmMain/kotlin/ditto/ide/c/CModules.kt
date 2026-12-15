package ditto.ide.c

import ditto.ide.LanguageModule
import ditto.ide.LanguageModules

/** C' module, as a JVM finds it on its class path (META-INF/services). */
class CModules : LanguageModules {
    override val modules: List<LanguageModule> get() = listOf(CModule)
}
