package ditto.ide.code

import toolkit.files.FilePath


private val formats: LanguageFormats? by lazy { ditto.ide.jvmPart.service(LanguageFormatsCodec, LanguageFormatsCodec.IMPLEMENTATION) }

private val formatters = SharedMap<Language, JvmFormatter>()

// The names of the formatters made, so a JVM part that has formatted nothing is not told of `.editorconfig`.
private val made = SharedSet<String>()

// ktlint, rustfmt, clang-format and Taplo run in the JVM the program starts inside itself, as the JVM program runs them.
internal actual fun jvmFormatter(language: Language, name: String): CodeFormat.Formatter? =
    formats?.let { service -> formatters.getOrPut(language) { made.add(name); JvmFormatter(it, name, service) } }

/**
 * The `.editorconfig` at [file] was saved: ktlint, in the JVM, reads it again where it has formatted, as the JVM program's
 * does. A JVM not started has read none, so it is not started for this.
 */
internal fun editorConfigSaved(file: FilePath) {
    val service = formats.takeIf { FormatterNames.KTLINT in made } ?: return
    kotlinx.coroutines.runBlocking { runCatching { service.editorConfigSaved(file.text) } }
}
