package ditto.ide.svg

import ditto.ide.LanguageModule
import ditto.ide.LanguageModules

/** SVG's module, as a JVM finds it on its class path (META-INF/services). */
class SvgModules : LanguageModules {
    override val modules: List<LanguageModule> get() = listOf(SvgModule)
}
