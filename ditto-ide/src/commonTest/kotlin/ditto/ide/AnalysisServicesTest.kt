package ditto.ide

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCodec
import ditto.ide.code.FoldRegion
import ditto.ide.code.Formatted
import ditto.ide.code.LanguageFolding
import ditto.ide.code.LanguageFoldingCodec
import ditto.ide.code.LanguageFormats
import ditto.ide.code.LanguageFormatsCodec
import ditto.ide.code.ServiceFormatter
import ditto.ide.code.kotlin.KotlinDeclared
import ditto.ide.code.kotlin.KotlinSymbolKind
import ditto.ide.code.kotlin.KotlinSymbolsCodec
import ditto.ide.code.kotlin.KotlinSymbolsService
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.code.languages.ServiceFolding
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import toolkit.files.FilePath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the editor makes of the analysis' answers, the same in every program: asked by messages, as the native program and the page ask. */
class AnalysisServicesTest {
    /** [service] as it is reached from another runtime: each call through [AnalysisMessages] and back. */
    private fun <S : Any> asked(codec: ServiceCodec<S>, service: S): S = codec.client { method, request ->
        val call = AnalysisMessages.call(AnalysisMessages.call(AnalysisMessages.Call(7, codec.id, codec.version, method, request)))
        assertEquals(codec.id, call.service)
        val answer = MessageWriter().also { codec.dispatch(service, call.method, MessageReader(call.request), it) }.toBytes()
        (AnalysisMessages.reply(AnalysisMessages.reply(AnalysisMessages.Answer(answer))) as AnalysisMessages.Answer).bytes
    }

    private class Symbols : KotlinSymbolsService {
        val files = ArrayDeque(listOf("Shape", "Square", "Circle"))
        val read = ArrayList<String>()
        var begun = 0
        override suspend fun read(root: String) {
            begun++
        }
        override suspend fun readOn(root: String): Boolean {
            read += files.removeFirstOrNull() ?: return false
            return true
        }
        override suspend fun find(root: String, pattern: String) =
            read.filter { pattern in it }.map { KotlinDeclared("$root/$it.kt", it, KotlinSymbolKind.CLASS, "game", 2, 6) }
    }

    @Test
    fun aProjectsKotlinIsReadToItsEndAndFound() = runTest {
        val service = Symbols()
        val symbols = ProjectSymbols(FilePath.of("/game"), asked(KotlinSymbolsCodec, service))
        symbols.refresh()
        symbols.changes.first { it > 0 && service.files.isEmpty() }
        assertEquals(1, service.begun)
        val found = symbols.find("S").toList().last()
        assertEquals(listOf("Shape", "Square"), found.map { it.name })
        assertEquals(FilePath.of("/game/Shape.kt"), found.first().file)
        assertEquals(ditto.ide.code.Place(2, 6), found.first().place)
    }

    @Test
    fun withoutAnAnalysisNoKotlinIsFound() = runTest {
        val symbols = ProjectSymbols(FilePath.of("/game"), null)
        symbols.refresh()
        assertEquals(emptyList(), symbols.find("S").toList().last())
    }

    private object Formats : LanguageFormats {
        override suspend fun format(language: String, text: String, file: String?, indent: String): Formatted = when (text) {
            "broken" -> Formatted(null, "it does not parse at 1:1")
            "failing" -> error("no memory")
            else -> Formatted(text.replace("  ", " "), null)
        }
        override suspend fun warm(language: String) = Unit
        override suspend fun editorConfigSaved(file: String) = Unit
    }

    private val formatter = ServiceFormatter(KotlinLanguage, "ktlint", asked(LanguageFormatsCodec, Formats))

    @Test
    fun aTextIsFormattedByTheEditsThatMakeIt() = runTest {
        val before = "val a = 1\nval  b = 2\n"
        val (after, edits) = formatter.formatOffThread(before, null, "    ").getOrThrow()
        assertEquals("val a = 1\nval b = 2\n", after)
        val edit = edits.single()
        assertEquals(after, before.replaceRange(edit.start, edit.end, edit.text))
        assertEquals(before.indexOf("val  b"), edit.start, "the line that stays keeps its place")
    }

    @Test
    fun aTextLeftAsItWasSaysWhy() = runTest {
        assertEquals("it does not parse at 1:1", formatter.reason(assertFailure("broken")))
        assertTrue("no memory" in formatter.reason(assertFailure("failing")))
    }

    private suspend fun assertFailure(text: String): Throwable = checkNotNull(formatter.formatOffThread(text, null, "    ").exceptionOrNull())

    /** A file written as its document closes is formatted where the thread can wait for it, and said not to be where it can't. */
    @Test
    fun aTextIsFormattedAtOnceWhereAThreadCanWait() {
        val formatted = formatter.format("val  b = 2", null, "    ")
        if (canWait) assertEquals("val b = 2", formatted.getOrThrow()) else assertNull(formatted.getOrNull())
    }

    @Test
    fun foldsAreFoundWhereTheAnalysisRuns() = runTest {
        val folding = ServiceFolding("kotlin", asked(LanguageFoldingCodec, object : LanguageFolding {
            override suspend fun regions(language: String, text: String) = listOf(FoldRegion(1, text.length, "$language...", true))
        }))
        for (region in folding.found("{ }") + (if (canWait) folding.regions("{ }") else emptyList())) {
            assertEquals(listOf(1, 3, "kotlin...", true), listOf(region.start, region.end, region.placeholder, region.collapsedByDefault))
        }
    }

    /** The files a page's worker is told of: changed, empty and gone. */
    @Test
    fun aPagesFilesCrossAsTheyAre() = runTest {
        var told = emptyList<AnalysisFiles.Changed>()
        val files = asked(AnalysisFilesCodec, object : AnalysisFiles {
            override suspend fun changed(files: List<AnalysisFiles.Changed>) {
                told = files
            }
        })
        files.changed(listOf(AnalysisFiles.Changed("/a.kt", 5, byteArrayOf(-1, 0, 1)), AnalysisFiles.Changed("/b.kt", 6, ByteArray(0)), AnalysisFiles.Changed("/c.kt", 0, null)))
        assertEquals(listOf("/a.kt 5 [-1, 0, 1]", "/b.kt 6 []", "/c.kt 0 null"), told.map { "${it.path} ${it.time} ${it.bytes?.contentToString()}" })
    }
}
