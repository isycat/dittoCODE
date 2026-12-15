package ditto.ide.slang

import ditto.ide.LanguageModule
import ditto.ide.LanguageModules

/** Slang's module, as a JVM finds it on its class path (META-INF/services): the native program's JVM part formats Slang with it. */
class SlangModules : LanguageModules {
    override val modules: List<LanguageModule> get() = listOf(SlangModule)
}
