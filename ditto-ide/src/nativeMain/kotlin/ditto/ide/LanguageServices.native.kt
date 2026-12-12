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
    private val completion = KotlinCompletion(analyses, document.editor, document, documents, scope)
    private val intentions = IntentionsUi(document.editor, document, documents, scope, KotlinIntentionSource(analyses, document.editor, document, documents, analysed)) {
        completion.open != null
    }

    @Composable
    override fun Run() {
        KotlinColoursOf(document, documents, marks, analysed)
        queries.Run { false }
        LaunchedEffect(completion) { completion.follow() }
        LaunchedEffect(intentions) { intentions.follow() }
    }

    override fun key(event: KeyEvent) = intentions.key(event) || completion.key(event) || queries.parameters.key(event)

    override fun typed(text: String) {
        intentions.close()
        completion.typed(text)
        queries.parameters.typed(text)
    }

    override fun closeCompletion() = completion.close()

    @Composable
    override fun Popups(layout: CodeLayoutInfo) {
        completion.Popup(layout)
        queries.parameters.Popup(layout)
        intentions.Popup(layout)
    }

    @Composable
    override fun Status() = Unit

    override val goToDefinition: (Place) -> Unit = queries.goToDefinition
    override val findUsages: (Place, Boolean) -> Unit = queries.findUsages
    override val goToImplementation: (Place) -> Unit = queries.goToImplementation
    override val linkable: suspend (Place) -> Boolean = queries.linkable
    override val documentation: suspend (Place) -> String? = queries.documentation
    override val parameterInfo: () -> Unit = { queries.parameters.show() }
    override val parameterInfoShown: ParameterInfo? get() = queries.parameters.shown?.info
    override val complete: () -> Unit = { completion.offer(asked = true) }
    override val offered: List<String>? get() = completion.open?.offers?.map { it.text }
    override val showIntentions: () -> Unit = { intentions.show() }
    override val intentionsUsable: Boolean get() = intentions.usable
    override val intentionsOffered: List<String>? get() = intentions.open?.actions?.map { it.text }
    override val bulb get() = intentions.bulb

    override fun onBulb() {
        intentions.show()
    }

    override fun onBlur() = intentions.close()
}
