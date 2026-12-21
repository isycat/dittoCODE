package ditto.ide.code.kotlin

import ditto.ide.AsyncDiagnostics
import ditto.ide.CodeIntelligence
import ditto.ide.code.Place
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.measureTime

class K2DiagnosticsTest {
    @Test
    fun cacheUsesEveryOpenBufferAndOnlySuccessfulChecks() = runBlocking {
        var runs = 0
        val checks = K2Diagnostics {
            if (++runs == 1) error("compiler stopped")
            emptyList()
        }
        val files = mutableListOf(K2Source("A.kt", "val x = y"), K2Source("B.kt", "val y = 1"))
        assertFailsWith<IllegalStateException> { checks.check(files) }
        checks.check(files)
        checks.check(files.toList())
        files[1] = files[1].copy(text = "val y = true")
        checks.check(files)
        assertEquals(3, runs)
    }

    @Test
    fun rangesAreUtf16AndToolFailuresAreNotCleanFiles() = runBlocking {
        val text = "// 🌳\r\nval x = missing"
        val files = listOf(K2Source("A.kt", text))
        val log = "Buffer0.kt:2:9: error: [UNRESOLVED_REFERENCE] Unresolved reference.\r\nval x = missing\r\n        ^^^^^^^"
        val found = parseK2Diagnostics(1, log, files)
        assertEquals(text.indexOf("missing"), found.single().start)
        assertEquals(text.length, found.single().end)
        val editor = K2Diagnostics { found }.forEditor("A.kt", object : CodeIntelligence {}) as AsyncDiagnostics
        val mark = editor.diagnostics(text).single()
        assertEquals(Place(1, 8), mark.start)
        assertEquals(Place(1, 15), mark.end)
        assertFailsWith<IllegalStateException> { parseK2Diagnostics(2, log, files) }
        Unit
    }

    @Test
    fun nativeImageChecksCrossFileEditsWhenInstalled() = runBlocking {
        val k2 = standaloneK2() ?: run {
            check(ditto.ide.Disk.environment("DITTO_K2_HOME") == null) { "Incomplete K2 test configuration" }
            return@runBlocking
        }
        val use = K2Source("Use.kt", "package p\nval x: Int = twice(2)")
        val api = K2Source("Api.kt", "package p\nfun twice(x: Int) = x * 2")
        val sources = listOf(api, use)
        val first = measureTime { assertTrue(k2.check(sources).isEmpty()) }
        val repeat = measureTime { assertTrue(k2.check(sources).isEmpty()) }
        val changed = measureTime {
            val result = k2.check(listOf(api, use.copy(text = use.text.replace("2", "missing"))))
            val d = result.single { it.name == "UNRESOLVED_REFERENCE" }
            assertEquals(1, d.file)
            assertEquals(use.text.indexOf('2'), d.start)
            assertEquals(7, d.end - d.start)
        }
        println("K2 native first $first, unchanged $repeat, edit $changed")
    }
}
