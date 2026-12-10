package ditto.commonmark

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.posix.SEEK_END
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell

// Tests only: the standard library reads no files off the JVM, so the C library's do.
@OptIn(ExperimentalForeignApi::class)
actual fun testResource(name: String): String {
    val path = "src/commonTest/resources/$name"
    val file = fopen(path, "rb") ?: error("cannot open $path")
    try {
        fseek(file, 0, SEEK_END)
        val size = ftell(file).toInt()
        fseek(file, 0, SEEK_SET)
        val bytes = ByteArray(size)
        if (size > 0) {
            val read = bytes.usePinned { fread(it.addressOf(0), 1u, size.toULong(), file) }
            check(read.toInt() == size) { "read $read of $size bytes of $path" }
        }
        return bytes.decodeToString()
    } finally {
        fclose(file)
    }
}
