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
}
