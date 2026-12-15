package ditto.ide

// A native program links its modules in, and gives them (LanguageModule.install).
internal actual fun foundModules(): List<LanguageModule> = emptyList()
