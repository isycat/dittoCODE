package ditto.ide

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import ditto.ide.code.CodeActions
import ditto.ide.code.Place
import ditto.ide.code.kotlin.KotlinAnalyses
import ditto.ide.code.kotlin.KotlinOffer
import ditto.ide.code.kotlin.KotlinSymbolKind
import ditto.ide.code.kotlin.OpenText
import ditto.ide.code.kotlin.kotlinAnalyses
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Kotlin's list of offers as a word is typed: the best one is chosen, unless the arrows went to another. */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class)
class KotlinCompletionChoiceTest {
    private val directory: Path = Files.createTempDirectory("ditto-choice")
    private val documents = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = directory.filePath
        override val sourceDirectory: FilePath? get() = null
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) = Unit
            override fun warning(message: String) = Unit
            override fun error(message: String, failure: Throwable?) = Unit
        }
        override fun show(document: CodeDocument) = Unit
        override val projectFind: ProjectFindState = ProjectFindState({ directory.filePath }, { emptyMap() }, { null })
        override val keys = DocumentKeys({ null }) { action, chord -> chord in action.defaults }
    })
    private val analyses = object : KotlinAnalyses by assertNotNull(kotlinAnalyses) {
        override suspend fun complete(file: String, text: String, wordStart: Int, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
            (if (offset - wordStart > 2) listOf("sharpen", "short", "shortest") else listOf("short", "shortest")).map { KotlinOffer(it, KotlinSymbolKind.FUNCTION, "") }
    }

    @AfterEach
    fun cleanUp() {
        documents.close()
        directory.toFile().deleteRecursively()
    }

    private fun chosen(move: Boolean): String = runBlocking {
        val file = Files.writeString(directory.resolve("Use$move.kt"), "sh")
        val document = assertNotNull(documents.openFile(file.filePath))
        val completion = KotlinCompletion(analyses, document.editor, document, documents, this)
        document.editor.selectOne(Place(0, 2))
        assertNotNull(completion.offer(asked = false)).join()
        if (move) completion.key(KeyEvent(Key.DirectionDown, KeyEventType.KeyDown))
        CodeActions.type(document.editor, "r")
        assertNotNull(completion.offer(asked = false)).join()
        assertNotNull(completion.open).let { it.offers[it.chosen].text }
    }

    @Test
    fun theBestOfferIsChosen() = assertEquals("sharpen", chosen(move = false))

    @Test
    fun anOfferMovedToStaysChosen() = assertEquals("shortest", chosen(move = true))
}
