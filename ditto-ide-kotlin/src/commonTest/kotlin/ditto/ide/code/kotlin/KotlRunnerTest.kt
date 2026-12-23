package ditto.ide.code.kotlin

import ditto.ide.RunStop
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.modules.KotlinModule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KotlRunnerTest {
    private fun run(vararg blocks: String) = KotlRunner.run(blocks.toList(), RunStop())

    @Test
    fun kotlRunsWhereAFenceNamesItAndKotlinDoesNot() {
        assertSame(KotlRunner, KotlinModule.runner(KotlinLanguage, "kotl"))
        assertNull(KotlinModule.runner(KotlinLanguage, "kotlin"))
        assertTrue(KotlRunner.contained)
    }

    @Test
    fun eachBlockGetsWhatItPrintedAndGaveAndUsesTheBlocksAbove() {
        val runs = run(
            "val names = listOf(\"a\", \"b\")\nprintln(names.size)",
            "fun shout(text: String) = text.uppercase() + \"!\"\nprintln(\"second\")\nshout(names[1])",
            "val quiet = 1",
        )
        assertEquals(listOf("2\n", "second\n", ""), runs.map { it.output })
        assertEquals(listOf(null, "B!", null), runs.map { it.value })
        assertTrue(runs.all { it.ran && it.error == null })
    }

    @Test
    fun aBlockThatFailsWhileRunningEndsTheRunAtItsLine() {
        val runs = run("println(\"one\")", "val list = listOf(1)\nprintln(\"before\")\nlist[5]\nprintln(\"after\")", "println(\"three\")")
        assertEquals("one\n", runs[0].output)
        assertEquals("before\n", runs[1].output)
        val error = assertNotNull(runs[1].error)
        assertEquals(3, error.line)
        assertTrue(error.message.isNotBlank())
        assertFalse(runs[2].ran)
    }

    @Test
    fun aBlockThatDoesNotCheckFailsAloneAndThoseAboveItRun() {
        val runs = run("println(\"one\")", "val x = 1\nval y = nothingNamedThis + 1", "println(\"three\")")
        assertEquals("one\n", runs[0].output)
        assertTrue(runs[0].ran)
        val error = assertNotNull(runs[1].error)
        assertEquals(2, error.line)
        assertFalse("notebook.kotl" in error.message, error.message)
        assertFalse(runs[2].ran)
    }

    @Test
    fun aRunStoppedEndsWithItsBlockSayingSo() {
        val stop = RunStop()
        stop.stop()
        val runs = KotlRunner.run(listOf("var i = 0\nwhile (true) { i++ }"), stop)
        assertEquals("Stopped", runs[0].error?.message)
    }

    @Test
    fun aBlockWithoutALastNewlineKeepsTheNextOnItsOwnLines() {
        val runs = run("val a = 1", "val b = a + 1\nval c = nothingNamedThis")
        assertEquals(2, runs[1].error?.line)
    }
}
