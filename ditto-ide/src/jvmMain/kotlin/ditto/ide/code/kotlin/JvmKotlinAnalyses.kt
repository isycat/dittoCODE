package ditto.ide.code.kotlin

import java.nio.file.Path

/** Kotlin's analysis in the JVM ([KotlinAnalyses]): [KotlinColouring], called directly or through the module bridge. */
class JvmKotlinAnalyses : KotlinAnalyses {
    override suspend fun prepare(file: String, sourceDirectory: String?) = KotlinColouring.prepare(Path.of(file), sourceDirectory?.let(Path::of))

    override suspend fun colour(document: Long, file: String, text: String, sourceDirectory: String?, open: List<OpenText>) =
        KotlinColouring.colour(document, Path.of(file), text, sourceDirectory?.let(Path::of), open.paths())

    override suspend fun storedLines(file: String, text: String, sourceDirectory: String?, open: List<OpenText>) =
        KotlinColouring.storedLines(Path.of(file), text, sourceDirectory?.let(Path::of), open.paths())?.let(::KotlinLines)

    override suspend fun buildChanged(document: Long) = KotlinColouring.buildChanged(document)

    override suspend fun buildRead(revision: Long) = KotlinColouring.buildRead(revision)

    override suspend fun forget(document: Long) = KotlinColouring.forget(document)

    override suspend fun declarationExtensions() = KotlinDialects.declarationExtensions.toList()

    private fun List<OpenText>.paths(): Map<Path, String> = associate { Path.of(it.file) to it.text }
}

// The JVM program's analysis is its own: called directly.
internal actual val kotlinAnalyses: KotlinAnalyses? = JvmKotlinAnalyses()
