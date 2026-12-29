package ditto.ide.app

/** A tar archive's files, by their paths: what the page's build packed for the program (`webFiles`). */
internal object Tar {
    private const val BLOCK = 512

    fun files(archive: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        var at = 0
        var longName: String? = null
        while (at + BLOCK <= archive.size && archive[at] != 0.toByte()) {
            val size = text(archive, at + 124, 12).trim().toInt(8)
            val type = archive[at + 156].toInt().toChar()
            val data = at + BLOCK
            when (type) {
                // GNU's long name: the next entry's, where it is longer than the header holds.
                'L' -> longName = archive.decodeToString(data, data + size).trimEnd('\u0000')
                '0', '\u0000' -> {
                    val prefix = text(archive, at + 345, 155)
                    val name = longName ?: (if (prefix.isEmpty()) "" else "$prefix/") + text(archive, at, 100)
                    out[name] = archive.copyOfRange(data, data + size)
                    longName = null
                }
                else -> longName = null
            }
            at = data + (size + BLOCK - 1) / BLOCK * BLOCK
        }
        return out
    }

    /** The text of a header's field: up to its first zero byte. */
    private fun text(archive: ByteArray, at: Int, length: Int): String {
        var end = at
        while (end < at + length && archive[end] != 0.toByte()) end++
        return archive.decodeToString(at, end)
    }
}
