package ditto.ide.schema

import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the JSON Schema Test Suite's required tests leave out: loops, deep documents, ECMA-262 patterns, bad schemas. */
class JsonSchemaTest {
    private val root = URI("https://example.com/schema.json")

    private fun errors(schema: String, instance: String, dialect: Dialect = Dialect.DRAFT2020): List<SchemaError> {
        val registry = SchemaRegistry(dialect)
        registry.add(root, SchemaRegistry.parse(schema))
        return registry.validate(SchemaRegistry.parse(instance), root)
    }

    @Test fun deepTreeIsValid() {
        val schema = """{"type":"object","properties":{"child":{"${'$'}ref":"#"}}}"""
        val deep = "{\"child\":".repeat(120) + "{}" + "}".repeat(120)
        assertEquals(emptyList(), errors(schema, deep))
    }

    @Test fun referenceLoopEndsAtOnce() {
        val found = errors("""{"anyOf":[{"${'$'}ref":"#"},{"${'$'}ref":"#"}]}""", "1")
        assertEquals(listOf("The schema refers to itself without end."), found.map { it.message }.distinct())
    }

    @Test fun patternsReadAsEcma262() {
        fun matches(pattern: String, text: String) = Patterns.find(pattern, text)
        assertEquals(Found.YES, matches("^\\s$", " "))
        assertEquals(Found.YES, matches("^[\\s]$", "﻿"))
        assertEquals(Found.NO, matches("^abc$", "abc\n"))
        assertEquals(Found.NO, matches("^.$", " "))
        assertEquals(Found.YES, matches("^\\p{Lowercase_Letter}+$", "éa"))
        assertEquals(Found.YES, matches("^\\p{Script=Greek}$", "λ"))
        assertEquals(Found.YES, matches("^\\p{gc=Lu}$", "Ä"))
        assertEquals(Found.YES, matches("^\\p{digit}$", "٣"))
        assertEquals(Found.YES, matches("^[[a]$", "["))
        assertEquals(Found.YES, matches("^[a&&b]+$", "&&"))
        assertEquals(Found.YES, matches("^\\u{1F600}$", "😀"))
        assertEquals(Found.NO, matches("[]", "a"))
        assertEquals(Found.YES, matches("^[^]$", "\n"))
        assertEquals(Found.UNREADABLE, matches("(", ""))
        assertEquals(Found.UNREADABLE, matches("\\p{NoSuchCategory=x}", ""))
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
        assertEquals(emptyList(), registry.validate(SchemaRegistry.parse("1"), URI("$root#a")))
    }
}
