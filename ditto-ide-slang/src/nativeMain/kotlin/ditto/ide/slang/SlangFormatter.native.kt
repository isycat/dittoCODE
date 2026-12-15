package ditto.ide.slang

import ditto.ide.code.CodeFormat
import ditto.ide.code.FormatterNames
import ditto.ide.code.Language
import ditto.ide.code.jvmFormatter

internal actual fun slangFormatter(language: Language): CodeFormat.Formatter? = jvmFormatter(language, FormatterNames.CLANG_FORMAT)
