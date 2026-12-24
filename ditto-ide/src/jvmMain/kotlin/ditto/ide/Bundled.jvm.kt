package ditto.ide

internal actual object Bundled {
    actual fun bytes(path: String): ByteArray? = Bundled::class.java.getResourceAsStream(resource(path))?.use { it.readAllBytes() }

    actual fun has(path: String): Boolean = Bundled::class.java.getResource(resource(path)) != null

    /** The ditto parts' fonts are in their library's jar, where it keeps them; all else is the IDE's own. */
    private fun resource(path: String) = if (path.startsWith("ditto-fonts/")) "/$path" else "/ditto/ide/$path"
}
