package ditto.ide.code

import ditto.ide.code.kotlin.KotlinFormat

actual fun jvmFormatter(language: Language, name: String): CodeFormat.Formatter? = KotlinFormat.takeIf { name == FormatterNames.KTLINT }
