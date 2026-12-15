package ditto.ide.makefile

import ditto.ide.LanguageModule
import ditto.ide.LanguageModules

/** Makefiles' module, as a JVM finds it on its class path (META-INF/services). */
class MakefileModules : LanguageModules {
    override val modules: List<LanguageModule> get() = listOf(MakefileModule)
}
