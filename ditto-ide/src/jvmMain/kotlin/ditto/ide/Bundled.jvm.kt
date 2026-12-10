package ditto.ide

internal actual object Bundled {
    actual fun bytes(path: String): ByteArray? = Bundled::class.java.getResourceAsStream("/ditto/ide/$path")?.use { it.readAllBytes() }

    actual fun has(path: String): Boolean = Bundled::class.java.getResource("/ditto/ide/$path") != null
}
