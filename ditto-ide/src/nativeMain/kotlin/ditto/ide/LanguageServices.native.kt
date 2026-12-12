package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.input.key.KeyEvent
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.Place
import ditto.ide.code.kotlin.KotlinFollow
import ditto.ide.code.kotlin.kotlinAnalyses
import ditto.ide.code.languages.KotlinLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import toolkit.files.FilePath

// The language tools run on the JVM; natively they come from the JVM the program starts inside itself (the module
// bridge): Kotlin's analysis so far (IDE-NATIVE-START-d).
internal actual object LanguageServices {
    actual fun analysisOf(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? =
        when (document.editor.language) {
            KotlinLanguage -> kotlinAnalyses?.let { KotlinDocumentAnalysis(it, document, documents, scope, marks) }
            else -> null
        }

    actual fun isLibrarySource(file: FilePath): Boolean = false

    actual fun editorConfigSaved(file: FilePath) = Unit

    actual fun dialectName(fileName: String): String? = null

    actual fun learnProjectWords(root: FilePath) = Unit

    actual fun symbolsOf(root: FilePath): SymbolSource? = ProjectSymbols.of(root)

    actual fun settingsReloaded() = IntroduceVariableChoices.reload()
}

// The person's browser, through the host's Outside, which a test never reaches.
internal actual fun openOutside(link: String): Boolean = toolkit.shell.Outside.browse(link)

internal actual suspend fun <T> interruptible(block: () -> T): T = withContext(Dispatchers.IO) { block() }
