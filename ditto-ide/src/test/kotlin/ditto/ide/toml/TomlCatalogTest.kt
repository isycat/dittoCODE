package ditto.ide.toml

import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Gradle version catalogs read as Gradle reads them: their references, and the problems Gradle stops a build on. */
class TomlCatalogTest {
    private fun catalog(text: String) = TomlCatalog.read(TomlTables.of(TomlSyntax.read(text)))

    private fun problems(text: String) = TomlChecks.problems(text, catalog = true).map { text.substring(it.start, it.end) to it.message }

    private val sample = """
        [versions]
        kotlin = "2.3.0"
        compose-ui = { strictly = "[1.8, 2.0[", prefer = "1.9.0" }

        [libraries]
        coroutines = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-core", version.ref = "kotlin" }
        compose = { group = "org.jetbrains.compose", name = "ui", version = { ref = "compose_ui" } }
        plain = "com.example:plain:1.0"

        [bundles]
        ui = ["compose", "coroutines"]

        [plugins]
        kotlin-jvm = { id = "org.jetbrains.kotlin.jvm", version.ref = "kotlin" }
        shadow = "com.gradleup.shadow:9.0.0"
    """.trimIndent() + "\n"

    @Test
    fun aCatalogGradleReadsHasNoProblems() {
        assertEquals(emptyList(), problems(sample))
        // The repository's own, as Gradle reads it in every build.
        val own = Path.of(System.getProperty("user.dir")).resolveSibling("gradle/libs.versions.toml").readText()
        assertEquals(emptyList(), problems(own))
    }

    @Test
    fun whatGradleStopsOnIsMarkedWhereItIs() {
        val text = """
            [versions]
            kotlin = "2.3.0"

            [libraries]
            aa = { module = "g:a", version.ref = "kotlinn" }
            bb = "g:b"
            cc = { group = "g", version = "1" }
            bundles-x = "g:x:1"
            dd = { module = "g:d", vesion = "1" }

            [bundles]
            all = ["aa", "missing"]

            [plugin]
        """.trimIndent() + "\n"
        assertEquals(
            listOf(
                "\"kotlinn\"" to "No versions alias 'kotlinn' in this catalog: it has kotlin.",
                "\"g:b\"" to "'g:b' is no dependency notation: 'group:name:version', or without a version, { module = \"g:b\" }.",
                "cc" to "The library has no 'name': give 'module', or 'group' and 'name'.",
                "bundles-x" to "A library's alias cannot start with 'bundles', 'versions', 'plugins'.",
                "vesion" to "A library holds group, name, version, module: not 'vesion'.",
                "\"missing\"" to "No libraries alias 'missing' in this catalog: it has aa, bb, bundles.x, cc, dd.",
                "plugin" to "'plugin' is no part of a version catalog: it holds bundles, libraries, metadata, plugins, versions.",
            ),
            problems(text),
        )
    }

    @Test
    fun referencesResolveAsGradleNormalizesAliases() {
        val read = catalog(sample)
        val ref = sample.indexOf("\"compose_ui\"") + 3
        assertEquals("compose-ui", read.definitionAt(ref)!!.name)
        val usages = read.usages(TomlCatalog.Section.VERSIONS, "kotlin").map { sample.substring(it.start, it.end) }
        assertEquals(listOf("\"kotlin\"", "\"kotlin\""), usages)
        // From the version's own key too.
        assertEquals(TomlCatalog.Section.VERSIONS to "kotlin", read.aliasAt(sample.indexOf("kotlin =") + 2))
        assertEquals(TomlCatalog.Section.LIBRARIES to "coroutines", read.aliasAt(sample.indexOf("\"coroutines\"") + 2))
        assertNull(read.definitionAt(sample.indexOf("2.3.0")))
    }

    @Test
    fun completionOffersTheNamesThePlaceTakes() {
        fun offers(text: String) = TomlCatalog.offers(text.replace("|", ""), text.indexOf('|'))?.words
        assertEquals(listOf("kotlin", "compose-ui"), offers(sample.replace("version.ref = \"kotlin\" }\ncompose", "version.ref = \"|\" }\ncompose")))
        assertEquals(listOf("coroutines", "compose", "plain"), offers(sample.replace("ui = [\"compose\", \"coroutines\"]", "ui = [\"compose\", \"|")))
        assertEquals(listOf("group", "name", "version", "module"), offers(sample.replace("plain = \"com.example:plain:1.0\"", "plain = { |")))
        assertEquals(listOf("id", "version"), offers(sample.replace("shadow = \"com.gradleup.shadow:9.0.0\"", "shadow = { id = \"x\", |")))
        assertEquals(listOf("metadata"), offers("$sample[|"))
        assertNull(offers(sample.replace("kotlin = \"2.3.0\"", "kotlin = \"2.|3.0\"")))
    }
}
