package ditto.ide.module

import ditto.ide.code.kotlin.JvmKotlinAnalyses
import ditto.ide.KotlinCompletion
import kotlinx.coroutines.runBlocking
import ditto.ide.code.Place
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import toolkit.files.filePath

/** What accepting a completion puts in the text, as IntelliJ's Kotlin completion does. */
class KotlinCompletionAcceptTest {
    private val scratch = Files.createTempDirectory("ditto-kotlin-completion")
    private val host = DirectoryHost(scratch)
    private val documents = host.code.documents

    @AfterTest
    fun cleanUp() {
        host.close()
        scratch.toFile().deleteRecursively()
    }

    /**
     * Line 2 of Use.kt after completing [offer] with the caret after [at] in [line] (by Tab with [tab]); null where
     * completion does not open there.
     */
    private fun complete(line: String, at: String, offer: String, tab: Boolean = false, asked: Boolean = true): String? = runBlocking {
        val src = scratch.resolve("src").also { it.createDirectories() }
        src.resolve("Bag.kt").writeText("package game\n\nclass Bag(val items: List<String>) {\n    fun count(): Int = items.size\n}\n")
        val use = src.resolve("Use.kt")
        use.writeText("package game\n\n$line\n")
        val document = assertNotNull(documents.openFile(use.filePath))
        val editor = document.editor
        val completion = KotlinCompletion(JvmKotlinAnalyses(), editor, document, documents, this)
        editor.selectOne(Place(2, line.indexOf(at) + at.length))
        // Waits for the analysis itself, however long a busy machine makes it, not for a time.
        completion.offer(asked)?.join()
        val result = completion.open?.let { now ->
            completion.accept(now.offers.firstOrNull { it.text == offer } ?: error("no $offer in ${now.offers.map { it.text }}"), wholeWord = tab)
            editor.buffer.line(2)
        }
        // Where completion was asked for and nothing opened, what it said: a failed analysis, or none offered.
        if (asked && result == null) {
            val said = host.documents.log.entries.filter { it.level == com.isycat.editormodule.Log.Level.ERROR }.joinToString("\n") { "${it.message}\n${it.detail.orEmpty()}" }
            error("completion of $offer did not open: ${said.ifEmpty { "nothing was offered, and nothing failed" }}")
        }
        documents.close(document)
        result
    }

    @Test
    fun aCallsParenthesesOnlyWhereNoneFollow() {
        assertEquals("fun use(bag: Bag) = bag.count()", complete("fun use(bag: Bag) = bag.cou", "bag.cou", "count"))
        assertEquals("fun use(bag: Bag) = bag.count()", complete("fun use(bag: Bag) = bag.cou()", "bag.cou", "count"))
    }

    @Test
    fun whatIsNotSeenIsImportedWithIt() = runBlocking {
        val use = scratch.resolve("Use.kt")
        use.writeText("package game\n\nfun use() = sqr\n")
        val document = assertNotNull(documents.openFile(use.filePath))
        val editor = document.editor
        val completion = KotlinCompletion(JvmKotlinAnalyses(), editor, document, documents, this)
        editor.selectOne(Place(2, 15))
        // Offered once the libraries' names are read, beside the first ask.
        val until = System.nanoTime() + 60_000_000_000
        while (completion.open?.offers?.any { it.text == "sqrt" } != true) {
            check(System.nanoTime() < until) { "sqrt was not offered" }
            completion.offer(asked = true)?.join()
        }
        completion.accept(completion.open!!.offers.first { it.text == "sqrt" })
        assertEquals("package game\n\nimport kotlin.math.sqrt\n\nfun use() = sqrt()\n", editor.text)
        assertEquals(Place(4, 17), editor.primary.caret)
        documents.close(document)
        Unit
    }

    @Test
    fun tabReplacesTheRestOfTheWord() {
        assertEquals("fun use(bag: Bag) = bag.count()", complete("fun use(bag: Bag) = bag.coitems()", "bag.co", "count", tab = true))
        assertEquals("fun use(bag: Bag) = bag.count()items()", complete("fun use(bag: Bag) = bag.coitems()", "bag.co", "count"))
    }

    @Test
    fun aReferenceTakesNoParentheses() {
        assertEquals("fun use(bag: Bag) = bag::count", complete("fun use(bag: Bag) = bag::cou", "bag::cou", "count"))
    }

    @Test
    fun aRangesDotsOfferNothing() {
        assertNull(complete("fun use() = (1..).count()", "1..", "count", asked = false))
    }
}
