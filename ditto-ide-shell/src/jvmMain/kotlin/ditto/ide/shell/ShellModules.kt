package ditto.ide.shell

import ditto.ide.LanguageModule
import ditto.ide.LanguageModules

/** Shell scripts' module, as a JVM finds it on its class path (META-INF/services). */
class ShellModules : LanguageModules {
    override val modules: List<LanguageModule> get() = listOf(ShellModule)
}
