package ditto.ide.library

import toolkit.libraries.NativeLibraries

actual object ParserLibrary {
    actual val available: Boolean get() = true
    actual fun rustLineFolds(text: ByteArray): IntArray? = Jni.lineFolds(text)
    actual fun formatToml(text: ByteArray, path: ByteArray?, indent: ByteArray, config: ByteArray?, configDir: ByteArray?): ByteArray? =
        Jni.formatToml(text, path, indent, config, configDir)
    actual fun tomlSchema(path: ByteArray, config: ByteArray, configDir: ByteArray): ByteArray? = Jni.tomlSchema(path, config, configDir)
    actual fun drawSvg(data: ByteArray, directory: ByteArray?, width: Float, height: Float, density: Float): ByteArray? =
        Jni.drawSvg(data, directory, width, height, density)
}

/** The library's calls (jni.rs), from where the toolkit's native libraries load ([NativeLibraries]). */
internal object Jni {
    init {
        val library = NativeLibraries.file(Jni::class.java, "ditto/ide/native", "ditto-ide")
            ?: throw IllegalStateException("this build carries no native IDE library for ${NativeLibraries.platform()}")
        System.load(library.toAbsolutePath().toString())
    }

    @JvmStatic
    external fun lineFolds(utf8: ByteArray): IntArray?

    @JvmStatic
    external fun formatToml(text: ByteArray, path: ByteArray?, indent: ByteArray, config: ByteArray?, configDir: ByteArray?): ByteArray?

    @JvmStatic
    external fun tomlSchema(path: ByteArray, config: ByteArray, configDir: ByteArray): ByteArray?

    @JvmStatic
    external fun drawSvg(data: ByteArray, directory: ByteArray?, width: Float, height: Float, density: Float): ByteArray?
}
