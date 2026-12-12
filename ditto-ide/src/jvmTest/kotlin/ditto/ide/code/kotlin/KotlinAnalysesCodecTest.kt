package ditto.ide.code.kotlin

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCalls
import ditto.ide.code.HighlightKey
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Kotlin's analysis' calls through their messages, as a native program makes them: colours, problems and hints kept. */
class KotlinAnalysesCodecTest {
    private val plain = HighlightKey.of("CODEC_TEST_PLAIN")
    private val withFallback = HighlightKey.of("CODEC_TEST_FALLING", plain)
    private val layered = HighlightKey.layered(withFallback, HighlightKey.of("CODEC_TEST_OVER"))
    private val stacked = HighlightKey.stacked(plain, layered)

    private val analysed = KotlinAnalysed(
        KotlinLines(listOf(intArrayOf(0, 3, withFallback.id, 4, 9, stacked.id), null, intArrayOf(2, 5, layered.id))),
        listOf(KotlinProblem(4, 9, true, "Unresolved reference 'x'.", withFallback), KotlinProblem(0, 0, false, "no key", null)),
        listOf(KotlinHint(12, "name:")),
    )

    private val asked = ArrayList<String>()

    private val service = object : KotlinAnalyses {
        override suspend fun prepare(file: String, sourceDirectory: String?) { asked += "prepare $file $sourceDirectory" }

        override suspend fun colour(document: Long, file: String, text: String, sourceDirectory: String?, open: List<OpenText>): KotlinAnalysed {
            asked += "colour $document $file $text $sourceDirectory ${open.joinToString { "${it.file}=${it.text}" }}"
            return analysed
        }

        override suspend fun storedLines(file: String, text: String, sourceDirectory: String?, open: List<OpenText>) =
            if (file == "none.kt") null else analysed.lines

        override suspend fun buildChanged(document: Long) = document == 7L

        override suspend fun buildRead(revision: Long) = revision + 1

        override suspend fun forget(document: Long) { asked += "forget $document" }

        override suspend fun declarationExtensions() = listOf("kv")

        override suspend fun definition(document: Long, file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
            if (offset < 0) null else KotlinLocation("/p/B.kt", offset + document.toInt())

        override suspend fun hasDefinition(document: Long, file: String, text: String, offset: Int) = offset == 3

        override suspend fun documentation(document: Long, text: String, offset: Int) = if (offset == 0) null else "<b>$text</b>"

        override suspend fun occurrences(document: Long, text: String, offset: Int) =
            if (offset < 0) null else listOf(KotlinOccurrence(1, 4, false), KotlinOccurrence(9, 12, true))

        override suspend fun usageCounts(file: String, text: String, sourceDirectory: String?, open: List<OpenText>) =
            if (file == "none.kt") null else listOf(KotlinUsageCount(0, 6, 3))

        override suspend fun uses(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>, exact: Boolean, conventions: Boolean) =
            if (!exact) null else KotlinUses("a", mapOf("/p/A.kt" to listOf(4..4, 9..10)), mapOf("/p/A.kt" to setOf(4)), mapOf("/p/A.kt" to "val a = a"))

        override suspend fun implementations(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
            KotlinUses("I", mapOf("/p/C.kt" to listOf(6..6)))

        override suspend fun parameterInfo(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
            ditto.ide.ParameterInfo(listOf(ditto.ide.ParameterInfo.Signature("a: Int, b: String = \"\"", listOf(0..5, 8..21), 1), ditto.ide.ParameterInfo.Signature("", emptyList(), -1)), chosen = 1)

        override suspend fun complete(file: String, text: String, wordStart: Int, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
            listOf(KotlinOffer("listOf", KotlinSymbolKind.FUNCTION, "(vararg T)", "listOf()", 7), KotlinOffer("val", KotlinSymbolKind.KEYWORD, ""))

        override suspend fun intentions(document: Long, text: String, offset: Int, file: String?, sourceDirectory: String?, open: List<OpenText>) =
            if (file == null) null else listOf(
                KotlinAction(1, "Add braces", KotlinActionKind.INTENTION),
                KotlinAction(2, "Change visibility…", KotlinActionKind.INTENTION, KotlinActionChoice("Change visibility", listOf(KotlinAction(3, "private", KotlinActionKind.ERROR_FIX)))),
            )

        override suspend fun change(action: Long) =
            if (action == 0L) null else KotlinChange(listOf(KotlinEdit(1, 2, "{ x }"), KotlinEdit(5, 5, "")), caret = null, anchor = 4, end = 9)
    }

    private val client = KotlinAnalysesCodec.client(ServiceCalls { method, request ->
        MessageWriter().also { KotlinAnalysesCodec.dispatch(service, method, MessageReader(request), it) }.toBytes()
    })

    @Test
    fun anAnalysisCrossesWhole() = runBlocking {
        val got = client.colour(7, "/p/A.kt", "val a = x", null, listOf(OpenText("/p/B.kt", "class B")))
        assertEquals(listOf("colour 7 /p/A.kt val a = x null /p/B.kt=class B"), asked)
        assertEquals(analysed.lines.lines.map { it?.toList() }, got.lines.lines.map { it?.toList() })
        assertEquals(analysed.problems.map { listOf(it.start, it.end, it.error, it.message, it.key) }, got.problems.map { listOf(it.start, it.end, it.error, it.message, it.key) })
        assertEquals(listOf(12 to "name:"), got.hints.map { it.offset to it.text })
    }

    @Test
    fun theOtherCallsCrossToo() = runBlocking {
        client.prepare("/p/A.kt", "/p")
        assertEquals(analysed.lines.lines.map { it?.toList() }, client.storedLines("/p/A.kt", "", null, emptyList())?.lines?.map { it?.toList() })
        assertNull(client.storedLines("none.kt", "", null, emptyList()))
        assertEquals(true, client.buildChanged(7))
        assertEquals(false, client.buildChanged(8))
        assertEquals(42L, client.buildRead(41))
        client.forget(3)
        assertEquals(listOf("kv"), client.declarationExtensions())
        assertEquals(listOf("prepare /p/A.kt /p", "forget 3"), asked)
    }

    @Test
    fun theQueriesCrossWhole() = runBlocking {
        assertEquals("/p/B.kt" to 12, client.definition(2, "/p/A.kt", "", 10, null, emptyList())?.let { it.file to it.offset })
        assertNull(client.definition(2, "/p/A.kt", "", -1, null, emptyList()))
        assertEquals(listOf(true, false), listOf(client.hasDefinition(1, "/p/A.kt", "", 3), client.hasDefinition(1, "/p/A.kt", "", 4)))
        assertEquals("<b>x</b>", client.documentation(1, "x", 1))
        assertNull(client.documentation(1, "x", 0))
        assertEquals(listOf(Triple(1, 4, false), Triple(9, 12, true)), client.occurrences(1, "", 0)?.map { Triple(it.start, it.end, it.write) })
        assertNull(client.occurrences(1, "", -1))
        assertEquals(listOf(Triple(0, 6, 3)), client.usageCounts("/p/A.kt", "", null, emptyList())?.map { Triple(it.start, it.name, it.count) })
        assertNull(client.usageCounts("none.kt", "", null, emptyList()))
        val uses = client.uses("/p/A.kt", "", 4, null, emptyList(), exact = true, conventions = false)!!
        assertEquals(listOf("a", mapOf("/p/A.kt" to listOf(4..4, 9..10)), mapOf("/p/A.kt" to setOf(4)), mapOf("/p/A.kt" to "val a = a")), listOf(uses.name, uses.byFile, uses.declared, uses.texts))
        assertNull(client.uses("/p/A.kt", "", 4, null, emptyList(), exact = false, conventions = false))
        assertEquals(mapOf("/p/C.kt" to listOf(6..6)), client.implementations("/p/A.kt", "", 0, null, emptyList())?.byFile)
        val info = client.parameterInfo("/p/A.kt", "", 0, null, emptyList())!!
        assertEquals(1, info.chosen)
        assertEquals(listOf(Triple("a: Int, b: String = \"\"", listOf(0..5, 8..21), 1), Triple("", emptyList<IntRange>(), -1)), info.signatures.map { Triple(it.text, it.parameters, it.active) })
        assertEquals(
            listOf(listOf<Any>("listOf", KotlinSymbolKind.FUNCTION, "(vararg T)", "listOf()", 7), listOf<Any>("val", KotlinSymbolKind.KEYWORD, "", "val", 3)),
            client.complete("/p/A.kt", "", 0, 0, null, emptyList()).map { listOf(it.text, it.kind, it.detail, it.insert, it.caretAt) },
        )
        assertNull(client.intentions(1, "", 0, null, null, emptyList()))
        fun KotlinAction.shown(): List<Any?> = listOf(id, text, kind, choice?.title, choice?.actions?.map { it.shown() })
        assertEquals(
            listOf(listOf(1L, "Add braces", KotlinActionKind.INTENTION, null, null), listOf(2L, "Change visibility…", KotlinActionKind.INTENTION, "Change visibility", listOf(listOf(3L, "private", KotlinActionKind.ERROR_FIX, null, null)))),
            client.intentions(1, "", 0, "/p/A.kt", null, emptyList())?.map { it.shown() },
        )
        val change = client.change(2)!!
        assertEquals(listOf(Triple(1, 2, "{ x }"), Triple(5, 5, "")), change.edits.map { Triple(it.start, it.end, it.text) })
        assertEquals(listOf(null, 4, 9), listOf(change.caret, change.anchor, change.end))
        assertNull(client.change(0))
    }
}
