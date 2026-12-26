package ditto.ide.code.kotlin

/**
 * The calls a page makes to its Kotlin analysis (ditto-ide-kotlin-web), which answers for more than one service: a call's
 * number is its service's number here and its codec's of the call. [KotlinAnalysesCodec]'s are its own.
 */
object PageKotlin {
    /** The page's files that changed: how many, and of each its path, whether it is there, and then when it changed and its bytes. */
    const val FILES = -1

    /** [ditto.ide.code.LanguageFoldingCodec]'s. */
    const val FOLDING = 100

    /** [ditto.ide.code.LanguageFormatsCodec]'s. */
    const val FORMATS = 200

    /** [KotlinSymbolsCodec]'s. */
    const val SYMBOLS = 300
}
