package ditto.ide.code.languages

import ditto.ide.code.FoldingProvider

/**
 * What languages take from parsers a build holds: on the JVM, the Kotlin compiler's PSI with the Kotlin dialects its
 * class path brings, rust-analyzer's parser in dittoCODE's native library and IntelliJ IDEA's YAML lexer. Natively none
 * is there yet, so those languages are coloured but not folded (IDE-NATIVE-START).
 */
internal expect object LanguageParsers {
    val kotlinFolding: FoldingProvider?

    /** The extensions of the Kotlin dialects' files ([ditto.ide.code.kotlin.KotlinDialect]). */
    val kotlinDialectExtensions: List<String>

    val rustFolding: FoldingProvider?

    val yamlFolding: FoldingProvider?
}
