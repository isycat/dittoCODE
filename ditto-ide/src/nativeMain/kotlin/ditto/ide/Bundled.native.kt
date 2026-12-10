package ditto.ide

import kotlinx.coroutines.runBlocking
import toolkit.files.FileKind
import toolkit.files.FileProblem
import toolkit.files.programDirectory
import toolkit.files.systemFiles

// The packaged program carries them in ditto/ide beside its executable, as the JVM program carries them in its jar.
internal actual object Bundled {
    private val root = programDirectory()?.resolve("ditto/ide")

    actual fun bytes(path: String): ByteArray? {
        val file = root?.resolve(path) ?: return null
        return try {
            runBlocking { systemFiles.read(file) }
        } catch (_: FileProblem) {
            null
        }
    }

    actual fun has(path: String): Boolean {
        val file = root?.resolve(path) ?: return false
        return runBlocking { systemFiles.kind(file) } == FileKind.FILE
    }
}
