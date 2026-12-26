package ditto.ide.code

import ditto.ide.code.kotlin.KotlinFormat
import java.nio.file.Path

/** [LanguageFormats] on the JVM: ktlint, for Kotlin and its dialects. Every other language's formatter is common code. */
class JvmLanguageFormats : LanguageFormats {
    override suspend fun format(language: String, text: String, file: String?, indent: String): Formatted =
        KotlinFormat.formatted(text, file?.let(Path::of)).fold({ Formatted(it, null) }, { Formatted(null, KotlinFormat.reason(it)) })

    override suspend fun warm(language: String) = KotlinFormat.warm()

    override suspend fun editorConfigSaved(file: String) = KotlinFormat.reloadEditorConfig(Path.of(file))
}
