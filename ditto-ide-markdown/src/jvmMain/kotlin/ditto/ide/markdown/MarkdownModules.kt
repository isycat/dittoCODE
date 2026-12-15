package ditto.ide.markdown

import ditto.ide.LanguageModule
import ditto.ide.LanguageModules

/** Markdown's module, as a JVM finds it on its class path (META-INF/services). */
class MarkdownModules : LanguageModules {
    override val modules: List<LanguageModule> get() = listOf(MarkdownModule)
}
