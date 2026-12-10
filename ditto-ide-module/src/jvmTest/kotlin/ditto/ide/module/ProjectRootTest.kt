package ditto.ide.module

import toolkit.files.filePath
import toolkit.files.path
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A source file opened by itself opens with its build's root where its path shows a standard layout (ProjectRoot). */
class ProjectRootTest {
    private fun rootOf(file: java.nio.file.Path): java.nio.file.Path? = ProjectRoot.of(file.filePath)?.path

    private val scratch: Path = Files.createTempDirectory("ditto-project-root").toRealPath()

    @AfterTest
    fun cleanUp() {
        scratch.toFile().deleteRecursively()
    }

    private fun file(path: String, text: String = ""): Path = scratch.resolve(path).also {
        Files.createDirectories(it.parent)
        Files.writeString(it, text)
    }

    private fun dir(path: String): Path = scratch.resolve(path)

    @Test
    fun gradleSourcesOpenWithTheBuildsRootThroughModulesWithAndWithoutBuildFiles() {
        file("game/settings.gradle.kts")
        file("game/build.gradle.kts")
        file("game/core/build.gradle.kts")
        val core = file("game/core/src/main/kotlin/game/Core.kt")
        val test = file("game/core/src/test/java/game/CoreTest.java")
        // A module with no build file of its own, built from its parent's.
        val shared = file("game/shared/src/commonMain/kotlin/game/Shared.kt")
        val groovy = file("game/core/src/main/groovy/Script.groovy")
        listOf(core, test, shared, groovy).forEach { assertEquals(dir("game"), rootOf(it), "$it") }
    }

    @Test
    fun aGradleBuildWithNoSettingsOpensAtItsBuildFile() {
        file("tool/build.gradle")
        assertEquals(dir("tool"), rootOf(file("tool/src/main/kotlin/Tool.kt")))
        // A module without a build file goes up to the directory that has one.
        assertEquals(dir("tool"), rootOf(file("tool/plugin/src/main/kotlin/Plugin.kt")))
    }

    @Test
    fun mavenSourcesOpenWithTheTopmostPom() {
        file("shop/pom.xml")
        file("shop/api/pom.xml")
        assertEquals(dir("shop"), rootOf(file("shop/api/src/main/java/shop/Api.java")))
    }

    @Test
    fun rustOpensWithTheCrateOrItsWorkspace() {
        file("solo/Cargo.toml", "[package]\nname = \"solo\"\n")
        assertEquals(dir("solo"), rootOf(file("solo/src/lib.rs")))
        assertEquals(dir("solo"), rootOf(file("solo/tests/it.rs")))
        file("work/Cargo.toml", "[workspace]\nmembers = [\"parser\"]\n")
        file("work/parser/Cargo.toml", "[package]\nname = \"parser\"\n")
        assertEquals(dir("work"), rootOf(file("work/parser/src/lexer/mod.rs")))
    }

    @Test
    fun goOpensWithItsWorkspaceOrModule() {
        file("svc/go.mod", "module svc\n")
        assertEquals(dir("svc"), rootOf(file("svc/internal/http/server.go")))
        file("mono/go.work", "go 1.22\n")
        file("mono/api/go.mod", "module api\n")
        assertEquals(dir("mono"), rootOf(file("mono/api/handlers.go")))
    }

    @Test
    fun nodeAndPythonOpenWithTheirPackage() {
        file("web/package.json", "{}")
        assertEquals(dir("web"), rootOf(file("web/src/components/App.tsx")))
        file("lib/pyproject.toml")
        assertEquals(dir("lib"), rootOf(file("lib/src/lib/core.py")))
    }

    @Test
    fun aFileWhosePathShowsNoBuildOpensWithItsOwnDirectory() {
        // Sources outside a build's layout, and a layout with no build file beside it.
        assertNull(rootOf(file("notes/Scratch.kt")))
        assertNull(rootOf(file("loose/src/main/kotlin/Loose.kt")))
        assertNull(rootOf(file("crate/src/main.rs")))
        assertNull(rootOf(file("readme/README.md")))
        file("site/package.json", "{}")
        assertNull(rootOf(file("site/scripts/build.js")), "not under the package's sources")
    }
}
