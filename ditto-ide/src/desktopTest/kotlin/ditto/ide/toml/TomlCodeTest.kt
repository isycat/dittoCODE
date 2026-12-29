package ditto.ide.toml

import ditto.ide.Disk
import kotlinx.coroutines.runBlocking
import toolkit.files.systemFiles
import kotlin.test.Test
import kotlin.test.assertEquals

/** TOML formatted by Taplo, and its schema read from Taplo's configuration, on the JVM and natively alike. */
class TomlCodeTest {
    @Test
    fun theNearestConfigurationFormatsAFileAndNamesItsSchema() {
        val dir = runBlocking { systemFiles.temporaryDirectory("toml-code") }
        try {
            val file = dir.resolve("sub/a.toml")
            assertEquals("a = 1\n", TomlFormat.format("a=1", file, "  ").getOrThrow())
            assertEquals(null, tomlConfigSchema(file))
            Disk.write(dir.resolve("taplo.toml"), "include = [\"sub/**\"]\n[formatting]\ncompact_entries = true\n[schema]\npath = \"s.json\"\n")
            assertEquals("a=1\n", TomlFormat.format("a = 1", file, "  ").getOrThrow())
            val left = TomlFormat.format("a = 1", dir.resolve("b.toml"), "  ").exceptionOrNull()!!
            assertEquals("taplo.toml: its include and exclude leave this file out", TomlFormat.reason(left))
            assertEquals(TomlSchema.reference("s.json", dir.resolve("taplo.toml")).toString(), tomlConfigSchema(file)?.uri.toString())
        } finally {
            Disk.deleteTree(dir)
        }
    }
}
