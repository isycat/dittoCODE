package ditto.ide.code.kotlin

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCalls
import ditto.ide.code.HighlightKey
import ditto.ide.code.Place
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

        override suspend fun ready(root: String, sourceDirectory: String?) { asked += "ready $root $sourceDirectory" }

        override suspend fun colour(document: Long, file: String, text: String, sourceDirectory: String?, open: List<OpenText>): KotlinAnalysed {
            asked += "colour $document $file $text $sourceDirectory ${open.joinToString { "${it.file}=${it.text}" }}"
            return analysed
        }

        override suspend fun stored(file: String, text: String) =
            if (file == "none.kt") null else KotlinStored(analysed.lines, analysed.hints, if (text == "counted") listOf(KotlinUsageCount(0, 6, 3)) else null)

        override suspend fun buildChanged(document: Long) = document == 7L

        override suspend fun buildRead(revision: Long) = revision + 1

        override suspend fun forget(document: Long) { asked += "forget $document" }

        override suspend fun declarationExtensions() = listOf("kv")

        override suspend fun definition(document: Long, file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
            if (offset < 0) null else KotlinLocation("/p/B.kt", offset + document.toInt())

        override suspend fun hasDefinition(document: Long, file: String, text: String, offset: Int) = offset == 3

        override suspend fun inspect(document: Long, file: String, text: String, start: Int, end: Int, asked: Boolean, sourceDirectory: String?, open: List<OpenText>) =
            if (start == 0) null else ditto.ide.Inspection(type = "$text $document $file $start $end $asked", documentation = "<b>")

        override suspend fun occurrences(document: Long, text: String, offset: Int) =
            if (offset < 0) null else listOf(KotlinOccurrence(1, 4, false), KotlinOccurrence(9, 12, true))

        override suspend fun usageCounts(file: String, text: String, sourceDirectory: String?, open: List<OpenText>, within: IntRange?, quick: Boolean) =
            if (file == "none.kt") null else listOf(KotlinUsageCount(0, 6, 3)) + within?.let { listOf(KotlinUsageCount(it.first, it.last, if (quick) 2 else 1)) }.orEmpty()

        override suspend fun uses(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>, exact: Boolean, conventions: Boolean) =
            if (!exact) null else KotlinUses("a", mapOf("/p/A.kt" to listOf(4..4, 9..10)), mapOf("/p/A.kt" to setOf(4)), mapOf("/p/A.kt" to "val a = a"))

        override suspend fun javaUses(file: String, packageName: String, className: String, member: String?, arity: Int, sourceDirectory: String?, open: List<OpenText>) =
            if (member == null) null else KotlinUses(member, mapOf("/p/Use.kt" to listOf(10..13)), emptyMap(), mapOf("/p/Use.kt" to "val x = S.area(2)"))

        override suspend fun implementations(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
            KotlinUses("I", mapOf("/p/C.kt" to listOf(6..6)))

        override suspend fun parameterInfo(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
            ditto.ide.ParameterInfo(listOf(ditto.ide.ParameterInfo.Signature("a: Int, b: String = \"\"", listOf(0..5, 8..21), 1), ditto.ide.ParameterInfo.Signature("", emptyList(), -1)), chosen = 1)

        override suspend fun complete(file: String, text: String, wordStart: Int, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
            listOf(KotlinOffer("listOf", KotlinSymbolKind.FUNCTION, "(vararg T)", "listOf()", 7, listOf(KotlinEdit(1, 2, "import a.b"))), KotlinOffer("val", KotlinSymbolKind.KEYWORD, ""))

        override suspend fun intentions(document: Long, text: String, offset: Int, file: String?, sourceDirectory: String?, open: List<OpenText>) =
            if (file == null) null else listOf(
                KotlinAction(1, "Add braces", KotlinActionKind.INTENTION),
                KotlinAction(2, "Change visibility…", KotlinActionKind.INTENTION, KotlinActionChoice("Change visibility", listOf(KotlinAction(3, "private", KotlinActionKind.ERROR_FIX)))),
            )

        override suspend fun change(action: Long) =
            if (action == 0L) null else KotlinChange(listOf(KotlinEdit(1, 2, "{ x }"), KotlinEdit(5, 5, "")), caret = null, anchor = 4, end = 9)

        override suspend fun introduceCandidates(file: String, text: String, start: Int, end: Int, sourceDirectory: String?, open: List<OpenText>) =
            if (start == end) KotlinIntroduceCandidates(emptyList(), "Cannot perform refactoring without an expression")
            else KotlinIntroduceCandidates(
                listOf(KotlinIntroduceCandidate(start..end, "a + b", listOf(KotlinIntroduceScope(0..20, "fun f()", listOf(3..7, 10..14), listOf("x", "y")), KotlinIntroduceScope(0..30, "class C", emptyList(), null)))),
                null,
            )

        override suspend fun introduceVariable(
            file: String, text: String, range: IntRange, scope: Int, options: KotlinIntroduceOptions, sourceDirectory: String?, open: List<OpenText>,
        ) = if (!options.isVar) KotlinIntroducedVariable(null, "no var")
        else KotlinIntroducedVariable(introduced, null, Place(2, scope))

        override suspend fun introducedTypeWriting(
            file: String, text: String, range: IntRange, scope: Int, options: KotlinIntroduceOptions, introduced: KotlinIntroduced,
            sourceDirectory: String?, open: List<OpenText>,
        ) = if (introduced.names != listOf("sum")) null
        else KotlinTypeWriting(true, KotlinShift(0, 0, "", "import a.B\n"), KotlinShift(3, 3, "", ": Int"), KotlinTypeWriting(false, null, KotlinShift(3, 8, ": Int", ""), null))

        override suspend fun extractCandidates(file: String, text: String, start: Int, end: Int, sourceDirectory: String?, open: List<OpenText>) =
            KotlinExtractCandidates(listOf(KotlinExtractCandidate(start..end, "f(x)", listOf("fun g()", "class C"))), null)

        override suspend fun extractFunction(file: String, text: String, range: IntRange, target: Int, sourceDirectory: String?, open: List<OpenText>) =
            if (target < 0) KotlinExtractedFunction(null, "nowhere", listOf("reads x"))
            else KotlinExtractedFunction(KotlinExtracted(KotlinChange(listOf(KotlinEdit(0, 4, "g()"))), 9..9, listOf(0..0), 9, "g", listOf("g", "h"), listOf("c")), null)

        override suspend fun inlineOffer(file: String, text: String, offset: Int, sourceDirectory: String?, open: List<OpenText>) =
            if (offset < 0) null else KotlinInlineOffer("Inline Function", listOf("All", "This"), listOf(listOf(1..2), emptyList()), null)

        override suspend fun inline(file: String, text: String, offset: Int, choice: Int, sourceDirectory: String?, open: List<OpenText>) =
            KotlinInlined("Inline Function", mapOf("/p/A.kt" to ("f()" to listOf(KotlinEdit(0, 3, "1")))), null, "The code made has an error")

        override suspend fun structure(name: String, text: String) = listOf(
            ditto.ide.StructureNode(
                "C", null, "c", androidx.compose.ui.graphics.Color(0xFF3592C4), Place(0, 6), Place(0, 0), Place(2, 1),
                listOf(ditto.ide.StructureNode("f", "(): Int", "f", androidx.compose.ui.graphics.Color(0x80FF0000.toInt()), Place(1, 8), Place(1, 4), Place(1, 16))),
            ),
        )
    }

    private val introduced = KotlinIntroduced(KotlinChange(listOf(KotlinEdit(0, 0, "val sum = a + b\n"))), 4..6, listOf(20..22), 4, listOf("sum"), listOf("sum", "plus"))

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
        client.ready("/p", null)
        val stored = client.stored("/p/A.kt", "counted")!!
        assertEquals(analysed.lines.lines.map { it?.toList() }, stored.lines.lines.map { it?.toList() })
        assertEquals(listOf(12 to "name:"), stored.hints.map { it.offset to it.text })
        assertEquals(listOf(Triple(0, 6, 3)), stored.counts?.map { Triple(it.start, it.name, it.count) })
        assertNull(client.stored("/p/A.kt", "")!!.counts)
        assertNull(client.stored("none.kt", ""))
        assertEquals(true, client.buildChanged(7))
        assertEquals(false, client.buildChanged(8))
        assertEquals(42L, client.buildRead(41))
        client.forget(3)
        assertEquals(listOf("kv"), client.declarationExtensions())
        assertEquals(listOf("prepare /p/A.kt /p", "ready /p null", "forget 3"), asked)
    }

    @Test
    fun theQueriesCrossWhole() = runBlocking {
        assertEquals("/p/B.kt" to 12, client.definition(2, "/p/A.kt", "", 10, null, emptyList())?.let { it.file to it.offset })
        assertNull(client.definition(2, "/p/A.kt", "", -1, null, emptyList()))
        assertEquals(listOf(true, false), listOf(client.hasDefinition(1, "/p/A.kt", "", 3), client.hasDefinition(1, "/p/A.kt", "", 4)))
        assertEquals(ditto.ide.Inspection(type = "x 1 /p/A.kt 1 3 true", documentation = "<b>"), client.inspect(1, "/p/A.kt", "x", 1, 3, true, null, emptyList()))
        assertNull(client.inspect(1, "/p/A.kt", "x", 0, 0, false, null, emptyList()))
        assertEquals(listOf(Triple(1, 4, false), Triple(9, 12, true)), client.occurrences(1, "", 0)?.map { Triple(it.start, it.end, it.write) })
        assertNull(client.occurrences(1, "", -1))
        assertEquals(listOf(Triple(0, 6, 3)), client.usageCounts("/p/A.kt", "", null, emptyList(), null, false)?.map { Triple(it.start, it.name, it.count) })
        assertEquals(listOf(Triple(0, 6, 3), Triple(20, 90, 1)), client.usageCounts("/p/A.kt", "", null, emptyList(), 20..90, false)?.map { Triple(it.start, it.name, it.count) })
        assertEquals(listOf(Triple(0, 6, 3), Triple(20, 90, 2)), client.usageCounts("/p/A.kt", "", null, emptyList(), 20..90, true)?.map { Triple(it.start, it.name, it.count) })
        assertNull(client.usageCounts("none.kt", "", null, emptyList(), null, false))
        val uses = client.uses("/p/A.kt", "", 4, null, emptyList(), exact = true, conventions = false)!!
        assertEquals(listOf("a", mapOf("/p/A.kt" to listOf(4..4, 9..10)), mapOf("/p/A.kt" to setOf(4)), mapOf("/p/A.kt" to "val a = a")), listOf(uses.name, uses.byFile, uses.declared, uses.texts))
        assertNull(client.uses("/p/A.kt", "", 4, null, emptyList(), exact = false, conventions = false))
        val javaUses = client.javaUses("/p/S.java", "demo", "S", "area", 1, "/p", emptyList())!!
        assertEquals(listOf("area", mapOf("/p/Use.kt" to listOf(10..13)), mapOf("/p/Use.kt" to "val x = S.area(2)")), listOf(javaUses.name, javaUses.byFile, javaUses.texts))
        assertNull(client.javaUses("/p/S.java", "demo", "S", null, -1, null, emptyList()))
        assertEquals(mapOf("/p/C.kt" to listOf(6..6)), client.implementations("/p/A.kt", "", 0, null, emptyList())?.byFile)
        val info = client.parameterInfo("/p/A.kt", "", 0, null, emptyList())!!
        assertEquals(1, info.chosen)
        assertEquals(listOf(Triple("a: Int, b: String = \"\"", listOf(0..5, 8..21), 1), Triple("", emptyList<IntRange>(), -1)), info.signatures.map { Triple(it.text, it.parameters, it.active) })
        assertEquals(
            listOf(listOf<Any>("listOf", KotlinSymbolKind.FUNCTION, "(vararg T)", "listOf()", 7, listOf(Triple(1, 2, "import a.b"))), listOf<Any>("val", KotlinSymbolKind.KEYWORD, "", "val", 3, emptyList<Any>())),
            client.complete("/p/A.kt", "", 0, 0, null, emptyList()).map { listOf(it.text, it.kind, it.detail, it.insert, it.caretAt, it.imports.map { edit -> Triple(edit.start, edit.end, edit.text) }) },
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

    @Test
    fun theRefactoringsCrossWhole() = runBlocking {
        val candidates = client.introduceCandidates("/p/A.kt", "", 3, 7, null, emptyList())
        assertNull(candidates.why)
        val candidate = candidates.candidates.single()
        assertEquals(listOf(3..7, "a + b"), listOf(candidate.range, candidate.label))
        assertEquals(
            listOf(listOf(0..20, "fun f()", listOf(3..7, 10..14), listOf("x", "y")), listOf(0..30, "class C", emptyList<IntRange>(), null)),
            candidate.scopes.map { listOf(it.ranges, it.label, it.occurrences, it.destructuring) },
        )
        assertEquals("Cannot perform refactoring without an expression", client.introduceCandidates("/p/A.kt", "", 3, 3, null, emptyList()).why)
        val options = KotlinIntroduceOptions(all = false, isVar = true, explicitType = true, destructure = false)
        val made = client.introduceVariable("/p/A.kt", "", 3..7, 1, options, null, emptyList())
        fun KotlinIntroduced.shown() = listOf(change.edits.map { Triple(it.start, it.end, it.text) }, declared, uses, caret, names, suggestions)
        assertEquals(introduced.shown(), made.introduced?.shown())
        assertEquals(Place(2, 1), made.caret)
        assertEquals("no var", client.introduceVariable("/p/A.kt", "", 3..7, 1, KotlinIntroduceOptions(), null, emptyList()).why)
        val writing = client.introducedTypeWriting("/p/A.kt", "", 3..7, 1, options, introduced, null, emptyList())!!
        fun KotlinShift?.shown() = this?.let { listOf(it.start, it.end, it.old, it.text) }
        assertEquals(listOf(true, listOf(0, 0, "", "import a.B\n"), listOf(3, 3, "", ": Int")), listOf(writing.written, writing.before.shown(), writing.after.shown()))
        assertEquals(listOf(false, null, listOf(3, 8, ": Int", ""), null), writing.back!!.let { listOf(it.written, it.before.shown(), it.after.shown(), it.back) })
        assertNull(client.introducedTypeWriting("/p/A.kt", "", 3..7, 1, options, KotlinIntroduced(KotlinChange(emptyList()), 0..0, emptyList(), 0, listOf("a", "b")), null, emptyList()))
        val extract = client.extractCandidates("/p/A.kt", "", 2, 5, null, emptyList()).candidates.single()
        assertEquals(listOf(2..5, "f(x)", listOf("fun g()", "class C")), listOf(extract.range, extract.label, extract.targets))
        val extracted = client.extractFunction("/p/A.kt", "", 2..5, 0, null, emptyList()).extracted!!
        assertEquals(
            listOf(listOf(Triple(0, 4, "g()")), 9..9, listOf(0..0), 9, "g", listOf("g", "h"), listOf("c")),
            listOf(extracted.change.edits.map { Triple(it.start, it.end, it.text) }, extracted.declared, extracted.calls, extracted.caret, extracted.name, extracted.suggestions, extracted.conflicts),
        )
        val notExtracted = client.extractFunction("/p/A.kt", "", 2..5, -1, null, emptyList())
        assertEquals(listOf(null, "nowhere", listOf("reads x")), listOf(notExtracted.extracted, notExtracted.why, notExtracted.conflicts))
        val offer = client.inlineOffer("/p/A.kt", "", 0, null, emptyList())!!
        assertEquals(listOf("Inline Function", listOf("All", "This"), listOf(listOf(1..2), emptyList()), null), listOf(offer.title, offer.choices, offer.marks, offer.why))
        assertNull(client.inlineOffer("/p/A.kt", "", -1, null, emptyList()))
        val inlined = client.inline("/p/A.kt", "", 0, 1, null, emptyList())
        assertEquals(
            listOf("Inline Function", mapOf("/p/A.kt" to ("f()" to listOf(Triple(0, 3, "1")))), null, "The code made has an error"),
            listOf(inlined.title, inlined.files.mapValues { (_, v) -> v.first to v.second.map { Triple(it.start, it.end, it.text) } }, inlined.why, inlined.conflict),
        )
    }

    @Test
    fun theStructureCrossesWhole() = runBlocking {
        fun ditto.ide.StructureNode.shown(): List<Any?> = listOf(name, detail, mark, tint, at, start, end, children.map { it.shown() })
        assertEquals(service.structure("A.kt", "").map { it.shown() }, client.structure("A.kt", "").map { it.shown() })
    }
}
