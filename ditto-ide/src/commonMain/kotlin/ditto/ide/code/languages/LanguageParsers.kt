package ditto.ide.code.languages

import ditto.ide.code.FoldingProvider

/**
 * What languages take from parsers a build holds: the Kotlin compiler's PSI with the Kotlin dialects its class path brings
 * (on the JVM, natively in the JVM the program starts inside itself, and in a browser in the page's worker, where the page
 * was made with one), and IntelliJ IDEA's YAML lexer.
 */
expect object LanguageParsers {
    val kotlinFolding: FoldingProvider?

    /** The extensions of the Kotlin dialects' files ([ditto.ide.code.kotlin.KotlinDialect]). */
    val kotlinDialectExtensions: List<String>

    val yamlFolding: FoldingProvider?
}
