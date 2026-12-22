package ditto.ide

import ditto.ide.csv.CsvModule
import ditto.ide.markdown.MarkdownModule
import ditto.ide.modules.JsonModule
import ditto.ide.modules.KotlinModule
import ditto.ide.modules.RustModule
import ditto.ide.modules.TomlModule
import ditto.ide.modules.YamlModule
import ditto.ide.slang.SlangModule

/**
 * The language modules the tests have, given as a program gives them, as a JVM alone finds them of itself: by each test
 * that reads a language, before it does, for whichever comes first.
 */
internal fun installTestLanguages() = LanguageModule.install(listOf(KotlinModule, RustModule, JsonModule, YamlModule, TomlModule, CsvModule, SlangModule, MarkdownModule))
