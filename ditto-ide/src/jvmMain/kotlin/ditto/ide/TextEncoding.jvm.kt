package ditto.ide

internal actual fun utf8(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)
