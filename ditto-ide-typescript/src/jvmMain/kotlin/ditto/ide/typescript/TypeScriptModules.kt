package ditto.ide.typescript

import ditto.ide.LanguageModule
import ditto.ide.LanguageModules

/** TypeScript and JavaScript' module, as a JVM finds it on its class path (META-INF/services). */
class TypeScriptModules : LanguageModules {
    override val modules: List<LanguageModule> get() = listOf(TypeScriptModule)
}
