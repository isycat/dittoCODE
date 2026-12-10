package ditto.ide

import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.runBlocking
import toolkit.files.FileKind
import toolkit.files.FilePath
import toolkit.files.systemFiles

@OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)
internal actual object Disk {
    actual fun text(file: FilePath): String? = runBlocking {
        if (systemFiles.kind(file) != FileKind.FILE) null else runCatching { systemFiles.read(file).decodeToString() }.getOrNull()
    }

    actual fun exists(path: FilePath): Boolean = runBlocking { systemFiles.kind(path) != null }

    actual fun isDirectory(path: FilePath): Boolean = runBlocking { systemFiles.kind(path) == FileKind.DIRECTORY }

    actual fun list(directory: FilePath): List<FilePath> = runBlocking {
        if (systemFiles.kind(directory) != FileKind.DIRECTORY) emptyList() else runCatching { systemFiles.entries(directory).map { it.path } }.getOrDefault(emptyList())
    }

    actual fun modified(path: FilePath): Long = runBlocking { runCatching { systemFiles.modified(path) }.getOrNull() ?: 0L }

    actual fun makeDirectories(directory: FilePath) = runBlocking { systemFiles.makeDirectories(directory) }

    actual fun copy(from: FilePath, to: FilePath) = runBlocking { systemFiles.write(to, systemFiles.read(from)) }

    actual val home: FilePath
        get() = FilePath.of((if (Platform.osFamily == OsFamily.WINDOWS) environment("USERPROFILE") else environment("HOME")) ?: "/")

    actual fun environment(name: String): String? = platform.posix.getenv(name)?.toKString()

    actual val pathSeparator: Char = if (Platform.osFamily == OsFamily.WINDOWS) ';' else ':'

    actual fun property(name: String): String? = null

    actual val mac: Boolean = Platform.osFamily == OsFamily.MACOSX
    actual val windows: Boolean = Platform.osFamily == OsFamily.WINDOWS
}
