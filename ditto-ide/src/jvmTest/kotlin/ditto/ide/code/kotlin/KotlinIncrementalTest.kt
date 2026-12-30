package ditto.ide.code.kotlin

import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies in-block incremental Kotlin K2 analysis ([KotlinAnalysis.analyse] with `incremental = true`) produces
 * field-by-field identical colours, hints, diagnostics, unused imports, Go to Definition, occurrences, and inspections
 * compared to a fresh full analysis, and cleanly falls back on out-of-block / structural edits.
 */
class KotlinIncrementalTest {
    private val stdlib: List<File> = System.getProperty("java.class.path")
        .split(File.pathSeparator)
        .map { Path.of(it) }
        .filter { it.fileName.toString().matches(Regex("""kotlin-stdlib-\d.*\.jar""")) }
        .map { it.toFile() }

    private fun assertParity(
        label: String,
        inc: KotlinAnalysis.Resolved,
        full: KotlinAnalysis.Resolved,
        probeOffsets: List<Int> = emptyList(),
    ) {
        val incMarks = KotlinColours.marks(inc, unused = inc.unusedImports).map { "${it.start}..${it.end}:${it.key.name}" }.sorted()
        val fullMarks = KotlinColours.marks(full, unused = full.unusedImports).map { "${it.start}..${it.end}:${it.key.name}" }.sorted()
        assertEquals(fullMarks, incMarks, "$label: semantic marks diverged")

        val incHints = KotlinParameterHints.all(inc).map { "${it.offset}:${it.text}" }
        val fullHints = KotlinParameterHints.all(full).map { "${it.offset}:${it.text}" }
        assertEquals(fullHints, incHints, "$label: parameter/type hints diverged")

        val incDiags = inc.diagnostics.map { "${it.name}:${it.severity}:${it.ranges.map { r -> "${r.startOffset}..${r.endOffset}" }}:${it.message}" }.sorted()
        val fullDiags = full.diagnostics.map { "${it.name}:${it.severity}:${it.ranges.map { r -> "${r.startOffset}..${r.endOffset}" }}:${it.message}" }.sorted()
        assertEquals(fullDiags, incDiags, "$label: diagnostics diverged")

        val incUnused = inc.unusedImports.map { it.textRange.startOffset..it.textRange.endOffset }
        val fullUnused = full.unusedImports.map { it.textRange.startOffset..it.textRange.endOffset }
        assertEquals(fullUnused, incUnused, "$label: unused imports diverged")

        val incInspect = KotlinInspection(inc, { null }, { null })
        val fullInspect = KotlinInspection(full, { null }, { null })
        for (offset in probeOffsets) {
            val incDecl = KotlinColours.declarationAt(inc, offset)?.textRange
            val fullDecl = KotlinColours.declarationAt(full, offset)?.textRange
            assertEquals(fullDecl, incDecl, "$label: declarationAt($offset) diverged")

            val incOcc = KotlinOccurrences.at(inc, offset)?.map { "${it.start}..${it.end}:${it.write}" }
            val fullOcc = KotlinOccurrences.at(full, offset)?.map { "${it.start}..${it.end}:${it.write}" }
            assertEquals(fullOcc, incOcc, "$label: occurrences($offset) diverged")

            val incInfo = incInspect.ofName(offset)
            val fullInfo = fullInspect.ofName(offset)
            assertEquals(fullInfo?.declaration, incInfo?.declaration, "$label: inspection declaration($offset) diverged")
            assertEquals(fullInfo?.type, incInfo?.type, "$label: inspection type($offset) diverged")
        }
    }

    @Test
    fun topLevelAndMemberEditsMatchFullAnalysisExactly() {
        val peer = KotlinAnalysis.Source(
            "Peer.kt",
            """
            package sample

            fun helper(count: Int, label: String): String = "${'$'}label:${'$'}count"

            class Box(val value: Int) {
                fun doubled(): Int = value * 2
            }
            """.trimIndent(),
        )
        val initial = """
            package sample

            import kotlin.math.abs
            import kotlin.math.max

            val aboveProp: Int = 10

            fun first(a: Int, unusedParam: String): Int {
                val base = aboveProp + a
                val b = Box(base)
                return b.doubled() + helper(1, "ok").length
            }

            class Worker(private val factor: Int) {
                val marker: Int = 7

                fun compute(x: Any?): Int {
                    val v = if (x is String) x.length else 0
                    return v * factor + marker
                }

                fun second(n: Int): Int {
                    val z = abs(n)
                    return z + belowProp
                }
            }

            val belowProp: Int = 20

            fun trailing(): Int {
                val bad: Int = "wrong"
                return bad + belowProp
            }
        """.trimIndent()

        KotlinAnalysis(stdlib).use { incAnalysis ->
            KotlinAnalysis(stdlib).use { fullAnalysis ->
                val name = "Main.kt"
                val r0 = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, initial), listOf(peer), incremental = true))
                val f0 = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, initial), listOf(peer), incremental = false))
                assertEquals(0, incAnalysis.incrementalHits)
                assertParity("initial", r0, f0)

                // Edit 1: add lines inside `first`, shifting all offsets below it, plus using `max` (making import used) and introducing an error.
                val edit1 = initial.replace(
                    """return b.doubled() + helper(1, "ok").length""",
                    """val m = max(a, 5)
                val typedErr: String = m
                return b.doubled() + m + helper(2, "yes").length + typedErr.length""",
                )
                val r1 = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, edit1), listOf(peer), incremental = true))
                val f1 = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, edit1), listOf(peer), incremental = false))
                assertEquals(1, incAnalysis.incrementalHits, "edit inside top-level function must hit incremental fast path")
                assertParity(
                    "edit1-topLevel",
                    r1,
                    f1,
                    listOf(
                        edit1.indexOf("aboveProp + a"),
                        edit1.indexOf("b.doubled()"),
                        edit1.indexOf("belowProp\n"),
                        edit1.indexOf("trailing()"),
                        edit1.indexOf("bad + belowProp"),
                    ),
                )

                // Edit 2: fix the type error inside `first` and drop `max` again (making `max` import unused again).
                val edit2 = edit1.replace(
                    """val m = max(a, 5)
                val typedErr: String = m
                return b.doubled() + m + helper(2, "yes").length + typedErr.length""",
                    """val ok = a + 3
                return b.doubled() + ok + helper(2, "yes").length""",
                )
                val r2 = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, edit2), listOf(peer), incremental = true))
                val f2 = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, edit2), listOf(peer), incremental = false))
                assertEquals(2, incAnalysis.incrementalHits, "second edit inside same function must hit incremental fast path")
                assertParity(
                    "edit2-sameFunction",
                    r2,
                    f2,
                    listOf(
                        edit2.indexOf("ok = a + 3"),
                        edit2.indexOf("belowProp\n"),
                        edit2.indexOf("marker\n"),
                    ),
                )

                // Edit 3: switch to a different function (`Worker.compute`) inside a class, using smart cast + `this` + local lambda + labeled return + CFG diagnostics.
                val edit3 = edit2.replace(
                    "val v = if (x is String) x.length else 0\n        return v * factor + marker",
                    "val v = if (x is String) x.length + x.hashCode() else 0\n        val sum = listOf(1, 2).sumOf { it * factor }\n        val dead = 1\n        if (v < 0) return@compute 0\n        return v + sum + this.marker + belowProp\n        val unreachable = dead + 1",
                )
                assertTrue(edit3 != edit2, "edit3 replacement must match")
                val r3 = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, edit3), listOf(peer), incremental = true))
                val f3 = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, edit3), listOf(peer), incremental = false))
                assertEquals(3, incAnalysis.incrementalHits, "switching to member function must hit incremental fast path")
                assertParity(
                    "edit3-memberFunction",
                    r3,
                    f3,
                    listOf(
                        edit3.indexOf("x.length + x.hashCode()"),
                        edit3.indexOf("this.marker"),
                        edit3.indexOf("belowProp\n"),
                        edit3.indexOf("ok = a + 3"),
                    ),
                )

                // Edit 4: empty body `{}` inside `second` (triggers missing return CFG diagnostic).
                val edit4 = edit3.replace(
                    "val z = abs(n)\n        return z + belowProp",
                    "",
                )
                assertTrue(edit4 != edit3, "edit4 replacement must match")
                val r4 = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, edit4), listOf(peer), incremental = true))
                val f4 = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, edit4), listOf(peer), incremental = false))
                assertEquals(4, incAnalysis.incrementalHits, "emptying body must still hit incremental fast path")
                assertParity("edit4-emptyBody", r4, f4)

                // Follow-up analyseMentions after body-mutated incremental edits must rebuild cleanly and return exact offsets.
                val targetSource = KotlinAnalysis.Source(name, edit4)
                val belowDecl = r4.file.declarations.filterIsInstance<org.jetbrains.kotlin.psi.KtProperty>().first { it.name == "belowProp" }
                val mentions = KotlinMentions.of(listOf(belowDecl), emptySet())
                val found = incAnalysis.analyseMentions(listOf(targetSource, peer), mentions, within = { true })
                assertNotNull(found[0])
                assertEquals(edit4, found[0]!!.file.text)
            }
        }
    }

    @Test
    fun outOfBlockEditsFallBackCleanly() {
        val initial = """
            package sample

            fun plain(x: Int): Int {
                return x + 1
            }

            fun withDefault(x: Int = 1): Int {
                return x + 2
            }
        """.trimIndent()

        KotlinAnalysis(stdlib).use { analysis ->
            val name = "Fallback.kt"
            assertNotNull(analysis.analyse(KotlinAnalysis.Source(name, initial), incremental = true))
            assertEquals(0, analysis.incrementalHits)

            // Signature edit -> fallback
            val sigEdit = initial.replace("fun plain(x: Int): Int", "fun plain(x: Int, y: Int): Int")
            val rSig = assertNotNull(analysis.analyse(KotlinAnalysis.Source(name, sigEdit), incremental = true))
            assertEquals(0, analysis.incrementalHits, "signature change must fall back")
            assertEquals(sigEdit, rSig.file.text)

            // Default-value expression edit in header -> fallback
            val defEdit = sigEdit.replace("fun withDefault(x: Int = 1): Int", "fun withDefault(x: Int = 99): Int")
            assertNotNull(analysis.analyse(KotlinAnalysis.Source(name, defEdit), incremental = true))
            assertEquals(0, analysis.incrementalHits, "editing default parameter value in header must fall back")

            // Unbalanced brace edit inside body -> fallback
            val unbalanced = defEdit.replace("return x + 1", "if (x > 0) { return x + 1")
            assertNotNull(analysis.analyse(KotlinAnalysis.Source(name, unbalanced), incremental = true))
            assertEquals(0, analysis.incrementalHits, "unbalanced brace must fall back")

            // Contract keyword inside body -> fallback (after restoring balanced file)
            assertNotNull(analysis.analyse(KotlinAnalysis.Source(name, initial), incremental = true))
            val contractEdit = initial.replace("return x + 1", "val contract = x; return contract")
            assertNotNull(analysis.analyse(KotlinAnalysis.Source(name, contractEdit), incremental = true))
            assertEquals(0, analysis.incrementalHits, "body mentioning contract must fall back")

            // Clean in-block edit after fallback recovers incremental mode.
            assertNotNull(analysis.analyse(KotlinAnalysis.Source(name, initial), incremental = true))
            val inBlock = initial.replace("return x + 1", "return x + 42")
            assertNotNull(analysis.analyse(KotlinAnalysis.Source(name, inBlock), incremental = true))
            assertEquals(1, analysis.incrementalHits, "clean in-block edit after fallback must hit incremental path")
        }
    }

    @Test
    fun expressionBodiedFunctionsWithExplicitReturnTypeMatchFullAnalysisAndImplicitFallsBack() {
        val initial = """
            package sample

            import kotlin.math.abs

            fun typedExpr(x: Int): Int = x + 1

            fun implicitExpr(x: Int) = x + 2

            class Calc(private val base: Int) {
                fun scaled(n: Int): Int = base * n
            }

            fun caller(): Int = typedExpr(3) + implicitExpr(4) + Calc(2).scaled(5)
        """.trimIndent()

        KotlinAnalysis(stdlib).use { incAnalysis ->
            KotlinAnalysis(stdlib).use { fullAnalysis ->
                val name = "Expr.kt"
                assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, initial), incremental = true))
                assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, initial), incremental = false))
                assertEquals(0, incAnalysis.incrementalHits)

                // Edit 1: change top-level expression-bodied function's AST shape (binary -> if-expression) and use `abs`.
                val edit1 = initial.replace("= x + 1", "= if (x < 0) abs(x) else x + 10")
                val r1 = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, edit1), incremental = true))
                val f1 = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, edit1), incremental = false))
                assertEquals(1, incAnalysis.incrementalHits, "explicitly-typed expression body must hit incremental path")
                assertParity("expr1-topLevel", r1, f1, listOf(edit1.indexOf("abs(x)"), edit1.indexOf("typedExpr(3)")))

                // Edit 2: introduce a return type mismatch inside member expression-bodied function.
                val edit2 = edit1.replace("= base * n", "= \"bad\"")
                val r2 = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, edit2), incremental = true))
                val f2 = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, edit2), incremental = false))
                assertEquals(2, incAnalysis.incrementalHits, "member expression body must hit incremental path")
                assertParity("expr2-typeMismatch", r2, f2, listOf(edit2.indexOf("Calc(2).scaled(5)")))

                // Edit 3: fix member expression body back to valid expression, appending at end of expression.
                val edit3 = edit2.replace("= \"bad\"", "= base * n + 7")
                val r3 = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, edit3), incremental = true))
                val f3 = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, edit3), incremental = false))
                assertEquals(3, incAnalysis.incrementalHits, "fixing member expression body must hit incremental path")
                assertParity("expr3-fixed", r3, f3)

                // Edit 4: editing implicit-return-type expression function MUST fall back (changing its type affects callers!).
                val edit4 = edit3.replace("= x + 2", "= \"nowString\"")
                val r4 = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, edit4), incremental = true))
                val f4 = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, edit4), incremental = false))
                assertEquals(3, incAnalysis.incrementalHits, "implicit return-type expression body must fall back to full analysis")
                assertParity("expr4-implicitFallback", r4, f4)
            }
        }
    }

    @Test
    fun functionsWithDefaultParametersMatchFullAnalysisExactly() {
        val initial = """
            package sample

            import kotlin.math.max
            import kotlin.math.min

            fun helper(n: Int): Int = n * 2

            fun render(
                a: Int,
                b: Int = a + max(1, 2),
                unused: Int = 7,
                onClick: () -> Int = { helper(a) },
            ): Int {
                val base = a + b + onClick()
                return base
            }

            class Widget(private val scale: Int) {
                fun badDefault(x: Int = "wrong"): Int {
                    return x + scale
                }

                fun exprDefault(x: Int, step: Int = 1): Int = x + step * scale
            }
        """.trimIndent()

        KotlinAnalysis(stdlib).use { incAnalysis ->
            KotlinAnalysis(stdlib).use { fullAnalysis ->
                val name = "Defaults.kt"
                val r0 = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, initial), incremental = true))
                val f0 = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, initial), incremental = false))
                assertEquals(0, incAnalysis.incrementalHits)
                assertParity("def0-initial", r0, f0)

                // Edit 1: edit body of function with earlier-param, import, unused, and lambda default parameters + local default function.
                val edit1 = initial.replace(
                    "val base = a + b + onClick()\n    return base",
                    "fun local(k: Int = 3): Int = k + a\n    val extra = min(b, local())\n    return extra + onClick()",
                )
                assertTrue(edit1 != initial)
                val r1 = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, edit1), incremental = true))
                val f1 = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, edit1), incremental = false))
                assertEquals(1, incAnalysis.incrementalHits, "in-block edit on function with default parameters must hit incremental path")
                assertParity(
                    "def1-blockWithDefaults",
                    r1,
                    f1,
                    listOf(
                        edit1.indexOf("a + max(1, 2)"),
                        edit1.indexOf("helper(a)"),
                        edit1.indexOf("extra + onClick()"),
                        edit1.indexOf("x + scale"),
                    ),
                )

                // Edit 2: edit body of function that ALREADY has a type error in its default parameter (error must stay reported at exact offset!).
                val edit2 = edit1.replace("return x + scale", "val doubled = x * 2\n        return doubled + scale")
                assertTrue(edit2 != edit1)
                val r2 = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, edit2), incremental = true))
                val f2 = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, edit2), incremental = false))
                assertEquals(2, incAnalysis.incrementalHits, "in-block edit on member with errored default parameter must hit incremental path")
                assertParity("def2-erroredDefault", r2, f2)

                // Edit 3: edit expression-bodied function with default parameter and explicit return type.
                val edit3 = edit2.replace("= x + step * scale", "= x * 2 + step * scale")
                assertTrue(edit3 != edit2)
                val r3 = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, edit3), incremental = true))
                val f3 = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, edit3), incremental = false))
                assertEquals(3, incAnalysis.incrementalHits, "expression-bodied edit with default parameter must hit incremental path")
                assertParity("def3-exprDefault", r3, f3)
            }
        }
    }

    @Test
    fun benchmarkInBlockEditOnArrangementStore() {
        val listed = KotlinIncrementalTest::class.java.getResource("/benchmark/module/files.txt")!!.readText().lines().filter { it.isNotBlank() }
        val sources = listed.map { path ->
            val fileName = path.substringAfterLast('/')
            val content = KotlinIncrementalTest::class.java.getResourceAsStream("/benchmark/module/$path")!!.bufferedReader().readText()
            KotlinAnalysis.Source(fileName, content)
        }
        val target = sources.first { it.name == "ArrangementStore.kt" }
        val others = sources.filter { it !== target }
        val insertAt = target.text.indexOf('\n', target.text.indexOf("fun recordsNear(")) + 1
        assertTrue(insertAt > 0, "could not find recordsNear in ArrangementStore.kt")

        KotlinAnalysis(stdlib).use { analysis ->
            assertNotNull(analysis.analyse(target, others, incremental = true))
            assertEquals(0, analysis.incrementalHits)

            // Warm 5 edits inside recordsNear, then time 10 edits.
            repeat(5) { i ->
                val edited = target.text.substring(0, insertAt) + "        val warm$i = $i\n" + target.text.substring(insertAt)
                assertNotNull(analysis.analyse(KotlinAnalysis.Source(target.name, edited), others, incremental = true))
            }
            var lastRes: KotlinAnalysis.Resolved? = null
            val times = (1..10).map { i ->
                val edited = target.text.substring(0, insertAt) + "        val edit$i = $i\n" + target.text.substring(insertAt)
                val started = System.nanoTime()
                val res = assertNotNull(analysis.analyse(KotlinAnalysis.Source(target.name, edited), others, incremental = true))
                val ms = (System.nanoTime() - started) / 1e6
                lastRes = res
                ms
            }.sorted()
            val median = times[times.size / 2]
            val p90 = times[(times.size * 9) / 10 - 1]
            println("incremental in-block edit in ArrangementStore.kt (1,208 lines, 18 files): hits=${analysis.incrementalHits}, warm median %.1f ms, p90 %.1f ms; last: %s".format(median, p90, analysis.timings))
            assertEquals(15, analysis.incrementalHits, "all 15 in-block edits must hit incremental fast path")

            // Verify final incremental result matches fresh full analysis on real 1,208-line ArrangementStore.kt!
            val finalEdited = target.text.substring(0, insertAt) + "        val edit10 = 10\n" + target.text.substring(insertAt)
            val incFinal = assertNotNull(lastRes)
            KotlinAnalysis(stdlib).use { full ->
                val fullFinal = assertNotNull(full.analyse(KotlinAnalysis.Source(target.name, finalEdited), others, incremental = false))
                assertParity("ArrangementStore.kt", incFinal, fullFinal)
            }
            // Time warm passing completion on 1,208-line ArrangementStore.kt (18 files).
            val compText = finalEdited.substring(0, insertAt) + "        val c = ${KotlinCompletions.PLACEHOLDER}\n" + finalEdited.substring(insertAt)
            val compAt = compText.indexOf(KotlinCompletions.PLACEHOLDER)
            val compTimes = (1..5).map {
                val t0 = System.nanoTime()
                val res = assertNotNull(analysis.analyse(KotlinAnalysis.Source(target.name, compText), others, checks = false, passing = true, at = compAt, incremental = true))
                assertTrue(KotlinCompletions.at(res, compAt, "rec").isNotEmpty())
                (System.nanoTime() - t0) / 1e6
            }.sorted()
            println("incremental completion in ArrangementStore.kt (1,208 lines, 18 files): passingHits=${analysis.incrementalPassingHits}, median %.1f ms".format(compTimes[compTimes.size / 2]))
            assertEquals(5, analysis.incrementalPassingHits)
        }
    }

    @Test
    fun completionAndParameterInfoUseIncrementalPassingFastPathWithFullParity() {
        val peer = KotlinAnalysis.Source(
            "Peer.kt",
            """
            package sample

            class Account(val balance: Int, val owner: String) {
                fun deposit(amount: Int, note: String = ""): Int = balance + amount
            }
            """.trimIndent(),
        )
        val initial = """
            package sample

            private fun secretCalc(x: Int, scale: Int = 2): Int = x * scale

            fun process(account: Account, raw: Any): Int {
                val base = account.deposit(10, "init")
                val len = if (raw is String) raw.length else 0
                return base + len
            }

            fun quick(account: Account): Int = account.balance
        """.trimIndent()

        KotlinAnalysis(stdlib).use { incAnalysis ->
            KotlinAnalysis(stdlib).use { fullAnalysis ->
                val name = "Complete.kt"
                assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, initial), listOf(peer), incremental = true))
                assertEquals(0, incAnalysis.incrementalHits)
                assertEquals(0, incAnalysis.incrementalPassingHits)

                // 1. Parameter info on unchanged text -> instant passing hit with exact parity.
                val paramAt = initial.indexOf("10, \"init\"")
                val pInc = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, initial), listOf(peer), checks = false, passing = true, at = paramAt, incremental = true))
                val pFull = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, initial), listOf(peer), checks = false, passing = true, at = paramAt, incremental = false))
                assertEquals(1, incAnalysis.incrementalPassingHits, "unchanged-text parameterInfo must hit passing fast path")
                val infoInc = assertNotNull(KotlinParameterInfo.of(pInc, paramAt))
                val infoFull = assertNotNull(KotlinParameterInfo.of(pFull, paramAt))
                assertEquals(infoFull.chosen, infoInc.chosen)
                assertEquals(
                    infoFull.signatures.map { Triple(it.text, it.parameters, it.active) },
                    infoInc.signatures.map { Triple(it.text, it.parameters, it.active) },
                )

                // 2. Member completion with placeholder inside block body (after dot on Account and smart-cast String).
                val dotText = initial.replace("return base + len", "val probe = account.${KotlinCompletions.PLACEHOLDER}\n    return base + len")
                val dotAt = dotText.indexOf(KotlinCompletions.PLACEHOLDER)
                val c1Inc = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, dotText), listOf(peer), checks = false, passing = true, at = dotAt, incremental = true))
                val c1Full = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, dotText), listOf(peer), checks = false, passing = true, at = dotAt, incremental = false))
                assertEquals(2, incAnalysis.incrementalPassingHits, "member completion must hit passing fast path")
                assertEquals(
                    KotlinCompletions.at(c1Full, dotAt, "dep").map { "${it.text}|${it.kind}|${it.detail}" },
                    KotlinCompletions.at(c1Inc, dotAt, "dep").map { "${it.text}|${it.kind}|${it.detail}" },
                )

                // 3. Unqualified completion referencing a private top-level function in the same file + local variable.
                val privText = initial.replace("return base + len", "val probe = ${KotlinCompletions.PLACEHOLDER}\n    return base + len")
                val privAt = privText.indexOf(KotlinCompletions.PLACEHOLDER)
                val c2Inc = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, privText), listOf(peer), checks = false, passing = true, at = privAt, incremental = true))
                val c2Full = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, privText), listOf(peer), checks = false, passing = true, at = privAt, incremental = false))
                assertEquals(3, incAnalysis.incrementalPassingHits, "unqualified completion must hit passing fast path")
                val offersInc = KotlinCompletions.at(c2Inc, privAt, "sec").map { "${it.text}|${it.kind}|${it.detail}" }
                val offersFull = KotlinCompletions.at(c2Full, privAt, "sec").map { "${it.text}|${it.kind}|${it.detail}" }
                assertTrue(offersInc.any { it.startsWith("secretCalc|") }, "private top-level function must be offered")
                assertEquals(offersFull, offersInc)

                // 4. Subsequent normal in-block edit must STILL hit incremental fast path with zero placeholder leakage!
                val edited = initial.replace("return base + len", "val added = secretCalc(base)\n    return added + len")
                val eInc = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, edited), listOf(peer), incremental = true))
                val eFull = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, edited), listOf(peer), incremental = false))
                assertEquals(1, incAnalysis.incrementalHits, "follow-up normal edit must hit incremental path after passing completions")
                assertParity("postPassingEdit", eInc, eFull)

                // 5. Expression-bodied completion right after an incremental edit!
                val exprDot = edited.replace("= account.balance", "= account.${KotlinCompletions.PLACEHOLDER}")
                val exprAt = exprDot.indexOf(KotlinCompletions.PLACEHOLDER)
                val c3Inc = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, exprDot), listOf(peer), checks = false, passing = true, at = exprAt, incremental = true))
                val c3Full = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, exprDot), listOf(peer), checks = false, passing = true, at = exprAt, incremental = false))
                assertEquals(4, incAnalysis.incrementalPassingHits, "expression-bodied completion after edit must hit passing fast path")
                assertEquals(
                    KotlinCompletions.at(c3Full, exprAt, "bal").map { "${it.text}|${it.kind}|${it.detail}" },
                    KotlinCompletions.at(c3Inc, exprAt, "bal").map { "${it.text}|${it.kind}|${it.detail}" },
                )
            }
        }
    }

    @Test
    fun usageCountsAfterInBlockEditPreservePeerCountsAndKeepIncrementalCacheWarm() {
        val dir = java.nio.file.Files.createTempDirectory("ditto-inc-usage")
        val doc = System.nanoTime()
        try {
            val mainFile = dir.resolve("Main.kt")
            val peerFile = dir.resolve("Peer.kt")
            val peerText = """
                package sample

                fun callFromPeer(): Int = shared() + shared()
            """.trimIndent()
            val v0 = """
                package sample

                private fun helper(): Int = 1

                fun shared(): Int {
                    return helper()
                }

                fun entry(): Int {
                    return shared()
                }
            """.trimIndent()
            java.nio.file.Files.writeString(peerFile, peerText)
            java.nio.file.Files.writeString(mainFile, v0)

            fun namesAndCounts(text: String, counts: List<KotlinUsageCount>): Map<String, Int> {
                val out = LinkedHashMap<String, Int>()
                for (c in counts) {
                    var end = c.name
                    while (end < text.length && (text[end].isLetterOrDigit() || text[end] == '_')) end++
                    out[text.substring(c.name, end)] = c.count
                }
                return out
            }

            kotlinx.coroutines.runBlocking {
                // Initial colour + full usageCounts: `helper` used 1x (in Main), `shared` used 3x (1x in Main + 2x in Peer), `entry` used 0x.
                val hits0 = KotlinColouring.incrementalHits()
                KotlinColouring.colour(doc, mainFile, v0, dir, mapOf(mainFile to v0, peerFile to peerText))
                val c0 = assertNotNull(KotlinColouring.usageCounts(mainFile, v0, dir, mapOf(mainFile to v0, peerFile to peerText)))
                assertEquals(mapOf("helper" to 1, "shared" to 3, "entry" to 0), namesAndCounts(v0, c0))

                // In-block edit inside `entry`: adds 1 more use of `helper()` and 1 more use of `shared()` in Main.kt!
                val v1 = v0.replace("return shared()", "val extra = helper() + shared()\n    return shared() + extra")
                KotlinColouring.colour(doc, mainFile, v1, dir, mapOf(mainFile to v1, peerFile to peerText))
                val hits1 = KotlinColouring.incrementalHits()
                assertEquals(hits0 + 1, hits1, "v1 edit after initial usageCounts must hit incremental path")
                val c1 = assertNotNull(KotlinColouring.usageCounts(mainFile, v1, dir, mapOf(mainFile to v1, peerFile to peerText)))
                assertEquals(mapOf("helper" to 2, "shared" to 4, "entry" to 0), namesAndCounts(v1, c1))

                // Second in-block edit right after usageCounts: removes the extra `shared()` use in Main.kt; peer uses stay exact!
                val v2 = v1.replace("return shared() + extra", "return extra")
                KotlinColouring.colour(doc, mainFile, v2, dir, mapOf(mainFile to v2, peerFile to peerText))
                val hits2 = KotlinColouring.incrementalHits()
                assertEquals(hits1 + 1, hits2, "v2 edit after post-edit usageCounts must STILL hit incremental path")
                val c2 = assertNotNull(KotlinColouring.usageCounts(mainFile, v2, dir, mapOf(mainFile to v2, peerFile to peerText)))
                assertEquals(mapOf("helper" to 2, "shared" to 3, "entry" to 0), namesAndCounts(v2, c2))

                // Peer file edit invalidates ownPeerCounts and recounts accurately (shared drops from 3 to 2).
                val peerEdited = peerText.replace("shared() + shared()", "shared()")
                java.nio.file.Files.writeString(peerFile, peerEdited)
                val c3 = assertNotNull(KotlinColouring.usageCounts(mainFile, v2, dir, mapOf(mainFile to v2, peerFile to peerEdited)))
                assertEquals(mapOf("helper" to 2, "shared" to 2, "entry" to 0), namesAndCounts(v2, c3))
            }
        } finally {
            KotlinColouring.forget(doc)
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun propertyAccessorsIncrementalMatchesFullAnalysis() {
        val initial = """
            package sample

            import kotlin.math.abs
            import kotlin.math.max

            class Counter(var raw: Int, val label: String) {
                val doubled: Int
                    get() {
                        val base = raw * 2
                        return base
                    }

                val tag: String
                    get() = label + ":" + raw

                var level: Int
                    get() {
                        if (raw < 0) return 0
                        return raw
                    }
                    set(v) {
                        if (v < 0) return
                        raw = v
                    }

                val inferred
                    get() = raw + 1

                var backed: Int = 0
                    set(v) {
                        field = v
                    }
            }

            val topSummary: String
                get() {
                    val c = Counter(3, "ok")
                    return c.tag
                }
        """.trimIndent()
        val name = "Counter.kt"

        KotlinAnalysis(stdlib).use { incAnalysis ->
            KotlinAnalysis(stdlib).use { fullAnalysis ->
                val hintHitsBefore = KotlinParameterHints.incrementalHintHits
                val markHitsBefore = KotlinColours.incrementalMarkHits
                val importHitsBefore = KotlinUnusedImports.incrementalImportHits
                val r0Inc = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, initial), emptyList(), incremental = true))
                val r0Full = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, initial), emptyList(), incremental = false))
                assertParity("initial", r0Inc, r0Full)

                // 1. Edit block-bodied getter (with type error, then fixed).
                val e1 = initial.replace("return base", "val extra = base + 1\n            return extra")
                val r1Inc = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, e1), emptyList(), incremental = true))
                val r1Full = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, e1), emptyList(), incremental = false))
                assertEquals(1, incAnalysis.incrementalHits, "block getter edit must hit incremental path")
                assertParity("blockGetter", r1Inc, r1Full)
                assertEquals(hintHitsBefore + 1, KotlinParameterHints.incrementalHintHits, "block getter edit must reuse outside hints incrementally")
                assertEquals(markHitsBefore + 1, KotlinColours.incrementalMarkHits, "block getter edit must reuse outside colour marks incrementally")

                // Consecutive edit in the same getter must reuse cached outside import uses too (and detect newly used import).
                val e1b = e1.replace("val extra = base + 1", "val extra = abs(base) + 2")
                val r1bInc = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, e1b), emptyList(), incremental = true))
                val r1bFull = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, e1b), emptyList(), incremental = false))
                assertEquals(2, incAnalysis.incrementalHits, "second edit in same getter must hit incremental path")
                assertParity("blockGetter2", r1bInc, r1bFull)
                assertEquals(importHitsBefore + 1, KotlinUnusedImports.incrementalImportHits, "consecutive edit in same body must reuse outside import uses")

                // 2. Edit expression-bodied getter.
                val e2 = e1b.replace("label + \":\" + raw", "label + \"=\" + doubled")
                val r2Inc = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, e2), emptyList(), incremental = true))
                val r2Full = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, e2), emptyList(), incremental = false))
                assertEquals(3, incAnalysis.incrementalHits, "expression getter edit must hit incremental path")
                assertParity("exprGetter", r2Inc, r2Full)

                // 3. Edit getter of a var (setter must stay untouched), then edit setter (getter must stay untouched).
                val e3 = e2.replace("if (raw < 0) return 0", "if (raw <= 0) return 1")
                val r3Inc = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, e3), emptyList(), incremental = true))
                val r3Full = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, e3), emptyList(), incremental = false))
                assertEquals(4, incAnalysis.incrementalHits, "var getter edit must hit incremental path")
                assertParity("varGetter", r3Inc, r3Full)

                val e4 = e3.replace("raw = v", "val clamped = v + 1\n            raw = clamped")
                val r4Inc = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, e4), emptyList(), incremental = true))
                val r4Full = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, e4), emptyList(), incremental = false))
                assertEquals(5, incAnalysis.incrementalHits, "var setter edit must hit incremental path")
                assertParity("varSetter", r4Inc, r4Full)

                // 4. Edit top-level custom getter + introduce a type mismatch diagnostic.
                val e5 = e4.replace("return c.tag", "val n: Int = c.tag\n        return c.tag + n")
                val r5Inc = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, e5), emptyList(), incremental = true))
                val r5Full = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, e5), emptyList(), incremental = false))
                assertEquals(6, incAnalysis.incrementalHits, "top-level getter edit must hit incremental path")
                assertParity("topGetterError", r5Inc, r5Full)

                // 5. Incremental passing completion inside a getter body.
                val compText = e4.replace("return c.tag", "return c.${KotlinCompletions.PLACEHOLDER}")
                val compAt = compText.indexOf(KotlinCompletions.PLACEHOLDER)
                val cInc = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, compText), emptyList(), checks = false, passing = true, at = compAt, incremental = true))
                val cFull = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, compText), emptyList(), checks = false, passing = true, at = compAt, incremental = false))
                assertEquals(1, incAnalysis.incrementalPassingHits, "completion inside getter must hit passing fast path")
                assertEquals(
                    KotlinCompletions.at(cFull, compAt, "ta").map { "${it.text}|${it.kind}" },
                    KotlinCompletions.at(cInc, compAt, "ta").map { "${it.text}|${it.kind}" },
                )

                // 6. Inferred-type getter and `field`-using setter must fall back cleanly to full analysis.
                val e6 = e4.replace("raw + 1", "raw + 2")
                val r6Inc = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, e6), emptyList(), incremental = true))
                val r6Full = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, e6), emptyList(), incremental = false))
                assertEquals(6, incAnalysis.incrementalHits, "inferred getter must fall back to full analysis")
                assertParity("inferredFallback", r6Inc, r6Full)

                val e7 = e6.replace("field = v", "field = v + 1")
                val r7Inc = assertNotNull(incAnalysis.analyse(KotlinAnalysis.Source(name, e7), emptyList(), incremental = true))
                val r7Full = assertNotNull(fullAnalysis.analyse(KotlinAnalysis.Source(name, e7), emptyList(), incremental = false))
                assertEquals(6, incAnalysis.incrementalHits, "backing-field setter must fall back to full analysis")
                assertParity("fieldFallback", r7Inc, r7Full)
            }
        }
    }

    @Test
    fun analyseMentionsOnlyParsesMatchingPeerFilesWholeAndKeepsIncrementalWarm() {
        val targetText = """
            package sample

            fun helper(n: Int): Int {
                return n + 1
            }
        """.trimIndent()
        val callerText = """
            package sample

            fun useHelper(): Int {
                return helper(10) + helper(20)
            }
        """.trimIndent()
        val unrelatedText = """
            package sample

            fun untouched(a: Int): Int {
                val doubled = a * 2
                return doubled + 3
            }
        """.trimIndent()

        KotlinAnalysis(stdlib).use { analysis ->
            val target = KotlinAnalysis.Source("Target.kt", targetText)
            val caller = KotlinAnalysis.Source("Caller.kt", callerText)
            val unrelated = KotlinAnalysis.Source("Unrelated.kt", unrelatedText)
            val peers = listOf(caller, unrelated)
            val initial = assertNotNull(analysis.analyse(target, peers, incremental = true))
            val mentions = assertNotNull(KotlinUsages.countedMentions(initial.file))
            val sources = listOf(target, caller, unrelated)
            val module = analysis.analyseMentions(sources, mentions, within = { it > 0 })
            val counts = KotlinUsages.counts(module, 0) { it > 0 }
            assertEquals(listOf(2), counts.map { it.count }, "caller usages must be counted accurately")
            val othersByName = module[0]!!.others.associateBy { it.name }
            assertEquals(null, othersByName["Caller.kt"]?.getUserData(KotlinAnalysis.FULL_SOURCE_TEXT), "matched peer must be parsed whole")
            assertNotNull(othersByName["Unrelated.kt"]?.getUserData(KotlinAnalysis.FULL_SOURCE_TEXT), "unmatched peer must stay blanked")

            // Follow-up in-block edit in Target.kt must still hit incremental analysis.
            val edited = KotlinAnalysis.Source("Target.kt", targetText.replace("return n + 1", "return n + 2"))
            assertNotNull(analysis.analyse(edited, peers, incremental = true))
            assertEquals(1, analysis.incrementalHits, "in-block edit after selective analyseMentions must still hit incremental path")
        }
    }
}
