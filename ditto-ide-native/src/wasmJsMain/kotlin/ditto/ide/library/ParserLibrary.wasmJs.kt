package ditto.ide.library

/** The library is not built for the browser. */
actual object ParserLibrary {
    actual val available: Boolean get() = false
    actual fun rustLineFolds(text: ByteArray): IntArray? = null
    actual fun formatToml(text: ByteArray, path: ByteArray?, indent: ByteArray, config: ByteArray?, configDir: ByteArray?): ByteArray? = null
    actual fun tomlSchema(path: ByteArray, config: ByteArray, configDir: ByteArray): ByteArray? = null
    actual fun drawSvg(data: ByteArray, directory: ByteArray?, width: Float, height: Float, density: Float): ByteArray? = null
}
