package ditto.ide.module

import androidx.compose.runtime.mutableStateListOf
import toolkit.files.GitIgnore
import toolkit.ui.FileVisibility
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The file pane hides dotfiles and what git ignores, each until its eye's menu shows it (IDE-17). */
class FileVisibilityTest {
    private val directory = Files.createTempDirectory("ditto-ide-visibility")

    @AfterTest
    fun cleanUp() {
        directory.toFile().deleteRecursively()
    }

    private fun write(path: String, text: String = ""): Path = directory.resolve(path).also { it.parent.createDirectories() }.also { it.writeText(text) }

    private fun names(visibility: FileVisibility): List<String> {
        val open = mutableStateListOf(directory, directory.resolve("src"))
        // Git's rules for the directory alone: the person's own excludes file (core.excludesFile) is theirs, not the test's.
        val ignore = GitIgnore.of(directory, home = directory, environment = { null })
        return rows(directory, open, filter = visibility.filter(ignore)).map { directory.relativize(it.path).joinToString("/") }
    }

    @Test
    fun dotfilesAndIgnoredFilesEachHideAndShowOnTheirOwn() {
        Files.createDirectories(directory.resolve(".git"))
        write(".gitignore", "build/\n*.log\n")
        write(".editorconfig")
        write("build/out.txt")
        write("src/Game.kt")
        write("src/debug.log")
        write("src/.hidden.kt")
        write("README.md")
        // Kept nowhere: what a test chooses is not the person's.
        val visibility = FileVisibility(kept = null)
        assertEquals(listOf("src", "src/Game.kt", "README.md"), names(visibility), "both hidden by default")

        visibility.showDotfiles(true)
        assertEquals(listOf(".git", "src", "src/.hidden.kt", "src/Game.kt", ".editorconfig", ".gitignore", "README.md"), names(visibility), "dotfiles alone shown")

        visibility.showDotfiles(false)
        visibility.showIgnored(true)
        assertEquals(listOf("build", "src", "src/debug.log", "src/Game.kt", "README.md"), names(visibility), "ignored files alone shown")

        visibility.showDotfiles(true)
        assertTrue(names(visibility).containsAll(listOf(".git", "build", "src/debug.log", "src/.hidden.kt", ".gitignore")), "both shown")
    }

    @Test
    fun aPackageHoldingOneShownPackageJoinsIt() {
        write("src/main/.keep")
        write("src/main/kotlin/Game.kt")
        val visibility = FileVisibility(kept = null)
        // In a source root, src holds main alone, and main holds kotlin alone once .keep is hidden: one row, src.main.kotlin.
        val open = mutableStateListOf(directory)
        assertEquals(listOf("src.main.kotlin"), rows(directory, open, sourceRoot = { if (it == directory) ditto.ide.gradle.GradleBuilds.CodeRoot.SOURCE else null }, filter = visibility.filter(null)).map { it.label })
    }
}
