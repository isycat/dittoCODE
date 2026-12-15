package ditto.ide.markdown

import java.nio.file.Path

/** The editor's test files that Markdown's tests read too (a theme, the long sample document), kept once in ditto-ide's. */
object Fixtures {
    val editor: Path = Path.of(System.getProperty("ditto.ide.fixtures") ?: error("the test task gives ditto.ide.fixtures"))

    /** [name] among the editor's files where it is one of theirs (conformance/, themes/), else among Markdown's own ([own]). */
    fun of(own: Path, name: String): Path = (if (name.startsWith("conformance/") || name.startsWith("themes/")) editor else own).resolve(name)
}
