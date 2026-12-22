package ditto.ide.code.languages

import ditto.ide.code.FoldingProvider

/**
 * What languages take from parsers a build holds: the Kotlin compiler's PSI with the Kotlin dialects its class path brings
 * (on the JVM, and natively in the JVM the program starts inside itself), and IntelliJ IDEA's YAML lexer. The browser's
 * build has no Kotlin parser, so Kotlin is coloured there but not folded.
 */
expect object LanguageParsers {
    val kotlinFolding: FoldingProvider?

    /** The extensions of the Kotlin dialects' files ([ditto.ide.code.kotlin.KotlinDialect]). */
    val kotlinDialectExtensions: List<String>

    val yamlFolding: FoldingProvider?
}
