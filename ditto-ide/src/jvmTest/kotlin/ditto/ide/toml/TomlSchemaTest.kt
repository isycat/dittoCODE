package ditto.ide.toml

import toolkit.files.filePath
import ditto.ide.schema.SchemaSource
import ditto.ide.schema.SchemaUri
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TOML checked against its JSON Schema as Taplo checks it: the schema found by `#:schema`, `$schema` or SchemaStore's
 * catalog (vendored, schemastore/), each error marked on its key or value. No test reaches the web.
 */
class TomlSchemaTest {
    private fun resource(name: String) = TomlSchemaTest::class.java.getResource("/schemastore/$name")!!.readText()

    /** SchemaStore as the tests serve it: the catalog's TOML entries and the Cargo manifest's schema; every other URL missing. */
    private val web = mutableMapOf(
        SchemaSource.CATALOG to resource("catalog-toml.json"),
        SchemaUri("https://www.schemastore.org/cargo.json") to resource("cargo.json"),
    )
    private val asked = ArrayList<SchemaUri>()
    private fun schemas(cache: Path? = null) = TomlSchemas(SchemaSource(cache?.filePath) { uri -> asked += uri; web[uri] })

    private fun marks(text: String, file: Path?, schemas: TomlSchemas = schemas()): List<Pair<String, String>> =
        TomlSyntax.read(text).let { syntax ->
            val tables = TomlTables.of(syntax)
            TomlChecks.problems(syntax, tables, schema = schemas.problems(syntax, tables, file?.filePath))
        }.map { text.substring(it.start, it.end) to it.message }

    @Test fun ownCargoManifestHasNoProblems() {
        val manifest = Path.of(System.getProperty("user.dir")).resolve("../ditto-ide-native/src/native/Cargo.toml").normalize()
        assertEquals(emptyList(), marks(Files.readString(manifest), manifest))
        assertTrue(SchemaUri("https://www.schemastore.org/cargo.json") in asked)
    }

    @Test fun brokenCargoManifestIsMarked() {
        val text = "[package]\nname = 5\nedition = \"2077\"\nversion = \"0.1.0\"\n"
        val found = marks(text, Path.of("/work/crate/Cargo.toml"))
        assertEquals(listOf("5", "\"2077\""), found.map { it.first })
        assertTrue(found[0].second.startsWith("Incorrect type."), found[0].second)
    }

    @Test fun otherNamesHaveNoSchema() {
        assertEquals(emptyList(), marks("[package]\nname = 5\n", Path.of("/work/crate/Other.toml")))
    }

    @Test fun directiveAndFieldName() {
        val dir = createTempDirectory("toml-schema")
        dir.resolve("strict.json").writeText("""{"type":"object","properties":{"a":{"type":"integer"},"${'$'}schema":{}},"additionalProperties":false}""")
        val file = dir.resolve("x.toml")
        assertEquals(listOf("\"x\"", "b"), marks("#:schema ./strict.json\na = \"x\"\nb = 1\n", file).map { it.first })
        assertEquals(listOf("\"x\""), marks("\"\$schema\" = \"strict.json\"\na = \"x\"\n", file).map { it.first })
        // A directive after the first key is a plain comment.
        assertEquals(emptyList(), marks("a = \"x\"\n#:schema ./strict.json\n", file))
    }

    @Test fun keptCopyUsedOffline() {
        val cache = createTempDirectory("toml-schema-cache")
        marks("[package]\nname = 5\n", Path.of("/w/Cargo.toml"), schemas(cache))
        web.clear()
        // Made stale: the web is asked again, gives nothing, and the kept copy holds.
        Files.list(cache).use { kept -> kept.forEach { Files.setLastModifiedTime(it, java.nio.file.attribute.FileTime.fromMillis(0)) } }
        assertEquals(listOf("5"), marks("[package]\nname = 5\n", Path.of("/w/Cargo.toml"), schemas(cache)).map { it.first })
    }

    /** Offers at `|` in [text] from a Cargo manifest's schema, read first as the problems pass reads it. */
    private fun offers(text: String, schemas: TomlSchemas = schemas()): Pair<List<String>, String>? {
        val at = text.indexOf('|')
        val plain = text.removeRange(at, at + 1)
        val file = Path.of("/w/Cargo.toml")
        marks("", file, schemas)
        return schemas.offers(plain, at, file?.filePath)?.let { found -> found.offers.map { it.label } to plain.substring(found.from, at) }
    }

    @Test fun completesKeysValuesAndTables() {
        val keys = offers("[package]\nversion = \"1\"\nna|")!!
        assertTrue("name" in keys.first && "version" !in keys.first, keys.first.toString())
        assertEquals("na", keys.second)
        assertTrue(offers("[|")!!.first.containsAll(listOf("package", "dependencies", "workspace")))
        val editions = offers("[package]\nedition = \"20|")!!
        assertTrue("\"2021\"" in editions.first, editions.first.toString())
        assertEquals("\"20", editions.second)
        assertTrue("true" in offers("[package]\npublish = |")!!.first)
        assertTrue("version" in offers("[dependencies]\nserde = { features = [], ver|")!!.first)
    }

    @Test fun completionNeverReachesTheWeb() {
        val schemas = schemas()
        assertEquals(null, schemas.offers("[package]\nna", 12, Path.of("/w/Cargo.toml").filePath))
        assertEquals(emptyList(), asked)
    }

    @Test fun hoverGivesTheSchemasText() {
        val schemas = schemas()
        val file = Path.of("/w/Cargo.toml")
        val text = "[package]\nedition = \"2021\"\n"
        marks(text, file, schemas)
        val hover = schemas.hover(text, text.indexOf("edition") + 2, file.filePath)!!
        assertTrue(hover.startsWith("Edition\n\nThe edition key affects which edition your package is compiled with. Cargo will always generate packages via cargo new with"), hover)
        assertEquals(null, schemas.hover(text, text.indexOf("2021"), file.filePath))
    }

    @Test fun offlineAsksOnce() {
        web.clear()
        val schemas = schemas()
        repeat(3) { assertEquals(emptyList(), marks("[package]\nname = 5\n", Path.of("/w/Cargo.toml"), schemas)) }
        assertEquals(listOf(SchemaSource.CATALOG), asked)
    }

    @Test fun localSchemaReadAgainWhenChanged() {
        val dir = createTempDirectory("toml-schema-local")
        val schema = dir.resolve("s.json")
        schema.writeText("""{"properties":{"a":{"type":"integer"}}}""")
        val file = dir.resolve("x.toml")
        val schemas = schemas()
        assertEquals(listOf("\"x\""), marks("#:schema ./s.json\na = \"x\"\n", file, schemas).map { it.first })
        schema.writeText("""{"properties":{"a":{"type":"string"}}}""")
        Files.setLastModifiedTime(schema, java.nio.file.attribute.FileTime.fromMillis(Files.getLastModifiedTime(schema).toMillis() + 2000))
        // Made again as SchemaSource.FRESH passes in the editor; here a new set over the same source's reads.
        assertEquals(emptyList(), marks("#:schema ./s.json\na = \"x\"\n", file, TomlSchemas(schemas.source)))
    }

    @Test fun taploConfigurationNamesTheSchema() {
        val dir = createTempDirectory("toml-schema-config")
        dir.resolve("strict.json").writeText("""{"properties":{"a":{"type":"integer"}}}""")
        dir.resolve("loose.json").writeText("""{"properties":{"a":{"type":"string"}}}""")
        Files.createDirectories(dir.resolve("sub"))
        dir.resolve("taplo.toml").writeText(
            "[schema]\npath = \"strict.json\"\n\n" +
                "[[rule]]\ninclude = [\"sub/**\"]\nschema = { path = \"loose.json\" }\n\n" +
                "[[rule]]\ninclude = [\"**/keyed.toml\"]\nkeys = [\"x\"]\nschema = { path = \"loose.json\" }\n\n" +
                "[[rule]]\ninclude = [\"**/off.toml\"]\nschema = { enabled = false }\n",
        )
        val text = "a = \"x\"\n"
        // The top-level schema; a rule's for the files it includes; none from a rule with keys; none where one turns it off.
        assertEquals(listOf("\"x\""), marks(text, dir.resolve("top.toml")).map { it.first })
        assertEquals(emptyList(), marks(text, dir.resolve("sub/deep/a.toml")))
        assertEquals(listOf("\"x\""), marks(text, dir.resolve("keyed.toml")).map { it.first })
        assertEquals(emptyList(), marks(text, dir.resolve("off.toml")))
        // The file's own directive comes first.
        assertEquals(emptyList(), marks("#:schema ./loose.json\n$text", dir.resolve("top.toml")))
    }
}
