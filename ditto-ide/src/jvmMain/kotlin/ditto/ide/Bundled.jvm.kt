package ditto.ide

import java.io.File

internal actual object Bundled {
    /**
     * Where a package keeps the files its jars left out (`ditto/ide` in it), so the native program and its Java carry them
     * once (ditto-ide-app's build, PackedJars); null where the jars have them all.
     */
    private val directory = System.getProperty("ditto.ide.files")?.let(::File)

    private fun file(path: String): File? = directory?.resolve("ditto/ide/$path")?.takeIf { it.isFile }

    actual fun bytes(path: String): ByteArray? =
        file(path)?.readBytes() ?: Bundled::class.java.getResourceAsStream(resource(path))?.use { it.readAllBytes() }

    actual fun has(path: String): Boolean = file(path) != null || Bundled::class.java.getResource(resource(path)) != null

    /** The ditto parts' fonts are in their library's jar, where it keeps them; all else is the IDE's own. */
    private fun resource(path: String) = if (path.startsWith("ditto-fonts/")) "/$path" else "/ditto/ide/$path"
}
