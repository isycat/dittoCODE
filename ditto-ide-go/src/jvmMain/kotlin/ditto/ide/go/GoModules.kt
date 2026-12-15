package ditto.ide.go

import ditto.ide.LanguageModule
import ditto.ide.LanguageModules

/** Go' module, as a JVM finds it on its class path (META-INF/services). */
class GoModules : LanguageModules {
    override val modules: List<LanguageModule> get() = listOf(GoModule)
}
