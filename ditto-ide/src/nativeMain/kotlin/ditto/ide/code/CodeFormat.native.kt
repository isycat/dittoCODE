package ditto.ide.code

import toolkit.files.FilePath


private val formats: LanguageFormats? by lazy { ditto.ide.jvmPart.service(LanguageFormatsCodec, LanguageFormatsCodec.IMPLEMENTATION) }

private val formatters = SharedMap<Language, JvmFormatter>()

// The names of the formatters that have actually run, so a JVM part that has formatted nothing is not told of `.editorconfig`.
private val formatted = SharedSet<String>()

// ktlint, rustfmt, clang-format and Taplo run in the JVM the program starts inside itself, as the JVM program runs them.
// The JVM is never booted just to look up or register a formatter: only when formatting or warming runs.
actual fun jvmFormatter(language: Language, name: String): CodeFormat.Formatter? {
    if (!ditto.ide.jvmPart.carried) return null
    return formatters.getOrPut(language) {
        JvmFormatter(language, name, onFormatted = { formatted.add(name) }) { formats }
    }
}

/**
 * The `.editorconfig` at [file] was saved: ktlint, in the JVM, reads it again where it has formatted, as the JVM program's
 * does. A JVM not started has read none, so it is not started for this.
 */
internal fun editorConfigSaved(file: FilePath) {
    if (FormatterNames.KTLINT !in formatted) return
    val service = formats ?: return
    kotlinx.coroutines.runBlocking { runCatching { service.editorConfigSaved(file.text) } }
}
