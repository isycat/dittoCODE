package ditto.ide.module

import ditto.ide.gradle.CodeRoot
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The file tree's rows as IntelliJ IDEA's project view shows them with Compact Middle Packages: below a source root, a
 * package holding nothing but one package is one row with it (`com.isycat.game.shared`); the root and the directories above
 * it (`src`, `main`, `kotlin`) stay directories, and so does every directory outside a root (`scripts`, `npc`).
 */
class FileTreeRowsTest {
    private val directory: Path = Files.createTempDirectory("ditto-file-tree")

    @AfterTest
    fun cleanUp() {
        directory.toFile().deleteRecursively()
    }

    private fun write(path: String) = directory.resolve(path).also { it.parent.createDirectories() }.writeText("")

    @Test
    fun onlyEmptyMiddlePackagesUnderASourceRootAreJoined() {
        write("shared/build/out.txt")
        write("shared/src/main/kotlin/com/isycat/game/shared/events/AffectionUpdate.kt")
        write("shared/src/main/kotlin/com/isycat/game/shared/Rules.kt")
        write("scripts/npc/talk.txt")
        val root = directory.resolve("shared/src/main/kotlin").filePath
        // Every directory open, as the person opened them.
        val open = Files.walk(directory).use { it.filter(Files::isDirectory).toList() }.map { it.filePath }
        val rows = rows(directory.filePath, open) { if (it == root) CodeRoot.SOURCE else null }.map { "  ".repeat(it.depth) + it.label }
        assertEquals(
            listOf(
                "scripts",
                "  npc",
                "    talk.txt",
                "shared",
                "  build",
                "    out.txt",
                "  src",
                "    main",
                "      kotlin",
                "        com.isycat.game.shared",
                "          events",
                "            AffectionUpdate.kt",
                "          Rules.kt",
            ),
            rows,
        )
    }

    @Test
    fun aPackageHoldingAFileOrTwoPackagesIsNotJoined() {
        write("src/main/kotlin/com/game/a/A.kt")
        write("src/main/kotlin/com/game/b/B.kt")
        write("src/main/kotlin/com/Top.kt")
        val root = directory.resolve("src/main/kotlin").filePath
        val open = Files.walk(directory).use { it.filter(Files::isDirectory).toList() }.map { it.filePath }
        val rows = rows(directory.filePath, open) { if (it == root) CodeRoot.SOURCE else null }.map { "  ".repeat(it.depth) + it.label }
        assertEquals(
            listOf("src", "  main", "    kotlin", "      com", "        game", "          a", "            A.kt", "          b", "            B.kt", "        Top.kt"),
            rows,
        )
    }

    /** A source root's and a test root's rows say which they are (their icons), every other row neither, packages included. */
    @Test
    fun sourceAndTestRootsAreMarkedOnTheirRows() {
        write("src/main/kotlin/game/Main.kt")
        write("src/test/kotlin/game/MainTest.kt")
        write("src/main/resources/a.txt")
        val roots = mapOf(directory.resolve("src/main/kotlin").filePath to CodeRoot.SOURCE, directory.resolve("src/test/kotlin").filePath to CodeRoot.TEST)
        val open = Files.walk(directory).use { it.filter(Files::isDirectory).toList() }.map { it.filePath }
        val rows = rows(directory.filePath, open) { roots[it] }.map { "  ".repeat(it.depth) + it.label + (it.root?.let { root -> " [$root]" } ?: "") }
        assertEquals(
            listOf(
                "src", "  main", "    kotlin [SOURCE]", "      game", "        Main.kt", "    resources", "      a.txt",
                "  test", "    kotlin [TEST]", "      game", "        MainTest.kt",
            ),
            rows,
        )
    }
}
