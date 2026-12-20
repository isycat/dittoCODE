package ditto.ide.module

import toolkit.files.Preferences
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaturalIgnoresTest {
    private val dir: Path = Files.createTempDirectory("ditto-natural-ignores")

    @AfterTest
    fun cleanUp() {
        dir.toFile().deleteRecursively()
    }

    private fun write(path: String) = dir.resolve(path).also { it.parent.createDirectories() }.writeText("")
    private fun mkdir(path: String) = dir.resolve(path).createDirectories()

    @Test
    fun gradleBuildAndSubprojectBuildDirsAreIgnoredWhileSourcePackageBuildIsKept() {
        write("settings.gradle.kts")
        write("app/build.gradle.kts")
        mkdir("build")
        mkdir("out")
        mkdir(".gradle")
        mkdir(".kotlin")
        mkdir("app/build")
        write("app/src/main/kotlin/com/example/build/Main.kt")
        val ignores = NaturalIgnores(dir.filePath)

        assertTrue(ignores.isIgnored(dir.filePath, "build", directory = true))
        assertTrue(ignores.isIgnored(dir.filePath, "out", directory = true))
        assertTrue(ignores.isIgnored(dir.filePath, ".gradle", directory = true))
        assertTrue(ignores.isIgnored(dir.filePath, ".kotlin", directory = true))
        assertTrue(ignores.isIgnored(dir.resolve("app").filePath, "build", directory = true))
        // Regular files and Kotlin packages under src/ must never be ignored.
        assertFalse(ignores.isIgnored(dir.filePath, "build", directory = false))
        assertFalse(ignores.isIgnored(dir.resolve("app/src/main/kotlin/com/example").filePath, "build", directory = true))
    }

    @Test
    fun cargoAndMavenIgnoreTargetOnlyInRelevantProjects() {
        val rustDir = dir.resolve("rust")
        rustDir.resolve("Cargo.toml").also { it.parent.createDirectories() }.writeText("")
        rustDir.resolve("target").createDirectories()

        val plainDir = dir.resolve("plain")
        plainDir.resolve("target").createDirectories()

        val ignores = NaturalIgnores(dir.filePath)
        assertTrue(ignores.isIgnored(rustDir.filePath, "target", directory = true))
        assertFalse(ignores.isIgnored(plainDir.filePath, "target", directory = true))
    }

    @Test
    fun nodePythonAndCmakeNaturallyIgnoredDirsAreDetected() {
        val web = dir.resolve("web")
        web.resolve("package.json").also { it.parent.createDirectories() }.writeText("{}")
        web.resolve("node_modules").createDirectories()
        web.resolve("dist").createDirectories()
        web.resolve(".next").createDirectories()
        web.resolve("packages/ui/node_modules").createDirectories()

        val py = dir.resolve("py")
        py.resolve("pyproject.toml").also { it.parent.createDirectories() }.writeText("")
        py.resolve("__pycache__").createDirectories()
        py.resolve(".venv").createDirectories()

        val cpp = dir.resolve("cpp")
        cpp.resolve("CMakeLists.txt").also { it.parent.createDirectories() }.writeText("")
        cpp.resolve("cmake-build-debug").createDirectories()
        cpp.resolve("build").createDirectories()

        val ignores = NaturalIgnores(dir.filePath)
        assertTrue(ignores.isIgnored(web.filePath, "node_modules", directory = true))
        assertTrue(ignores.isIgnored(web.filePath, "dist", directory = true))
        assertTrue(ignores.isIgnored(web.filePath, ".next", directory = true))
        assertTrue(ignores.isIgnored(web.resolve("packages/ui").filePath, "node_modules", directory = true))
        assertTrue(ignores.isIgnored(py.filePath, "__pycache__", directory = true))
        assertTrue(ignores.isIgnored(py.filePath, ".venv", directory = true))
        assertTrue(ignores.isIgnored(cpp.filePath, "cmake-build-debug", directory = true))
        assertTrue(ignores.isIgnored(cpp.filePath, "build", directory = true))
    }

    @Test
    fun visibilityPreferenceDefaultsHiddenAndPersists() {
        val prefs = Preferences(dir.resolve("prefs"))
        val first = NaturalVisibility(prefs)
        assertFalse(first.shown)
        first.show(true)
        assertTrue(first.shown)
        val reloaded = NaturalVisibility(prefs)
        assertTrue(reloaded.shown)
        reloaded.show(false)
        assertFalse(NaturalVisibility(prefs).shown)
    }

    @Test
    fun treeVisibilityHandlesGitIgnoredAndBuildDirsIndependently() {
        val project = dir.resolve("proj")
        project.resolve(".git").createDirectories()
        project.resolve(".gitignore").writeText("build/\nlocal.properties\n.gradle/\n")
        project.resolve("settings.gradle.kts").writeText("")
        project.resolve("build/classes/Main.class").also { it.parent.createDirectories() }.writeText("")
        project.resolve(".gradle/cache.bin").also { it.parent.createDirectories() }.writeText("")
        project.resolve("local.properties").writeText("sdk.dir=x\n")
        project.resolve("src/Main.kt").also { it.parent.createDirectories() }.writeText("")

        val prefs = Preferences(dir.resolve("tree-prefs"))
        val fileVis = toolkit.ui.FileVisibility(prefs)
        val natVis = NaturalVisibility(prefs)
        val tree = TreeVisibility(project.filePath, fileVis, natVis)

        fun visibleNames(within: Path = project): Set<String> {
            val check = tree.within(within.filePath)
            return Files.list(within).use { stream ->
                stream.filter { check(it.fileName.toString(), Files.isDirectory(it)) }
                    .map { it.fileName.toString() }
                    .toList()
                    .toSet()
            }
        }

        // Default: dotfiles, git-ignored files, and build dirs are all hidden.
        assertTrue("src" in visibleNames())
        assertFalse("build" in visibleNames())
        assertFalse("local.properties" in visibleNames())
        assertFalse(".gradle" in visibleNames())

        // Enabling only Build & generated directories reveals build/ AND its children even though build/ is in .gitignore,
        // while keeping non-build git-ignored files (local.properties) and dotfiles (.gradle) hidden.
        natVis.show(true)
        assertTrue("build" in visibleNames())
        assertTrue("classes" in visibleNames(project.resolve("build")))
        assertFalse("local.properties" in visibleNames())
        assertFalse(".gradle" in visibleNames())

        // Enabling Dotfiles + Build reveals .gradle while still hiding local.properties.
        fileVis.showDotfiles(true)
        assertTrue(".gradle" in visibleNames())
        assertTrue(".gitignore" in visibleNames())
        assertFalse("local.properties" in visibleNames())

        // Disabling Build while enabling Git-ignored reveals local.properties while keeping build/ and .gradle/ hidden.
        natVis.show(false)
        fileVis.showIgnored(true)
        assertTrue("local.properties" in visibleNames())
        assertFalse("build" in visibleNames())
        assertFalse(".gradle" in visibleNames())
    }
}
