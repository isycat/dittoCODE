package ditto.ide

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.unit.dp
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.kotlin.KotlinAnalyses
import ditto.ide.code.kotlin.KotlinFollow
import kotlinx.coroutines.CoroutineScope
import toolkit.text.loc
import toolkit.ui.Label
import toolkit.ui.Theme

/**
 * Kotlin, as the Kotlin compiler's K2 frontend analyses it ([analyses]: in the JVM program itself, natively in the JVM
 * the program starts inside itself): semantic colours, the compiler's problems and the parameters' names, usage counts,
 * the uses of the name at the caret, completion, actions, Rename, Introduce Variable, Extract Function and Inline, go to
 * definition, Find Usages, hover and File Structure.
 */
class KotlinDocumentAnalysis internal constructor(
    private val analyses: KotlinAnalyses,
    private val document: CodeDocument,
    private val documents: CodeDocuments,
    private val scope: CoroutineScope,
    private val marks: DocumentMarks,
) : DocumentAnalysis {
    companion object {
        /** The name of the Kotlin dialect a file named [fileName] is written in, as the class path or the program gives it; null where it is none. */
        fun dialectName(fileName: String): String? =
            LanguageServices.dialectName(fileName) ?: ditto.ide.code.kotlin.KotlinDialectFiles.of(fileName)?.displayName

        fun create(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? =
            ditto.ide.code.kotlin.kotlinAnalyses?.let { KotlinDocumentAnalysis(it, document, documents, scope, marks) }
    }

    private val editor: CodeEditor = document.editor

    /** The document's id in its analysis, which keeps its last analysis under it. */
    private val analysed = KotlinFollow.newDocument()
    private val completion = KotlinCompletion(analyses, editor, document, documents, scope)
    private val queries = KotlinQueries(analyses, document, documents, scope, marks, analysed)
    private val parameters = queries.parameters
    private val renaming = InPlaceRename(editor, document, documents, scope, KotlinRename(analyses, editor, document, documents, scope))
    private val introduce = KotlinIntroduceVariableUi(analyses, editor, document, documents, scope)
    private val extract = KotlinExtractFunctionUi(analyses, editor, document, documents, scope)
    private val inlining = KotlinInlineUi(analyses, editor, document, documents, scope)
    private val intentions = IntentionsUi(editor, document, documents, scope, KotlinIntentionSource(analyses, editor, document, documents, analysed)) {
        completion.open != null || renaming.renaming != null || introduce.active || extract.active || inlining.active
    }

    init {
        introduce.busy = { completion.open != null || renaming.renaming != null || intentions.open != null || extract.active || inlining.active }
        extract.busy = { completion.open != null || renaming.renaming != null || intentions.open != null || introduce.active || inlining.active }
        inlining.busy = { completion.open != null || renaming.renaming != null || intentions.open != null || introduce.active || extract.active }
    }

    @Composable
    override fun Run() {
        KotlinColoursOf(document, documents, marks, analysed)
        queries.Run(::listing)
        LaunchedEffect(completion) { completion.follow() }
        LaunchedEffect(introduce) { introduce.follow() }
        // The tab going ends it: the name kept as it stands, the carets no longer followed.
        DisposableEffect(introduce) { onDispose { introduce.finish() } }
        LaunchedEffect(extract) { extract.follow() }
        DisposableEffect(extract) { onDispose { extract.finish() } }
        LaunchedEffect(inlining) { inlining.follow() }
        DisposableEffect(inlining) { onDispose { inlining.finish() } }
        LaunchedEffect(intentions) { intentions.follow() }
        LaunchedEffect(renaming) { renaming.follow() }
    }

    // Whether a refactoring's list is open.
    private fun listing() = introduce.choice != null || extract.choice != null || inlining.choice != null

    override fun key(event: KeyEvent): Boolean =
        introduce.key(event) || extract.key(event) || inlining.key(event) || intentions.key(event) || completion.key(event) || renaming.key(event) || parameters.key(event)

    override fun typed(text: String) {
        intentions.close()
        completion.typed(text)
        parameters.typed(text)
    }

    override fun closeCompletion() = completion.close()

    @Composable
    override fun Popups(layout: CodeLayoutInfo) {
        androidx.compose.runtime.SideEffect { queries.layout = layout }
        completion.Popup(layout)
        parameters.Popup(layout)
        intentions.Popup(layout)
        introduce.Popup(layout)
        extract.Popup(layout)
        inlining.Popup(layout)
    }

    @Composable
    override fun Status() {
        renaming.Status()
        introduce.naming?.let { naming ->
            Spacer(Modifier.width(10.dp))
            Label(
                if (naming.parts > 1) "Name each part: Tab goes to the next, Shift+Tab back; Enter past the last or Esc keeps them".loc
                else "Name the variable: typed at every use; ↑↓ a name suggested, Enter or Esc keeps it".loc,
                style = Theme.type.small, color = Theme.colors.textSecondary,
            )
        }
        if (extract.naming != null) {
            Spacer(Modifier.width(10.dp))
            Label("Name the function: typed in its declaration and its call; ↑↓ a name suggested, Enter or Esc keeps it".loc, style = Theme.type.small, color = Theme.colors.textSecondary)
        }
    }

    override val goToDefinition: (Place) -> Unit = queries.goToDefinition

    override val findUsages: (Place, Boolean) -> Unit = queries.findUsages

    override val parameterInfo: () -> Unit = { parameters.show() }
    override val parameterInfoShown: ParameterInfo? get() = parameters.shown?.info

    override val structure: suspend () -> List<StructureNode> = {
        val text = editor.text
        analyses.structure(document.file.name, text)
    }

    override val goToImplementation: (Place) -> Unit = queries.goToImplementation

    override val linkable: suspend (Place) -> Boolean = queries.linkable

    override val inspect: suspend (Selection, Boolean) -> Inspection? = queries.inspect

    override val rename: () -> Unit = {
        introduce.finish()
        extract.finish()
        inlining.finish()
        renaming.start()
    }

    override val introduceVariable: () -> Unit = { introduce.start() }
    override val extractFunction: () -> Unit = { extract.start() }
    override val inline: () -> Unit = { inlining.start() }
    override val complete: () -> Unit = { completion.offer(asked = true) }
    override val showIntentions: () -> Unit = { intentions.show() }
    override val intentionsUsable: Boolean get() = intentions.usable
    override val offered: List<String>? get() = completion.open?.offers?.map { it.text }
    override val intentionsOffered: List<String>? get() = intentions.open?.actions?.map { it.text }
    override val bulb get() = intentions.bulb

    override fun onBulb() {
        intentions.show()
    }

    override fun onBlur() = intentions.close()
}
