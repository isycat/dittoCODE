package ditto.ide.schema

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every required test of the JSON Schema Test Suite (validation/tests, in json-schema-test-suite/), for each release
 * its `compatibility` names: draft-04, -06, -07, 2019-09 and 2020-12. `format` is an annotation, so tests tagged
 * `format-assertion` are left out.
 */
class JsonSchemaConformanceTest {
    private val dir = Path.of(JsonSchemaConformanceTest::class.java.getResource("/json-schema-test-suite/README.txt")!!.toURI()).parent

    /** The suite's compatibility rule (validation/README.md, "Compatibility matching"). */
    private fun compatible(compatibility: String?, release: Int): Boolean {
        if (compatibility == null) return true
        var valid = true
        for (constraint in compatibility.split(',')) {
            val (operator, version) = when {
                constraint.startsWith("<=") -> "<=" to constraint.drop(2).toInt()
                constraint.startsWith("=") -> "=" to constraint.drop(1).toInt()
                else -> "" to constraint.toInt()
            }
            valid = when (operator) { "<=" -> release <= version; "=" -> release == version; else -> release >= version }
            if (release <= version) break
        }
        return valid
    }

    /** The failures of [dialect]'s tests, and how many ran. */
    private fun failures(dialect: Dialect): Pair<List<String>, Int> {
        val failed = ArrayList<String>()
        var ran = 0
        Files.list(dir).use { files -> files.filter { it.name.endsWith(".json") }.sorted().toList() }.forEach { file ->
            val cases = SchemaRegistry.parse(file.readText()).jsonObject["tests"]!!.jsonArray
            for (case in cases.map { it.jsonObject }) {
                if (!compatible(case["compatibility"]?.jsonPrimitive?.content, dialect.release)) continue
                if ((case["tags"] as? JsonArray)?.any { it.jsonPrimitive.content == "format-assertion" } == true) continue
                val external = (case["externalSchemas"] as? JsonObject).orEmpty()
                for (test in case["tests"]!!.jsonArray.map { it.jsonObject }) {
                    ran++
                    val registry = SchemaRegistry(dialect) { uri -> external[uri.toString()] ?: external["$uri#"] ?: SchemaRegistry.metaSchema(uri) }
                    val root = URI("https://test.json-schema.org/${file.name.removeSuffix(".json")}/schema.json")
                    val name = "${dialect.release} ${file.name}: ${case["description"]!!.jsonPrimitive.content} / ${test["description"]!!.jsonPrimitive.content}"
                    val valid = runCatching {
                        registry.add(root, case["schema"]!!)
                        registry.validate(test["data"]!!, root).isEmpty()
                    }.getOrElse { failure -> failed += "$name: threw $failure"; continue }
                    if (valid != (test["valid"] as JsonPrimitive).content.toBoolean()) failed += "$name: ${if (valid) "valid" else "invalid"}"
                }
            }
        }
        return failed to ran
    }

    /** Every test of [dialect] passes, and as many ran as the vendored suite holds for it: none left out unseen. */
    private fun conforms(dialect: Dialect, tests: Int) {
        val (failed, ran) = failures(dialect)
        assertEquals(emptyList(), failed)
        assertEquals(tests, ran, "tests run for ${dialect.name}")
    }

    @Test fun draft4() = conforms(Dialect.DRAFT4, 672)
    @Test fun draft6() = conforms(Dialect.DRAFT6, 878)
    @Test fun draft7() = conforms(Dialect.DRAFT7, 972)
    @Test fun draft2019() = conforms(Dialect.DRAFT2019, 1292)
    @Test fun draft2020() = conforms(Dialect.DRAFT2020, 1319)
}
