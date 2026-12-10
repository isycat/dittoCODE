package ditto.ide

/**
 * The files dittoCODE ships with it (its grammars, themes, colour schemes, fonts and icons), by their path under
 * `ditto/ide/` (`fonts/SourceCodePro-Regular.ttf`): on the JVM from its class path, natively from beside the program
 * ([toolkit.files.programDirectory]).
 */
internal expect object Bundled {
    /** The bytes of the file at [path]; null where none is shipped. */
    fun bytes(path: String): ByteArray?

    /** Whether a file is shipped at [path]. */
    fun has(path: String): Boolean
}

/** The text of the file at [path] (UTF-8); null where none is shipped. */
internal fun Bundled.text(path: String): String? = bytes(path)?.decodeToString()
