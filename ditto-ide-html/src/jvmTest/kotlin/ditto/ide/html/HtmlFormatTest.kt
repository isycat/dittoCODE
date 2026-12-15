package ditto.ide.html

import ditto.ide.code.CodeFormat
import ditto.ide.code.findProgram
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A page formatted by its project's prettier, as VS Code's prettier extension formats it; a project with none left as it was, saying why. */
class HtmlFormatTest {
    @Test
    fun theProjectsPrettierFormatsThePage() {
        val prettier = findProgram("prettier")
        Assumptions.assumeTrue(prettier != null, "prettier")
        val dir = Files.createTempDirectory("html-format")
        try {
            val page = dir.resolve("index.html")
            val formatter = CodeFormat.formatterFor(HtmlLanguage)!!
            val none = formatter.format("<p>a</p>", page.filePath, "  ")
            assertTrue(none.isFailure && "no prettier" in formatter.reason(none.exceptionOrNull()!!), "no prettier in the project")
            // The project's own prettier, where npm puts it.
            Files.createDirectories(dir.resolve("node_modules/.bin"))
            Files.createSymbolicLink(dir.resolve("node_modules/.bin/prettier"), Paths.get(prettier!!).toRealPath())
            val formatted = formatter.format("<ul><li>one</li><li>two</li></ul>\n", page.filePath, "  ").getOrThrow()
            assertEquals("<ul>\n  <li>one</li>\n  <li>two</li>\n</ul>\n", formatted)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
