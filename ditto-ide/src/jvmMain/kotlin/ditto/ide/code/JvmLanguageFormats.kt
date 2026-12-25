package ditto.ide.code

import toolkit.files.FilePath

/** [LanguageFormats] on the JVM: each language's own formatter ([CodeFormat.formatterFor]) by the language's id, for the native program. */
class JvmLanguageFormats(
    private val formatter: (language: String) -> CodeFormat.Formatter? = { id -> Language.all.firstOrNull { it.id == id }?.let(CodeFormat::formatterFor) },
) : LanguageFormats {
    override suspend fun format(language: String, text: String, file: String?, indent: String): Formatted {
        val formatter = formatter(language) ?: return Formatted(null, "$language has no formatter")
        return formatter.formatOffThread(text, file?.let(FilePath::of), indent).fold({ Formatted(it.first, null) }, { Formatted(null, formatter.reason(it)) })
    }

    override suspend fun warm(language: String) {
        formatter(language)?.warm()
    }

    override suspend fun editorConfigSaved(file: String) = ditto.ide.code.kotlin.KotlinFormat.reloadEditorConfig(java.nio.file.Path.of(file))
}
