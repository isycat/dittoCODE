package ditto.ide.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.kotlin.abi.tools.AbiFilters
import org.jetbrains.kotlin.abi.tools.AbiTools

/**
 * A plugin built once runs in every later dittoCODE of the same plugin API (docs/plugins.md): what the oldest host it may be
 * built for offers (`plugin-api-oldest` in the catalog) is all still there in the host dittoCODE is built on.
 */
class PluginApiTest {
    @Test
    fun aNewerHostStillHasEverythingAPluginMayCall() {
        val oldest = api("ditto.plugin.api.oldest")
        val current = api("ditto.plugin.api.current")
        assertTrue(oldest.size > 500, "the plugin API was not found: ${oldest.size} classes")
        assertEquals(emptyList(), broken(oldest, current), "The host's new version breaks plugins built for older ones. Ask its owners to keep what went, hidden, before dittoCODE takes it")
    }

    @Test
    fun aMemberThatWentAndOneAPluginWouldHaveToAddAreBreaks() {
        val oldest = mapOf("A" to Declared(setOf("B"), setOf("public fun one ()V", "public fun two ()V")), "Gone" to Declared(emptySet(), emptySet()))
        val current = mapOf("A" to Declared(emptySet(), setOf("public fun one ()V", "public abstract fun three ()V", "public fun four ()V")))
        assertEquals(listOf("A is no longer a B", "A lacks public fun two ()V", "A asks for public abstract fun three ()V", "Gone is gone"), broken(oldest, current))
    }

    /** A class as compiled code knows it: what it extends and implements, and its public members. */
    private class Declared(val supertypes: Set<String>, val members: Set<String>)

    private fun broken(oldest: Map<String, Declared>, current: Map<String, Declared>) = oldest.flatMap { (name, was) ->
        val now = current[name] ?: return@flatMap listOf("$name is gone")
        (was.supertypes - now.supertypes).map { "$name is no longer a $it" } +
            (was.members - now.members).map { "$name lacks $it" } +
            (now.members - was.members).filter { " abstract " in it }.map { "$name asks for $it" }
    }

    /** The public classes of the plugin API's jars in the class path that the file named by [property] lists, by name. */
    private fun api(property: String): Map<String, Declared> {
        val jars = File(System.getProperty(property)).readLines().map(::File).filter { jar -> MODULES.any { Regex("$it(-jvm)?-\\d.*\\.jar").matches(jar.name) } }
        assertEquals(MODULES.size, jars.size, "one jar of each module: $jars")
        val dump = StringBuilder().also { AbiTools.getInstance().printJvmDump(it, jars, AbiFilters.EMPTY) }
        return dump.split("\n}").mapNotNull { text ->
            val lines = text.trim().lines()
            val (name, supertypes) = Regex("""class (\S+)(?: : (.*))? \{""").find(lines.first())?.destructured ?: return@mapNotNull null
            // What a module's own code alone calls, public only in its bytecode.
            if ("ComposableSingletons$" in name) return@mapNotNull null
            name to Declared(supertypes.split(", ").filterTo(mutableSetOf()) { it.isNotEmpty() }, lines.drop(1).mapTo(mutableSetOf()) { it.trim().replace(LOOSER, "") })
        }.toMap()
    }

    private companion object {
        val MODULES = listOf("editor-module-api", "editor-module-api-ui", "toolkit-model", "toolkit-files", "toolkit-text", "toolkit-widgets", "toolkit-app-shell", "compose-lib-ditto")

        /** What may change with no compiled call noticing: an overload hidden from new code, a class opened or closed to it. */
        val LOOSER = Regex("""\b(synthetic|bridge|final|open) """)
    }
}
