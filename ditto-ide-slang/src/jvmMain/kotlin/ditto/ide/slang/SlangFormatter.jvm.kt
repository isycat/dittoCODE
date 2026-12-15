package ditto.ide.slang

import ditto.ide.code.CodeFormat
import ditto.ide.code.Language

internal actual fun slangFormatter(language: Language): CodeFormat.Formatter? = SlangFormat
