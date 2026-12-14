package ditto.ide.code

import ditto.ide.code.languages.JsonFormat
import ditto.ide.code.languages.JsonLanguage
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.code.languages.MarkdownLanguage
import ditto.ide.code.languages.RustLanguage
import ditto.ide.code.languages.SlangLanguage
import ditto.ide.code.languages.TomlLanguage
import ditto.ide.code.languages.YamlLanguage
import toolkit.files.FilePath

// The formatters in common code run here; ktlint, rustfmt, clang-format and Taplo in the JVM the program starts inside
// itself, as the JVM program runs them.
internal actual fun formatterOf(language: Language): CodeFormat.Formatter? = when (language) {
    MarkdownLanguage -> ditto.ide.markdown.MarkdownFormat
    JsonLanguage -> JsonFormat
    YamlLanguage -> ditto.ide.yaml.format.YamlFormat
    KotlinLanguage -> jvmFormatter(language, FormatterNames.KTLINT)
    RustLanguage -> jvmFormatter(language, FormatterNames.RUSTFMT)
    SlangLanguage -> jvmFormatter(language, FormatterNames.CLANG_FORMAT)
    TomlLanguage -> jvmFormatter(language, FormatterNames.TAPLO)
    else -> null
}

private val formats: LanguageFormats? by lazy { ditto.ide.JvmPart.service(LanguageFormatsCodec, LanguageFormatsCodec.IMPLEMENTATION) }

private val formatters = SharedMap<Language, JvmFormatter>()

private fun jvmFormatter(language: Language, name: String): CodeFormat.Formatter? =
    formats?.let { service -> formatters.getOrPut(language) { JvmFormatter(it, name, service) } }

/**
 * The `.editorconfig` at [file] was saved: ktlint, in the JVM, reads it again where it has formatted, as the JVM program's
 * does. A JVM not started has read none, so it is not started for this.
 */
internal fun editorConfigSaved(file: FilePath) {
    val service = formats.takeIf { formatters[KotlinLanguage] != null } ?: return
    kotlinx.coroutines.runBlocking { runCatching { service.editorConfigSaved(file.text) } }
}
