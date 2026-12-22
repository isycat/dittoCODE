package ditto.ide.code.languages

import ditto.ide.toml.TomlChecks
import ditto.ide.toml.TomlFolding
import ditto.ide.toml.TomlSchema
import ditto.ide.toml.TomlSyntax
import ditto.ide.toml.TomlTables
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** TOML nested [depth] levels in each way it nests is read by all that reads it as it opens, and says where it nests too deep; what follows it is read. */
internal fun checkDeepToml(depth: Int) {
    val r = { s: String -> s.repeat(depth) }
    for (nested in listOf(
        "a = " + r("[\n") + r("]\n"), "a = " + r("{a = ") + "1" + r("}"), "a = " + r("{a.a.a = ") + "1" + r("}"),
        "a" + r(".a") + " = 1", "a = { a" + r(".a") + " = 1 }", "[a" + r(".a") + "]",
    )) {
        val text = "$nested\n[after]\nb = [\n1,\n]\n"
        val name = text.take(12)
        assertTrue(TomlChecks.problems(text).any { "levels deep" in it.message }, name)
        assertTrue(TomlFolding.regions(text).any { it.end - it.start < 12 }, name)
        assertTrue(DataOutlines.toml(text).any { it.name == "after" }, name)
        TomlSchema.json(TomlTables.of(TomlSyntax.read(text)).root)
    }
    // Never closed: nothing after it is read.
    val unclosed = "a = " + r("[")
    assertTrue(TomlChecks.problems(unclosed).any { "levels deep" in it.message })
    assertEquals(emptyList(), TomlFolding.regions(unclosed))
    val most = "a = " + "[".repeat(TomlSyntax.MAX_NESTING) + "]".repeat(TomlSyntax.MAX_NESTING) + "\n"
    assertEquals(emptyList(), TomlChecks.problems(most).map { it.message })
}
