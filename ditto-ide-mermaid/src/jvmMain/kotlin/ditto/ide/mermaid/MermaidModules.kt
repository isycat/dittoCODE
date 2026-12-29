package ditto.ide.mermaid

import ditto.ide.LanguageModule
import ditto.ide.LanguageModules

/** Mermaid's module, as a JVM finds it on its class path (META-INF/services). */
class MermaidModules : LanguageModules {
    override val modules: List<LanguageModule> get() = listOf(MermaidModule)
}
