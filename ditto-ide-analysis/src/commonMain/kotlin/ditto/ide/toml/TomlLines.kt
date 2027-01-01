package ditto.ide.toml

/**
 * Lines that can only start a statement: a table's header, or (where an array is open) a `key = value` pair. Reading
 * on after an error inside an array or inline table, or colouring past one left open while it is typed, stops there.
 */
object TomlLines {
    private const val KEY = """(?:[A-Za-z0-9_-]+|"(?:[^"\\]|\\.)*"|'[^']*')"""
    private val HEADER = Regex("""\[\[?[ \t]*($KEY(?:[ \t]*\.[ \t]*$KEY)*)[ \t]*]]?[ \t]*(?:#.*)?""")
    private val PAIR = Regex("""$KEY(?:[ \t]*\.[ \t]*$KEY)*[ \t]*=.*""")

    /** Whether [line], from its first character that is not a space, is a header; `[1]` and `["a"]` are arrays. */
    fun isHeader(line: CharSequence): Boolean {
        if (line.isEmpty() || line[0] != '[') return false
        val key = HEADER.matchEntire(line.trimEnd('\r'))?.groupValues?.get(1) ?: return false
        return !TomlSyntax.isValue(key)
    }

    /** Whether [line], from its first character that is not a space, is a `key = value` pair. */
    fun isPair(line: CharSequence): Boolean = '=' in line && PAIR.matches(line.trimEnd('\r'))
}
