package ditto.ide.code

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import toolkit.files.FilePath
import toolkit.files.filePath

/**
 * A file's `file:` URI is written as Java writes it ([Path.toUri]), which the JVM program told language servers, and read
 * back as Java reads it ([Path.of]), escapes and a server's lower-case, escaped drive (`file:///d%3A/...`) included.
 */
class FileUriTest {
    private val windows = System.getProperty("os.name").startsWith("Windows")

    private val paths = if (windows) listOf("D:\\w\\a b\\c.rs", "C:\\Users\\x\\ünï\\lib.rs", "D:\\w\\odd#[x]%y\\m.rs", "D:\\")
    else listOf("/home/x/a b/c.rs", "/tmp/ünï/lib.rs", "/w/odd#[x]%y/m.rs", "/")

    @Test
    fun aFileIsWrittenAsJavaWritesIt() {
        for (path in paths) {
            val java = Path.of(path).toUri().toString().let { if (Path.of(path).toFile().isDirectory) it.removeSuffix("/") else it }
            assertEquals(java.removeSuffix("/").ifEmpty { java }, fileUri(Path.of(path).filePath).removeSuffix("/").ifEmpty { "file:///" }, path)
        }
    }

    @Test
    fun aUriIsReadAsJavaReadsIt() {
        for (path in paths) {
            val uri = Path.of(path).toUri().toString()
            assertEquals(Path.of(java.net.URI(uri)).filePath, fileOfUri(uri), uri)
        }
        if (windows) assertEquals(FilePath.of("D:/w/a b/c.rs"), fileOfUri("file:///d%3A/w/a%20b/c.rs"))
    }
}
