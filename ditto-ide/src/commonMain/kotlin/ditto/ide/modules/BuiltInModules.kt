package ditto.ide.modules

import ditto.ide.LanguageModule

/** The language modules dittoCODE is built with. */
internal fun builtInModules(): List<LanguageModule> =
    listOf(SlangModule, KotlinModule, RustModule, JsonModule, YamlModule, TomlModule, ditto.ide.markdown.MarkdownModule, DelimitedModule)
