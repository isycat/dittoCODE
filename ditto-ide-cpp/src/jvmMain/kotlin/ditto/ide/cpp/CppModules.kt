package ditto.ide.cpp

import ditto.ide.LanguageModule
import ditto.ide.LanguageModules

/** C++' module, as a JVM finds it on its class path (META-INF/services). */
class CppModules : LanguageModules {
    override val modules: List<LanguageModule> get() = listOf(CppModule)
}
