package ditto.ide.code

import ditto.ide.code.languages.MarkdownLanguage

// The formatters in common code (Markdown's) run here; JSON's, YAML's and TOML's adapters move with their languages, and
// ktlint, rustfmt and clang-format run in the worker (IDE-NATIVE-START-d).
internal actual fun formatterOf(language: Language): CodeFormat.Formatter? = when (language) {
    MarkdownLanguage -> ditto.ide.markdown.MarkdownFormat
    else -> null
}
