package ditto.ide.toml

/**
 * Every problem of a TOML document, as the editor marks them: its syntax's errors, the errors of the rules that join
 * its tables ([TomlTables]), in a version [catalog] what Gradle would stop on ([TomlCatalog]), and what it breaks of
 * its [schema] ([TomlSchema]), in the text's order.
 */
object TomlChecks {
    fun problems(text: CharSequence, catalog: Boolean = false): List<TomlError> = TomlSyntax.read(text).let { problems(it, TomlTables.of(it), catalog) }

    /** [syntax]'s problems, with [schema]'s (those of [TomlSchemas.problems]). */
    fun problems(syntax: TomlSyntax, tables: TomlTables, catalog: Boolean = false, schema: List<TomlError> = emptyList()): List<TomlError> {
        val found = syntax.errors + tables.errors + (if (catalog) TomlCatalog.read(tables).problems else emptyList()) + schema
        return found.sortedBy { it.start }.map { visible(syntax.text, it) }
    }

    /**
     * Syntax and table-rule problems streamed over [text] without retaining its syntax tree or closed values, for huge
     * files whose full tree would not fit [ditto.ide.code.CheckMemory.TOML].
     */
    fun streamProblems(text: CharSequence): List<TomlError> {
        val tables = TomlTables.Stream()
        val syntaxErrors = TomlSyntax.stream(text, keepInlineTable = tables::hasErrors, each = tables::feed)
        return (syntaxErrors + tables.errors).sortedBy { it.start }.map { visible(text, it) }
    }

    /** A problem of no width covers the character it stands at, or at a line's end the one before, so it shows. */
    private fun visible(text: CharSequence, problem: TomlError): TomlError = when {
        problem.end > problem.start -> problem
        problem.start < text.length && text[problem.start] != '\n' && text[problem.start] != '\r' -> TomlError(problem.start, problem.start + 1, problem.message, problem.error)
        problem.start > 0 -> TomlError(problem.start - 1, problem.start, problem.message, problem.error)
        else -> problem
    }
}
