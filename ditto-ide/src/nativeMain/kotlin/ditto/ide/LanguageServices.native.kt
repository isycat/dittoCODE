package ditto.ide

import androidx.compose.runtime.Composable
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
// bridge): Kotlin's colours, problems and hints so far (IDE-NATIVE-START-d).
internal actual object LanguageServices {
    actual fun analysisOf(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? =
        when (document.editor.language) {
            KotlinLanguage -> kotlinAnalyses?.let { KotlinColoursAnalysis(it, document, documents, scope, marks) }
            else -> null
        }

    actual fun isLibrarySource(file: FilePath): Boolean = false

    actual fun editorConfigSaved(file: FilePath) = Unit

    actual fun dialectName(fileName: String): String? = null

    actual fun learnProjectWords(root: FilePath) = Unit

    actual fun symbolsOf(root: FilePath): SymbolSource? = null

    actual fun settingsReloaded() = Unit
}

// The person's browser, through the host's Outside, which a test never reaches.
internal actual fun openOutside(link: String): Boolean = toolkit.shell.Outside.browse(link)

internal actual suspend fun <T> interruptible(block: () -> T): T = withContext(Dispatchers.IO) { block() }

/** Kotlin as its analysis in the JVM gives it, natively: colours, problems and hints, and what [KotlinQueries] asks. */
private class KotlinColoursAnalysis(
    private val analyses: ditto.ide.code.kotlin.KotlinAnalyses,
    private val document: CodeDocument,
    private val documents: CodeDocuments,
    scope: CoroutineScope,
    private val marks: DocumentMarks,
) : DocumentAnalysis {
    private val analysed = KotlinFollow.newDocument()
    private val queries = KotlinQueries(analyses, document, documents, scope, marks, analysed)

    @Composable
    override fun Run() {
        KotlinColoursOf(document, documents, marks, analysed)
        queries.Run { false }
    }

    override fun key(event: KeyEvent) = queries.parameters.key(event)

    override fun typed(text: String) = queries.parameters.typed(text)

    override fun closeCompletion() = Unit

    @Composable
    override fun Popups(layout: CodeLayoutInfo) = queries.parameters.Popup(layout)

    @Composable
    override fun Status() = Unit

    override val goToDefinition: (Place) -> Unit = queries.goToDefinition
    override val findUsages: (Place, Boolean) -> Unit = queries.findUsages
    override val goToImplementation: (Place) -> Unit = queries.goToImplementation
    override val linkable: suspend (Place) -> Boolean = queries.linkable
    override val documentation: suspend (Place) -> String? = queries.documentation
    override val parameterInfo: () -> Unit = { queries.parameters.show() }
    override val parameterInfoShown: ParameterInfo? get() = queries.parameters.shown?.info
}
