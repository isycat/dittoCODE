package ditto.ide.code.rust

import toolkit.libraries.NativeLibraries

/**
 * Rust as rust-analyzer reads it: its own parser and folding, in the IDE's native library (ditto-ide-native),
 * loaded once, where the toolkit's native libraries load from (NativeLibraries).
 */
object RustSyntax {
    init {
        val library = NativeLibraries.file(RustSyntax::class.java, "ditto/ide/native", "ditto-ide")
            ?: throw IllegalStateException("this build carries no native IDE library for ${NativeLibraries.platform()}")
        System.load(library.toAbsolutePath().toString())
    }

    /**
     * The first and last line (counted from 0) of each fold rust-analyzer's language server gives VS Code for the
     * UTF-8 text [utf8], one after another; null where the text is not UTF-8 or the folding failed.
     */
    @JvmStatic
    external fun lineFolds(utf8: ByteArray): IntArray?

    /** The folds of [text], as [lineFolds] gives them. */
    fun lineFolds(text: String): IntArray = lineFolds(text.encodeToByteArray()) ?: error("rust-analyzer could not fold this text")

    /**
     * The outline rust-analyzer's language server gives VS Code for the UTF-8 text [utf8] (`file_structure`, locals
     * left out), encoded as ditto-ide-native's `structure` says; null where the text is not UTF-8 or reading it failed.
     */
    @JvmStatic
    external fun structure(utf8: ByteArray): ByteArray?
}
