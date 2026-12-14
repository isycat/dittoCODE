package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.input.key.KeyEvent
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.Place
import ditto.ide.code.kotlin.KotlinFollow
import ditto.ide.code.kotlin.kotlinAnalyses
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.code.languages.RustLanguage
import ditto.ide.code.languages.SlangLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import toolkit.ui.spell.learnProject

// Kotlin's analysis comes from the JVM the program starts inside itself (the module bridge, IDE-NATIVE-START-d); Rust's
// and Slang's from rust-analyzer and slangd, which the program starts itself, as the JVM program does.
internal actual object LanguageServices {
    actual fun analysisOf(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? =
        when (document.editor.language) {
            KotlinLanguage -> kotlinAnalyses?.let { KotlinDocumentAnalysis(it, document, documents, scope, marks) }
            RustLanguage -> RustDocumentAnalysis(document, documents, scope, marks)
            SlangLanguage -> SlangDocumentAnalysis(document, documents, marks)
            else -> null
        }

    actual fun isLibrarySource(file: FilePath): Boolean = LibrarySourcesPlace.holds(file)

    actual fun editorConfigSaved(file: FilePath) = ditto.ide.code.editorConfigSaved(file)

    actual fun dialectName(fileName: String): String? = null

    // The project's words, and the standard library's the JVM part carries (its default classpath), as the JVM program's.
    actual fun learnProjectWords(root: FilePath) {
        awaitFirstPicture()
        kotlinx.coroutines.runBlocking {
            toolkit.ui.spell.SpellChecking.learnProject(root, ditto.ide.code.kotlin.KotlinStandardLibrary.of(JvmPart.classPath).map(FilePath::of))
        }
    }

    actual fun symbolsOf(root: FilePath): SymbolSource? = ProjectSymbols.of(root)

    actual fun settingsReloaded() = IntroduceVariableChoices.reload()
}

// The person's browser, through the host's Outside, which a test never reaches.
internal actual fun openOutside(link: String): Boolean = toolkit.shell.Outside.browse(link)

internal actual suspend fun <T> interruptible(block: () -> T): T = withContext(Dispatchers.IO) { block() }
