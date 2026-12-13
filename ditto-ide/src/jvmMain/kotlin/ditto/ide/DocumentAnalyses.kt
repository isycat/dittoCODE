package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.key.KeyEvent
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.CodeMark
import ditto.ide.code.CodeThemes
import ditto.ide.code.Place
import ditto.ide.code.kotlin.KotlinColouring
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.code.languages.RustLanguage
import ditto.ide.code.languages.SlangLanguage
import ditto.ide.code.rust.RustAnalyzer
import ditto.ide.code.slang.Slangd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import toolkit.files.FilePath
import toolkit.ui.spell.learnProject
import toolkit.files.filePath
import toolkit.files.path

internal actual object LanguageServices {
    /**
     * Kotlin's analysis by the Kotlin compiler, Rust's by rust-analyzer, Slang's problems by slangd, each running beside
     * the program.
     */
    actual fun analysisOf(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis? =
        when (document.editor.language) {
            KotlinLanguage -> KotlinDocumentAnalysis(ditto.ide.code.kotlin.kotlinAnalyses!!, document, documents, scope, marks)
            RustLanguage -> RustDocumentAnalysis(document, documents, scope, marks)
            SlangLanguage -> SlangDocumentAnalysis(document, documents, marks)
            else -> null
        }

    actual fun isLibrarySource(file: FilePath): Boolean = ditto.ide.code.kotlin.LibrarySources.isLibrarySource(file.path)

    actual fun editorConfigSaved(file: FilePath) {
        ditto.ide.code.kotlin.KotlinFormat.reloadEditorConfig(file.path)
    }

    actual fun dialectName(fileName: String): String? = ditto.ide.code.kotlin.KotlinDialects.of(fileName)?.displayName

    actual fun symbolsOf(root: FilePath): SymbolSource? = ProjectSymbols.of(root)

    actual fun settingsReloaded() = IntroduceVariableChoices.reload()

    actual fun learnProjectWords(root: FilePath) {
        toolkit.ui.spell.SpellChecking.learnProject(root.path, runCatching { KotlinColouring.classpath() }.getOrDefault(emptyList()))
    }
}

internal actual fun openOutside(link: String): Boolean = runCatching { toolkit.shell.Outside.browse(java.net.URI(link)) }.getOrDefault(false)

internal actual suspend fun <T> interruptible(block: () -> T): T = kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) { block() }

/** The Kotlin files and dialects' files of declarations open in [this], each with its text as it stands, unsaved edits included. */
internal fun CodeDocuments.openKotlin(): Map<java.nio.file.Path, String> =
    documents.filter { KotlinColouring.colours(it.file.path) }.associate { it.file.path to it.editor.text }

/** Where the Kotlin the files of [this] hold is compiled from, as the Kotlin analysis reads it. */
internal val CodeDocuments.kotlinSources: java.nio.file.Path? get() = sourceDirectory?.path
