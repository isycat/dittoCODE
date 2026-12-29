package ditto.ide.module

import ditto.ide.Disk
import toolkit.files.FilePath
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaturalIgnoresTest {
    private val scratch = Scratch("ditto-natural-ignores")
    private val dir = scratch.dir

    @AfterTest
    fun cleanUp() {
        scratch.delete()
    }

    private fun write(path: String) = scratch.file(path)
    private fun mkdir(path: String) = scratch.directory(path)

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
        val ignores = NaturalIgnores(dir)

        assertTrue(ignores.isIgnored(dir, "build", directory = true))
        assertTrue(ignores.isIgnored(dir, "out", directory = true))
        assertTrue(ignores.isIgnored(dir, ".gradle", directory = true))
        assertTrue(ignores.isIgnored(dir, ".kotlin", directory = true))
        assertTrue(ignores.isIgnored(dir.resolve("app"), "build", directory = true))
        // Regular files and Kotlin packages under src/ must never be ignored.
        assertFalse(ignores.isIgnored(dir, "build", directory = false))
        assertFalse(ignores.isIgnored(dir.resolve("app/src/main/kotlin/com/example"), "build", directory = true))
    }

    @Test
    fun cargoAndMavenIgnoreTargetOnlyInRelevantProjects() {
        val rustDir = dir.resolve("rust")
        scratch.file("rust/Cargo.toml")
        scratch.directory("rust/target")

        val plainDir = dir.resolve("plain")
        scratch.directory("plain/target")

        val ignores = NaturalIgnores(dir)
        assertTrue(ignores.isIgnored(rustDir, "target", directory = true))
        assertFalse(ignores.isIgnored(plainDir, "target", directory = true))
    }

    @Test
    fun nodePythonAndCmakeNaturallyIgnoredDirsAreDetected() {
        val web = dir.resolve("web")
        scratch.file("web/package.json", "{}")
        scratch.directory("web/node_modules")
        scratch.directory("web/dist")
        scratch.directory("web/.next")
        scratch.directory("web/packages/ui/node_modules")

        val py = dir.resolve("py")
        scratch.file("py/pyproject.toml")
        scratch.directory("py/__pycache__")
        scratch.directory("py/.venv")

        val cpp = dir.resolve("cpp")
        scratch.file("cpp/CMakeLists.txt")
        scratch.directory("cpp/cmake-build-debug")
        scratch.directory("cpp/build")

        val ignores = NaturalIgnores(dir)
        assertTrue(ignores.isIgnored(web, "node_modules", directory = true))
        assertTrue(ignores.isIgnored(web, "dist", directory = true))
        assertTrue(ignores.isIgnored(web, ".next", directory = true))
        assertTrue(ignores.isIgnored(web.resolve("packages/ui"), "node_modules", directory = true))
        assertTrue(ignores.isIgnored(py, "__pycache__", directory = true))
        assertTrue(ignores.isIgnored(py, ".venv", directory = true))
        assertTrue(ignores.isIgnored(cpp, "cmake-build-debug", directory = true))
        assertTrue(ignores.isIgnored(cpp, "build", directory = true))
    }

    @Test
    fun visibilityPreferenceDefaultsHiddenAndPersists() {
        val prefs = testPreferences(dir.resolve("prefs"))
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
        scratch.directory("proj/.git")
        scratch.file("proj/.gitignore", "build/\nlocal.properties\n.gradle/\n")
        scratch.file("proj/settings.gradle.kts")
        scratch.file("proj/build/classes/Main.class")
        scratch.file("proj/.gradle/cache.bin")
        scratch.file("proj/local.properties", "sdk.dir=x\n")
        scratch.file("proj/src/Main.kt")

        val prefs = testPreferences(dir.resolve("tree-prefs"))
        val fileVis = toolkit.ui.FileVisibility(prefs)
        val natVis = NaturalVisibility(prefs)
        val tree = TreeVisibility(project, fileVis, natVis)

        fun visibleNames(within: FilePath = project): Set<String> {
            val check = tree.within(within)
            return Disk.list(within).filter { check(it.name, Disk.isDirectory(it)) }.map { it.name }.toSet()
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
