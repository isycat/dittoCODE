package ditto.ide.module

import ditto.ide.code.kotlin.JvmKotlinAnalyses
import ditto.ide.InPlaceRename
import ditto.ide.KotlinRename
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import com.isycat.editormodule.Log
import ditto.ide.code.CodeActions
import ditto.ide.code.Place
import ditto.ide.code.awaitThat
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import toolkit.files.filePath

/** Shift+F6 in Kotlin: every use in the file renamed as one types, then the other files' on Enter. */
class KotlinRenameFilesTest {
    private val scratch = Files.createTempDirectory("ditto-kotlin-rename")
    private val host = DirectoryHost(scratch)
    private val documents = host.code.documents

    @AfterTest
    fun cleanUp() {
        host.close()
        scratch.toFile().deleteRecursively()
    }

    /** Starts [rename], waiting for its uses to be found however long that takes; where it did not begin, says why. */
    private suspend fun begin(rename: InPlaceRename<KotlinRename.Uses>) {
        rename.start().join()
        assertNotNull(rename.renaming, "the rename did not begin: ${host.documents.log.entries.filter { it.level != Log.Level.INFO || "rename" in it.message }.joinToString("\n") { "${it.message}\n${it.detail.orEmpty()}" }.ifEmpty { "nothing was said" }}")
    }

    @Test
    fun aPropertyIsRenamedHereAsTypedAndInTheOtherFilesOnEnter() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val bag = src.resolve("Bag.kt")
        bag.writeText("package game\n\nclass Bag(val items: List<String>) {\n    fun count(): Int = items.size\n}\n")
        val use = src.resolve("Use.kt")
        use.writeText("package game\n\nfun use(bag: Bag): Int = bag.items.size + bag.items.count()\n")
        val document = assertNotNull(documents.openFile(use.filePath))
        val editor = document.editor
        val rename = InPlaceRename(editor, document, documents, this, KotlinRename(JvmKotlinAnalyses(), editor, document, documents, this))
        editor.selectOne(Place(2, editor.buffer.line(2).indexOf("items") + 2))
        begin(rename)
        assertEquals(2, editor.selections.size, "both uses here are selected")
        CodeActions.type(editor, "things")
        assertEquals("package game\n\nfun use(bag: Bag): Int = bag.things.size + bag.things.count()\n", document.text)
        // Written off the interface's thread.
        assertNotNull(rename.commit(), "the closed file is renamed on disk").join()
        assertNull(rename.renaming)
        assertEquals("package game\n\nclass Bag(val things: List<String>) {\n    fun count(): Int = things.size\n}\n", bag.readText())
        // The name typed a key at a time and the file renamed on disk, one step: undone at once in both.
        document.undo.undo()
        assertEquals("package game\n\nfun use(bag: Bag): Int = bag.items.size + bag.items.count()\n", document.text)
        assertEquals("package game\n\nclass Bag(val items: List<String>) {\n    fun count(): Int = items.size\n}\n", bag.readText())
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    @Test
    fun f2RenamesTheSymbolUnderTheCaretAsShiftF6Does() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val use = src.resolve("Use.kt")
        use.writeText("package game\n\nfun use(): Int {\n    val total = 1\n    return total\n}\n")
        val document = assertNotNull(documents.openFile(use.filePath))
        val editor = document.editor
        val rename = InPlaceRename(editor, document, documents, this, KotlinRename(JvmKotlinAnalyses(), editor, document, documents, this))
        editor.selectOne(Place(3, editor.buffer.line(3).indexOf("total") + 1))
        assertTrue(rename.key(KeyEvent(Key.F2, KeyEventType.KeyDown)), "F2 takes the key")
        // The uses are found off the interface's thread.
        withTimeout(30_000) { while (rename.renaming == null) delay(10) }
        assertEquals(2, editor.selections.size, "both uses are selected")
    }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    private fun escape() = KeyEvent(Key.Escape, KeyEventType.KeyDown)

    @Test
    fun aClosedFileKeepsItsLineEndsAndEscPutsTheOldNameBack() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val bag = src.resolve("Bag.kt")
        bag.writeText("package game\r\n\r\nclass Bag(val items: List<String>) {\r\n    fun count(): Int = items.size\r\n}\r\n")
        val use = src.resolve("Use.kt")
        use.writeText("package game\n\nfun use(bag: Bag): Int = bag.items.size\n")
        val document = assertNotNull(documents.openFile(use.filePath))
        val editor = document.editor
        val rename = InPlaceRename(editor, document, documents, this, KotlinRename(JvmKotlinAnalyses(), editor, document, documents, this))
        val at = Place(2, editor.buffer.line(2).indexOf("items") + 1)

        editor.selectOne(at)
        begin(rename)
        CodeActions.type(editor, "things")
        assertEquals("package game\n\nfun use(bag: Bag): Int = bag.things.size\n", document.text)
        assertTrue(rename.key(escape()))
        assertNull(rename.renaming)
        assertEquals("package game\n\nfun use(bag: Bag): Int = bag.items.size\n", document.text, "Esc puts the old name back")

        editor.selectOne(at)
        begin(rename)
        CodeActions.type(editor, "things")
        assertNotNull(rename.commit(), "the closed file is renamed on disk").join()
        assertEquals("package game\r\n\r\nclass Bag(val things: List<String>) {\r\n    fun count(): Int = things.size\r\n}\r\n", bag.readText())
    }

    @Test
    fun aRenameEndsAsEscDoesWhenTheCaretLeavesTheName() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val use = src.resolve("Use.kt")
        use.writeText("package game\n\nfun use(): Int {\n    val total = 1\n    return total\n}\n")
        val document = assertNotNull(documents.openFile(use.filePath))
        val editor = document.editor
        val rename = InPlaceRename(editor, document, documents, this, KotlinRename(JvmKotlinAnalyses(), editor, document, documents, this))
        val following = launch { rename.follow() }
        editor.selectOne(Place(3, editor.buffer.line(3).indexOf("total")))
        begin(rename)
        assertEquals(2, editor.selections.size)
        CodeActions.type(editor, "sum")
        // As the interface's frames do, so the rename sees the change; then until it has looked at it.
        Snapshot.sendApplyNotifications()
        awaitThat("the rename looking at the name typed") { rename.followed == editor.revision }
        assertNotNull(rename.renaming, "typing the name keeps the rename")
        assertEquals("package game\n\nfun use(): Int {\n    val sum = 1\n    return sum\n}\n", document.text)
        editor.selectOne(Place(2, 0))
        Snapshot.sendApplyNotifications()
        awaitThat("the rename ending as the caret left the names") { rename.renaming == null }
        assertEquals("package game\n\nfun use(): Int {\n    val total = 1\n    return total\n}\n", document.text, "leaving the names puts the old one back")
        following.cancel()
    }

    @Test
    fun aRenameAskedForWholeChangesEveryFileAtOnce() = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        val parts = src.resolve("Parts.kt")
        parts.writeText("package game\n\nfun Counter(count: Int): Int = count\n")
        val pause = src.resolve("Pause.kt")
        pause.writeText("package game\r\n\r\nfun pause(): Int = Counter(3)\r\n")
        val hud = src.resolve("Hud.kt")
        hud.writeText("package game\n\nfun hud(): Int = Counter(1) + Counter(2)\n")
        val document = assertNotNull(documents.openFile(hud.filePath))
        val declared = assertNotNull(documents.openFile(parts.filePath))
        val second = document.text.indexOf("Counter(2)")

        val refused = KotlinRename.rename(JvmKotlinAnalyses(), documents, document, second, "score board")
        assertEquals("score board is not a name Kotlin code can use", refused.why)
        assertEquals("package game\n\nfun hud(): Int = Counter(1) + Counter(2)\n", document.text)

        val renamed = KotlinRename.rename(JvmKotlinAnalyses(), documents, document, second, "Tally")
        assertNull(renamed.why)
        assertEquals("Counter", renamed.oldName)
        assertEquals("package game\n\nfun hud(): Int = Tally(1) + Tally(2)\n", document.text)
        assertEquals(document.text.indexOf("Tally(2)"), renamed.at, "the call asked at, where it now is")
        assertEquals("Tally", document.text.substring(renamed.at, document.editor.buffer.offsetOf(document.editor.primary.caret)), "and it is left selected")
        assertEquals("package game\n\nfun Tally(count: Int): Int = count\n", declared.text, "the file open is changed in its editor")
        assertEquals(setOf(document, declared), renamed.changed.toSet())
        assertEquals("package game\r\n\r\nfun pause(): Int = Tally(3)\r\n", pause.readText(), "the file not open is written, its line ends kept")
        // One step in every file (U8): undone from the file it was asked in, in all three; redone from another.
        document.undo.undo()
        assertEquals("package game\n\nfun hud(): Int = Counter(1) + Counter(2)\n", document.text)
        assertEquals("package game\n\nfun Counter(count: Int): Int = count\n", declared.text, "undone in the other file open")
        assertEquals("package game\r\n\r\nfun pause(): Int = Counter(3)\r\n", pause.readText(), "and in the file not open")
        assertTrue(host.documents.log.entries.any { it.message == "Undid rename Counter to Tally in Hud.kt, Parts.kt and Pause.kt" }, host.documents.log.entries.joinToString { it.message })
        declared.undo.redo()
        assertEquals("package game\n\nfun hud(): Int = Tally(1) + Tally(2)\n", document.text, "redone from the other file, in all")
        assertEquals("package game\r\n\r\nfun pause(): Int = Tally(3)\r\n", pause.readText())
        declared.undo.undo()

        assertEquals("it names nothing the project's code declares", KotlinRename.rename(JvmKotlinAnalyses(), documents, document, document.text.indexOf("Int"), "Whole").why)
    }
}
