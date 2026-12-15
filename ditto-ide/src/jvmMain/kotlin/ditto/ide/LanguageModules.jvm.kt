package ditto.ide

import java.util.ServiceLoader

internal actual fun foundModules(): List<LanguageModule> =
    ServiceLoader.load(LanguageModules::class.java, LanguageModules::class.java.classLoader).flatMap { it.modules }
