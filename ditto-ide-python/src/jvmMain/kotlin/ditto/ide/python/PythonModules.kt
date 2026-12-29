package ditto.ide.python

import ditto.ide.LanguageModule
import ditto.ide.LanguageModules

/** Python's module, as a JVM finds it on its class path (META-INF/services). */
class PythonModules : LanguageModules {
    override val modules: List<LanguageModule> get() = listOf(PythonModule)
}
