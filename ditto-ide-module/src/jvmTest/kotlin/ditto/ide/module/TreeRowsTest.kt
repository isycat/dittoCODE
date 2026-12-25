package ditto.ide.module

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import ditto.ide.code.onUi
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import toolkit.files.FilePath

/** The file tree's rows are read off the interface's thread: a disk that does not answer holds no frame. */
class TreeRowsTest {
    private val dir = FilePath.of("/project")

    private fun row(name: String) = TreeRow(dir.resolve(name), 0, directory = false, tooling = false)

    @Test
    fun framesRunWhileTheDiskDoesNotAnswerAndTheLastRowsStay() {
        val answers = Semaphore(0)
        val interfaceReads = CopyOnWriteArrayList<String>()
        val asked = CopyOnWriteArrayList<List<FilePath>>()
        val tree = TreeRows { open ->
            if (java.awt.EventQueue.isDispatchThread()) interfaceReads += Thread.currentThread().name else answers.acquire()
            asked += open
            open.map { row(it.name) }
        }
        var open by mutableStateOf(listOf(dir.resolve("a")))
        CodeScene(CodeEditor("", Language.PLAIN), content = { LaunchedEffect(tree) { tree.follow({ TreeRows.Ask(open, emptyList()) }) {} } }).use { scene ->
            // The disk answers nothing yet: each frame ends all the same.
            scene.frames(10)
            assertEquals(emptyList(), onUi { tree.shown })
            answers.release()
            scene.renderUntil("the first rows") { tree.shown == listOf(row("a")) }

            // Three directories opened during one read make one read more, of what is open then.
            onUi { open = listOf(dir.resolve("b")) }
            scene.renderUntil("the read of b waiting") { answers.hasQueuedThreads() }
            for (name in listOf("c", "d", "e")) {
                onUi { open = listOf(dir.resolve(name)) }
                scene.frames(3)
            }
            assertEquals(listOf(row("a")), onUi { tree.shown }, "the rows read last stay")
            answers.release(2)
            scene.renderUntil("the rows of e") { tree.shown == listOf(row("e")) }
            assertEquals(listOf("a", "b", "e"), asked.map { it.single().name })
        }
        assertEquals(emptyList(), interfaceReads.toList(), "nothing is read on the interface's thread")
    }

    @Test
    fun whatItAsksByIsMadeByAnotherThreadAsItIsFirstAsked() {
        // As the languages chosen are, by the thread that opens a file while the tree first shows (CODE-56).
        val late by lazy {
            var made: androidx.compose.runtime.MutableState<Int>? = null
            kotlin.concurrent.thread { made = mutableStateOf(0) }.join()
            made!!
        }
        val tree = TreeRows { listOf(row("a${late.value}")) }
        CodeScene(CodeEditor("", Language.PLAIN), content = {
            LaunchedEffect(tree) { tree.follow({ TreeRows.Ask(emptyList(), listOf(late.value)) }) {} }
        }).use { scene ->
            scene.renderUntil("the rows") { tree.shown == listOf(row("a0")) }
            onUi { late.value = 1 }
            scene.renderUntil("the rows read again as it changes") { tree.shown == listOf(row("a1")) }
        }
    }

    @Test
    fun rowsReadAgainAsTheyWereDrawNothing() {
        var again by mutableStateOf(0)
        var reads = 0
        val tree = TreeRows { listOf(row("a")) }
        CodeScene(CodeEditor("", Language.PLAIN), content = {
            LaunchedEffect(tree) { tree.follow({ TreeRows.Ask(emptyList(), listOf(again)) }) { reads++ } }
            toolkit.ui.Label(tree.shown.joinToString { it.label })
        }).use { scene ->
            scene.renderUntil("the rows") { reads == 1 }
            scene.renderUntil("the scene at rest") { !scene.wantsFrame }
            onUi { again++ }
            scene.renderAsWorkComes("read again") { reads == 2 }
            assertFalse(scene.wantsFrame, "no frame for rows that are as they were")
        }
        assertTrue(reads == 2)
    }
}
