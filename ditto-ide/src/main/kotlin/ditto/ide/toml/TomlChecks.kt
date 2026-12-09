package ditto.ide.toml

/**
 * Every problem of a TOML document, as the editor marks them: its syntax's errors, then the errors of the rules that
 * join its tables ([TomlTables]), in the text's order.
 */
object TomlChecks {
    fun problems(text: CharSequence): List<TomlError> {
        val syntax = TomlSyntax.read(text)
        return (syntax.errors + TomlTables.of(syntax).errors).sortedBy { it.start }.map { visible(text, it) }
    }

    /** A problem of no width covers the character it stands at, or at a line's end the one before, so it shows. */
    private fun visible(text: CharSequence, problem: TomlError): TomlError = when {
        problem.end > problem.start -> problem
        problem.start < text.length && text[problem.start] != '\n' && text[problem.start] != '\r' -> TomlError(problem.start, problem.start + 1, problem.message, problem.error)
        problem.start > 0 -> TomlError(problem.start - 1, problem.start, problem.message, problem.error)
        else -> problem
    }
}
