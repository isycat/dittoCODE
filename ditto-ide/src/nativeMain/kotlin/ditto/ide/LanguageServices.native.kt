package ditto.ide

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import toolkit.files.FilePath

// Kotlin's analysis comes from the JVM the program starts inside itself (the module bridge, IDE-NATIVE-START-d); Rust's
// and Slang's from rust-analyzer and slangd, which the program starts itself, as the JVM program does.
internal actual object LanguageServices {
    actual fun isLibrarySource(file: FilePath): Boolean = LibrarySourcesPlace.holds(file)

    actual fun dialectName(fileName: String): String? = null

    // The standard library the JVM part carries: its default class path.
    actual fun libraries(): List<FilePath> = ditto.ide.code.kotlin.KotlinStandardLibrary.of(jvmPart.classPath).map(FilePath::of)

    actual val kotlinDialectExtensions: List<String> get() = emptyList()

    // Gradle's daemons are the JVM part's, which ends with the program, and they with it (toolkit.shell.OwnProcesses).
    actual fun documentsOpened() = Unit
    actual fun documentsClosed() = Unit
}

// The person's browser, through the host's Outside, which a test never reaches.
internal actual fun openOutside(link: String): Boolean = toolkit.shell.Outside.browse(link)

actual suspend fun <T> interruptible(block: () -> T): T = withContext(Dispatchers.IO) { block() }
