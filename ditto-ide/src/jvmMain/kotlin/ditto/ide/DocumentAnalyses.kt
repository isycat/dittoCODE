package ditto.ide

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import ditto.ide.code.kotlin.KotlinColouring
import toolkit.files.FilePath
import toolkit.files.filePath
import toolkit.files.path

internal actual object LanguageServices {
    actual fun isLibrarySource(file: FilePath): Boolean = ditto.ide.code.kotlin.LibrarySources.isLibrarySource(file.path)

    actual fun dialectName(fileName: String): String? = ditto.ide.code.kotlin.KotlinDialects.of(fileName)?.displayName

    actual val kotlinDialectExtensions: List<String> get() = ditto.ide.code.kotlin.KotlinDialects.extensions

    actual fun documentsOpened() = ditto.ide.gradle.GradleBuilds.documentsOpened()

    actual fun documentsClosed() = ditto.ide.gradle.GradleBuilds.documentsClosed()

    actual fun libraries(): List<FilePath> = runCatching { KotlinColouring.classpath() }.getOrDefault(emptyList()).map { it.filePath }
}

internal actual fun openOutside(link: String): Boolean = runCatching { toolkit.shell.Outside.browse(java.net.URI(link)) }.getOrDefault(false)

actual suspend fun <T> interruptible(block: () -> T): T = kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) { block() }

/** The Kotlin files and dialects' files of declarations open in [this], each with its text as it stands, unsaved edits included. */
internal fun CodeDocuments.openKotlin(): Map<java.nio.file.Path, String> =
    documents.filter { KotlinColouring.colours(it.file.path) }.associate { it.file.path to it.editor.text }

/** Where the Kotlin the files of [this] hold is compiled from, as the Kotlin analysis reads it. */
internal val CodeDocuments.kotlinSources: java.nio.file.Path? get() = sourceDirectory?.path
