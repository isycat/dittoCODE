package ditto.ide

import org.junit.jupiter.api.Test
import toolkit.files.FilePath
import kotlin.test.assertEquals

/** Home-directory redaction into `~` across Windows, Linux, and macOS paths. */
class DisplayPathTest {
    @Test
    fun redactsWindowsHomeCaseInsensitivelyAndKeepsFullPaths() {
        val home = FilePath.of("C:\\Users\\alice")
        assertEquals("~", displayPath(FilePath.of("C:/Users/alice"), home, ignoreCase = true))
        assertEquals("~/OneDrive/Desktop/project", displayPath(FilePath.of("C:/Users/alice/OneDrive/Desktop/project"), home, ignoreCase = true))
        assertEquals("~/.dittospace", displayPath(FilePath.of("c:/users/ALICE/.dittospace"), home, ignoreCase = true))
        assertEquals("C:/Users/alice2/project", displayPath(FilePath.of("C:/Users/alice2/project"), home, ignoreCase = true))
        assertEquals("D:/w/dittoCODE", displayPath(FilePath.of("D:/w/dittoCODE"), home, ignoreCase = true))
    }

    @Test
    fun redactsUnixAndMacOsHomesRespectingPathBoundariesAndCase() {
        val linuxHome = FilePath.of("/home/alice")
        assertEquals("~", displayPath(FilePath.of("/home/alice"), linuxHome, ignoreCase = false))
        assertEquals("~/projects/dittoCODE", displayPath(FilePath.of("/home/alice/projects/dittoCODE"), linuxHome, ignoreCase = false))
        assertEquals("/home/alice2/projects", displayPath(FilePath.of("/home/alice2/projects"), linuxHome, ignoreCase = false))
        assertEquals("/home/Alice/projects", displayPath(FilePath.of("/home/Alice/projects"), linuxHome, ignoreCase = false))
        assertEquals("/tmp/work", displayPath(FilePath.of("/tmp/work"), linuxHome, ignoreCase = false))

        val macHome = FilePath.of("/Users/alice")
        assertEquals("~/Desktop/notes", displayPath(FilePath.of("/Users/alice/Desktop/notes"), macHome, ignoreCase = false))
        assertEquals("/Applications/dittoCODE.app", displayPath(FilePath.of("/Applications/dittoCODE.app"), macHome, ignoreCase = false))
    }

    @Test
    fun rootHomeNeverRedactsPaths() {
        assertEquals("/etc/hosts", displayPath(FilePath.of("/etc/hosts"), FilePath.of("/"), ignoreCase = false))
        assertEquals("C:/Windows", displayPath(FilePath.of("C:/Windows"), FilePath.of("C:/"), ignoreCase = true))
    }
}
