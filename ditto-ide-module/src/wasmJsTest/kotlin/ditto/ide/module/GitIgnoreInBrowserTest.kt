package ditto.ide.module

import ditto.ide.PageFiles
import toolkit.files.FilePath
import toolkit.ui.FileVisibility
import kotlin.test.Test
import kotlin.test.assertEquals

/** The files of a page hide what git ignores, as the desktop's do. */
class GitIgnoreInBrowserTest {
    private val project = FilePath.of("/tmp/ignoring")

    @Test
    fun whatGitIgnoresIsHidden() {
        fun lend(name: String, text: String) = PageFiles.lend(project.resolve(name), text.encodeToByteArray())
        lend(".git/info/exclude", "mine.txt\n")
        lend(".gitignore", "secret.txt\nout/\n")
        lend("sub/.gitignore", "!secret.txt\n")
        val ignore = gitIgnoreOf(project.resolve("sub"))
        fun shown(within: String) = listOf("secret.txt", "mine.txt", "out", "seen.txt").filter {
            gitFilterWithin(FileVisibility.shared, ignore, project.resolve(within))(it, it == "out")
        }
        assertEquals(listOf("seen.txt"), shown("."))
        assertEquals(listOf("secret.txt", "seen.txt"), shown("sub"))
    }
}
