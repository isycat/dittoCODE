package ditto.ide.gradle

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/**
 * The fingerprint a [GradleModel] is kept by: what its build files hold, and what the build's own code (included builds,
 * `buildSrc`) is, by each file's size and time. A build whose fingerprint is unchanged gives the same model, so it is
 * never asked again; one whose files changed is read again.
 */
internal object BuildFiles {
    /** The fingerprint of [files] (by what each holds) and of the directories [code] (by their files' sizes and times). */
    fun fingerprint(files: List<String>, code: List<String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for (path in files) {
            digest.update(path.toByteArray())
            val file = File(path)
            if (file.isFile) digest.update(file.readBytes()) else digest.update(MISSING)
        }
        for (directory in code) {
            digest.update(directory.toByteArray())
            walk(Path.of(directory)) { file ->
                digest.update(file.toString().toByteArray())
                val attributes = runCatching { Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes::class.java) }.getOrNull()
                digest.update(longBytes(attributes?.size() ?: -1))
                digest.update(longBytes(attributes?.lastModifiedTime()?.toMillis() ?: -1))
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * What [fingerprint] reads, by size and time only: a stamp that changes whenever a file it reads may have, checked
     * every few seconds at the cost of a few file attributes, before anything is read.
     */
    fun stamp(files: List<String>, code: List<String>): Long {
        var stamp = 1L
        for (path in files) {
            val file = File(path)
            stamp = stamp * 31 + file.length()
            stamp = stamp * 31 + file.lastModified()
        }
        for (directory in code) walk(Path.of(directory)) { file ->
            val at = file.toFile()
            stamp = stamp * 31 + file.hashCode()
            stamp = stamp * 31 + at.length()
            stamp = stamp * 31 + at.lastModified()
        }
        return stamp
    }

    /** Whether a directory named [name] holds what tools make, which is no build's source. */
    fun isMade(name: String): Boolean = name in MADE

    /** [visit] for every file under [directory] but what tools make (`build`, `.gradle`, `.git`, `.kotlin`, `out`), in a set order. */
    private fun walk(directory: Path, visit: (Path) -> Unit) {
        val children = runCatching { Files.list(directory).use { it.sorted().toList() } }.getOrDefault(emptyList())
        for (child in children) {
            if (Files.isDirectory(child)) {
                if (!isMade(child.fileName.toString())) walk(child, visit)
            } else visit(child)
        }
    }

    private val MADE = setOf("build", ".gradle", ".git", ".kotlin", "out", ".idea", "node_modules")
    private val MISSING = byteArrayOf(0)
    private fun longBytes(value: Long) = ByteArray(8) { (value ushr (it * 8)).toByte() }
}
