package ditto.ide.code

import ditto.ide.code.kotlin.KotlinFormat
import ditto.ide.code.languages.JsonFormat
import ditto.ide.code.languages.JsonLanguage
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.code.languages.MarkdownLanguage
import ditto.ide.code.languages.RustLanguage
import ditto.ide.code.languages.SlangFormat
import ditto.ide.code.languages.SlangLanguage
import ditto.ide.code.languages.TomlLanguage
import ditto.ide.code.languages.YamlLanguage
import ditto.ide.code.rust.RustFormat

internal actual fun formatterOf(language: Language): CodeFormat.Formatter? = when (language) {
    KotlinLanguage -> KotlinFormat
    JsonLanguage -> JsonFormat
    RustLanguage -> RustFormat
    SlangLanguage -> SlangFormat
    MarkdownLanguage -> ditto.ide.markdown.MarkdownFormat
    YamlLanguage -> ditto.ide.yaml.format.YamlFormat
    TomlLanguage -> ditto.ide.toml.TomlFormat
    else -> null
}
