package ditto.ide.slang

import ditto.ide.code.CodeFormat
import ditto.ide.code.Language

/** Slang's formatter, clang-format ([SlangFormat]): on the JVM, in the JVM; natively, in the JVM the program starts inside itself. */
internal expect fun slangFormatter(language: Language): CodeFormat.Formatter?
