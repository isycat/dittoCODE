package ditto.ide

/**
 * The language modules a build module brings, as a JVM finds them on its class path where no program gave the editor
 * its modules ([LanguageModule.install]): the JVM part of the native program, a test. Each such build module names its
 * own in `META-INF/services/ditto.ide.LanguageModules`.
 */
interface LanguageModules {
    val modules: List<LanguageModule>
}

/** The modules this process finds of itself where none were given: on the JVM, those on its class path; natively none. */
internal expect fun foundModules(): List<LanguageModule>
