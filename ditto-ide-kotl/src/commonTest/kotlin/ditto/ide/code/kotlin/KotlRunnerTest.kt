package ditto.ide.code.kotlin

import ditto.ide.BlockValue
import ditto.ide.LanguageModule
import ditto.ide.RunStop
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.kotl.KotlModule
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
        LanguageModule.install(listOf(KotlinModule, KotlModule))
        assertNull(KotlinModule.runner(KotlinLanguage, "kotl"))
        assertSame(KotlRunner, KotlModule.runner(KotlinLanguage, "kotl"))
        assertSame(KotlRunner, LanguageModule.runnerFor(KotlinLanguage, "kotl"))
        assertNull(KotlModule.runner(KotlinLanguage, "kotlin"))
        assertNull(LanguageModule.runnerFor(KotlinLanguage, "kotlin"))
        assertTrue(KotlModule.serves(KotlinLanguage))
        assertTrue(KotlModule.languages.isEmpty(), "KotlModule augments KotlinLanguage without duplicating it")
        assertTrue(KotlModule.allSettings.isEmpty(), "KotlModule adds no spurious Preferences page")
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
        assertEquals(listOf(null, "B!", null), runs.map { (it.value as? BlockValue.Text)?.text })
        assertTrue(runs.all { it.ran && it.error == null })
    }

    @Test
    fun aListIsATableOfItsElementTypesProperties() {
        fun table(code: String) = run(code).single().also { assertNull(it.error?.message, code) }.value.let { it as? BlockValue.Table }?.let { listOf(it.columns) + it.rows }
        val city = "data class City(val name: String, val people: Int?, private val secret: Int = 1) { val big: Boolean get() = (people ?: 0) > 500000 }\n"
        assertEquals(
            listOf(listOf("name", "people", "big"), listOf("Oslo", "717710", "true"), listOf("Bergen", "", "false")),
            table(city + "listOf(City(\"Oslo\", 717710), City(\"Bergen\", null))"),
        )
        assertEquals(listOf(listOf("name", "people", "big")), table(city + "listOf<City>()"), "empty, it has its columns")
        // Only what the list's type has, not what a subclass adds; a subclass's own list has both.
        val animals = "open class Animal(val name: String)\nclass Dog(name: String, val barks: Boolean) : Animal(name)\nclass Cat(name: String) : Animal(name)\n"
        assertEquals(listOf(listOf("name"), listOf("Rex"), listOf("Tom")), table(animals + "val all: List<Animal> = listOf(Dog(\"Rex\", true), Cat(\"Tom\"))\nall"))
        assertEquals(listOf(listOf("name"), listOf("Rex"), listOf("Tom")), table(animals + "listOf(Dog(\"Rex\", true), Cat(\"Tom\"))"))
        assertEquals(listOf(listOf("barks", "name"), listOf("true", "Rex")), table(animals + "listOf(Dog(\"Rex\", true))"))
        assertEquals(listOf(listOf("name"), listOf("Rex")), table("interface Named { val name: String }\nclass Dog(override val name: String, val age: Int) : Named\nval all = listOf<Named>(Dog(\"Rex\", 3))\nall"))
        assertEquals(listOf(listOf("Key", "Value"), listOf("a", "1"), listOf("b", "2")), table("mapOf(\"a\" to 1, \"b\" to 2)"))
        assertEquals(listOf(listOf("first", "second"), listOf("a", "1")), table("listOf(\"a\" to 1)"))
        for (none in listOf("listOf(1, 2)", "listOf(\"a\")", "\"text\"", "42", "listOf<Int>()", "listOf(1, \"a\")", city + "City(\"Oslo\", 1)")) assertNull(table(none), none)
    }

    @Test
    fun markdownIsAValueOfBlocksAloneWhichTheirChecksKnow() {
        val runs = run("val name = \"Oslo\"\nmarkdown(\"**\" + name + \"**\")", "markdown(\"unseen\")\n2")
        assertEquals(listOf(null, null), runs.map { it.error?.message })
        assertEquals("**Oslo**", (runs[0].value as? BlockValue.Markdown)?.text)
        assertEquals("2", (runs[1].value as? BlockValue.Text)?.text)
        assertTrue(KotlRunner.intelligence(null)!!.diagnose("markdown(\"a\")\n").isEmpty())
        assertTrue(KotlRunner.intelligence(null)!!.complete("mark", 0, 4).any { it.text == "markdown" })
        assertEquals(1, KotlModule.intelligence.diagnose("markdown(\"a\")\n").size, "kotl itself has none")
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

    /** Past the bounds kotl's sandbox has of its own: a million steps, 64 KB printed, 16 MB held. */
    @Test
    fun aLongRunIsBoundedByItsTimeAndMemoryAlone() {
        val long = run("var i = 0\nwhile (i < 1100000) { i++ }\ni").single()
        assertNull(long.error?.message)
        assertEquals("1100000", (long.value as? BlockValue.Text)?.text)
        val much = run("for (i in 1..2000) println(\"" + "x".repeat(99) + "\")").single()
        assertNull(much.error?.message)
        assertEquals(200_000, much.output.length)
        assertEquals("Stopped: it printed more than 1 MB", run("while (true) println(\"" + "x".repeat(999) + "\")").single().error?.message)
    }

    @Test
    fun aBlockWithoutALastNewlineKeepsTheNextOnItsOwnLines() {
        val runs = run("val a = 1", "val b = a + 1\nval c = nothingNamedThis")
        assertEquals(2, runs[1].error?.line)
    }

    @Test
    fun theVariablesAreWhatTheProgramHeldAsItEnded() {
        fun held(vararg blocks: String) = KotlRunner.run(blocks.toList(), RunStop()).also { runs -> assertTrue(runs.count { it.variables.isNotEmpty() } <= 1) }
            .flatMap { it.variables }.map { "${it.name}: ${it.type} = ${it.value}" }
        assertEquals(
            listOf("a: Int = 3", "name: String = \"two\\nlines\"", "all: List<Int> = [1, 2]", "none: String? = null", "x: Int = 1", "y: String = \"b\""),
            held("var a = 1\nval name = \"two\\nlines\"\nval all = listOf(1, 2)\nval none: String? = null", "a = 3\nval (x, y) = Pair(1, \"b\")\nval got: Int get() = 5\nfun f() = 1"),
        )
        // Those there were where it failed.
        assertEquals(listOf("a: Int = 1"), held("val a = 1\nval b = a / 0\nval c = 2"))
        assertEquals(emptyList(), held("println(1)"))
        val long = held("val all = (1..1000).toList()\nval text = \"a\".repeat(5000)")
        assertTrue(long[0].endsWith("19, 20, …]"), long[0])
        assertTrue(long[1].length < 250, long[1])
        // What it takes to show one is no output.
        val loud = KotlRunner.run(listOf("class Loud {\n    override fun toString(): String {\n        println(\"heard\")\n        return \"loud\"\n    }\n}\nval it2 = Loud()"), RunStop()).single()
        assertEquals("", loud.output)
        assertEquals("loud", loud.variables.single().value)
    }
}
