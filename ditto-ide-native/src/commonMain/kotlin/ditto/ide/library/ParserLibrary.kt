package ditto.ide.library

/**
 * dittoCODE's native IDE library: rust-analyzer's own parser and folding, Taplo, TOML's formatter, and resvg, which draws SVG (the crate in
 * src/native). Texts go in and come out as UTF-8. On the JVM it loads at its first call; natively it is linked in;
 * a page's program starts it from the module it ships beside it.
 */
expect object ParserLibrary {
    /** Whether the library is there: always but in a page whose program did not start it. Its calls give null there. */
    val available: Boolean

    /**
     * The first and last line (counted from 0) of each fold rust-analyzer's language server gives VS Code for the Rust
     * [text], one after another; null where the text is not UTF-8 or the folding failed.
     */
    fun rustLineFolds(text: ByteArray): IntArray?

    /**
     * [text] formatted by Taplo, with the file's [path], the editor's [indent] and the configuration's text and directory
     * (null where there is none): `0` and the formatted text, or `1` and why the configuration could not be read; null
     * where a text is not UTF-8 or the formatter failed.
     */
    fun formatToml(text: ByteArray, path: ByteArray?, indent: ByteArray, config: ByteArray?, configDir: ByteArray?): ByteArray?

    /**
     * The schema of the file at [path] by its Taplo configuration (text and directory): `n` none, `o` schemas off, `u` and a
     * URL, `p` and a path, `e` and why not; null where a text is not UTF-8.
     */
    fun tomlSchema(path: ByteArray, config: ByteArray, configDir: ByteArray): ByteArray?

    /**
     * The SVG [data] drawn by resvg to fit [width] by [height] (0: as it is) and never larger than it is, [density] device
     * pixels to each of its own, the files it names read from [directory] (null for none): `0`, its width and height
     * (floats), the picture's width and height in pixels (ints), all little-endian, and its pixels, premultiplied RGBA; or
     * `1` and why it could not be drawn. Null where the drawing failed, and in a page, whose browser draws SVG itself.
     */
    fun drawSvg(data: ByteArray, directory: ByteArray?, width: Float, height: Float, density: Float): ByteArray?
}
