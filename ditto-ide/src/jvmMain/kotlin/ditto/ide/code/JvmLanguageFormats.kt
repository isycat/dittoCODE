package ditto.ide.code

import toolkit.files.FilePath

/** [LanguageFormats] on the JVM: each language's own formatter ([CodeFormat.formatterFor]), for the native program. */
class JvmLanguageFormats : LanguageFormats {
    override suspend fun format(language: String, text: String, file: String?, indent: String): Formatted {
        val formatter = Language.all.firstOrNull { it.id == language }?.let(CodeFormat::formatterFor) ?: return Formatted(null, "$language has no formatter")
        return formatter.formatOffThread(text, file?.let(FilePath::of), indent).fold({ Formatted(it.first, null) }, { Formatted(null, formatter.reason(it)) })
    }

    override suspend fun warm(language: String) {
        Language.all.firstOrNull { it.id == language }?.let(CodeFormat::formatterFor)?.warm()
    }

    override suspend fun editorConfigSaved(file: String) = ditto.ide.code.kotlin.KotlinFormat.reloadEditorConfig(java.nio.file.Path.of(file))
}
