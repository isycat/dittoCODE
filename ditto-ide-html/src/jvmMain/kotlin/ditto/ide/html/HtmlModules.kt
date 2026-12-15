package ditto.ide.html

import ditto.ide.LanguageModule
import ditto.ide.LanguageModules

/** HTML's module, as a JVM finds it on its class path (META-INF/services). */
class HtmlModules : LanguageModules {
    override val modules: List<LanguageModule> get() = listOf(HtmlModule)
}
