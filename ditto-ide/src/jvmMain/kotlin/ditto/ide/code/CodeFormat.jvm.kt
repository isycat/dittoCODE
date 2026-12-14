package ditto.ide.code

import ditto.ide.code.kotlin.KotlinFormat
import ditto.ide.code.languages.SlangFormat
import ditto.ide.code.rust.RustFormat

internal actual fun jvmFormatter(language: Language, name: String): CodeFormat.Formatter? = when (name) {
    FormatterNames.KTLINT -> KotlinFormat
    FormatterNames.RUSTFMT -> RustFormat
    FormatterNames.CLANG_FORMAT -> SlangFormat
    FormatterNames.TAPLO -> ditto.ide.toml.TomlFormat
    else -> null
}
