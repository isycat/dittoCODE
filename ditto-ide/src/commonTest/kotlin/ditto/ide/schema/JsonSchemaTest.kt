package ditto.ide.schema

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the JSON Schema Test Suite's required tests leave out: loops, deep documents, ECMA-262 patterns, bad schemas. */
class JsonSchemaTest {
    private val root = SchemaUri("https://example.com/schema.json")

    private fun errors(schema: String, instance: String, dialect: Dialect = Dialect.DRAFT2020): List<SchemaError> {
        val registry = SchemaRegistry(dialect)
        registry.add(root, SchemaRegistry.parse(schema))
        return registry.validate(SchemaRegistry.parse(instance), root)
    }

    private fun tree(levels: Int) = "{\"child\":".repeat(levels) + "{}" + "}".repeat(levels)

    @Test fun deepTreeIsValid() {
        val schema = """{"type":"object","properties":{"child":{"${'$'}ref":"#"}}}"""
        assertEquals(emptyList(), errors(schema, tree(120)))
    }

    @Test fun tooDeepATreeIsSaidToBe() {
        val schema = """{"type":"object","properties":{"child":{"${'$'}ref":"#"}}}"""
        assertEquals(listOf("The value is nested too deeply to be checked."), errors(schema, tree(200)).map { it.message })
    }

    @Test fun referenceLoopEndsAtOnce() {
        val found = errors("""{"anyOf":[{"${'$'}ref":"#"},{"${'$'}ref":"#"}]}""", "1")
        assertEquals(listOf("The schema refers to itself without end."), found.map { it.message }.distinct())
    }

    private class Case(val pattern: String, val text: String, val found: Found)

    @Test fun patternsReadAsEcma262() {
        val cases = listOf(
            Case("^\\s$", " ", Found.YES),
            Case("^[\\s]$", "﻿", Found.YES),
            Case("^abc$", "abc\n", Found.NO),
            Case("^.$", " ", Found.NO),
            Case("^\\p{Lowercase_Letter}+$", "éa", Found.YES),
            Case("^\\p{gc=Lu}$", "Ä", Found.YES),
            Case("^\\p{digit}$", "٣", Found.YES),
            Case("^[[a]$", "[", Found.YES),
            Case("^[a&&b]+$", "&&", Found.YES),
            Case("^\\u{1F600}$", "😀", Found.YES),
            Case("[]", "a", Found.NO),
            Case("^[^]$", "\n", Found.YES),
            Case("(", "", Found.UNREADABLE),
            Case("\\p{NoSuchCategory=x}", "", Found.UNREADABLE),
        )
        assertEquals(emptyList(), cases.map { it to Patterns.find(it.pattern, it.text) }.filter { (case, found) -> found != case.found }.map { (case, found) -> "${case.pattern} is $found" })
    }

    /** Unicode's scripts are read by a JVM's engine alone; elsewhere nothing is said of a pattern that names one. */
    @Test fun aScriptsPatternIsNeverAnError() {
        assertEquals(emptyList(), errors("""{"pattern":"^\\p{Script=Greek}$"}""", "\"λ\""))
        assertTrue(Patterns.find("^\\p{Script=Greek}$", "λ") in setOf(Found.YES, Found.UNKNOWN))
    }

    @Test fun endlessPatternStops() {
        assertEquals(Found.ENDLESS, Patterns.find("(.*a){20}", "a".repeat(19) + "b".repeat(60)))
        assertTrue(Patterns.find("^(a|b)*$", "ab".repeat(100_000)) != Found.NO)
    }

    @Test fun badPatternIsReported() {
        val found = errors("""{"pattern":"("}""", "\"x\"")
        assertEquals(listOf("pattern"), found.map { it.keyword })
    }

    @Test fun referenceThatIsNoUri() {
        assertEquals(emptyList(), errors("""{"${'$'}defs":{"a|b":{"type":"string"}},"${'$'}ref":"#/${'$'}defs/a|b"}""", "\"x\""))
        assertEquals(listOf("\$ref"), errors("""{"${'$'}ref":"http://[bad"}""", "1").map { it.keyword })
    }

    @Test fun schemaAddedAgainReplacesIt() {
        val registry = SchemaRegistry(Dialect.DRAFT2020)
        registry.add(root, SchemaRegistry.parse("""{"${'$'}anchor":"a","type":"string"}"""))
        registry.add(root, SchemaRegistry.parse("""{"${'$'}anchor":"a","type":"number"}"""))
        assertEquals(emptyList(), registry.validate(SchemaRegistry.parse("1"), root))
        assertEquals(emptyList(), registry.validate(SchemaRegistry.parse("1"), SchemaUri("$root#a")))
    }
}
