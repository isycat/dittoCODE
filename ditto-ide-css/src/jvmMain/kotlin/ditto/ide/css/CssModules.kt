package ditto.ide.css

import ditto.ide.LanguageModule
import ditto.ide.LanguageModules

/** CSS's module, as a JVM finds it on its class path (META-INF/services). */
class CssModules : LanguageModules {
    override val modules: List<LanguageModule> get() = listOf(CssModule)
}
