package ditto.ide.code

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import toolkit.files.FilePath
import toolkit.files.filePath

/**
 * A file's `file:` URI is written in ASCII as Java writes it ([Path.toUri], `toASCIIString`) on every system, and read
 * back as Java reads it ([Path.of]), escapes and a server's lower-case, escaped drive (`file:///d%3A/...`) included.
 */
class FileUriTest {
    private val windows = System.getProperty("os.name").startsWith("Windows")

    private val paths = if (windows) listOf("D:\\workspace\\a b\\c.rs", "C:\\Users\\x\\ünï\\lib.rs", "D:\\workspace\\odd#[x]%y\\m.rs", "D:\\")
    else listOf("/home/x/a b/c.rs", "/tmp/ünï/lib.rs", "/w/odd#[x]%y/m.rs", "/")

    @Test
    fun aFileIsWrittenAsJavaWritesIt() {
        for (path in paths) {
            val java = Path.of(path).toUri().toASCIIString()
            assertEquals(java.removeSuffix("/").ifEmpty { java }, fileUri(Path.of(path).filePath).removeSuffix("/").ifEmpty { "file:///" }, path)
        }
    }

    @Test
    fun aUriIsReadAsJavaReadsIt() {
        for (path in paths) {
            val uri = Path.of(path).toUri().toString()
            assertEquals(Path.of(java.net.URI(uri)).filePath, fileOfUri(uri), uri)
        }
        if (windows) assertEquals(FilePath.of("D:/workspace/a b/c.rs"), fileOfUri("file:///d%3A/workspace/a%20b/c.rs"))
    }
}
