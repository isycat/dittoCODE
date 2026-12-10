package ditto.ide.schema

/**
 * A glob as Java's `FileSystem.getPathMatcher("glob:...")` reads it, as a regular expression over a path written with
 * `/`: `*` any characters but `/`, `**` any characters, `?` one but `/`, `[abc]` and `[!a-c]` a class, `{a,b}` any of
 * the alternatives, `\` the next character as it is.
 */
internal fun globRegex(glob: String): Regex {
    val out = StringBuilder("^")
    var inGroup = false
    var i = 0
    while (i < glob.length) {
        val c = glob[i++]
        when (c) {
            '\\' -> {
                require(i < glob.length) { "No character to escape" }
                appendLiteral(out, glob[i++])
            }
            '/' -> out.append('/')
            '[' -> {
                out.append("(?!/)[")
                if (i < glob.length && glob[i] == '^') {
                    out.append("\\^")
                    i++
                } else if (i < glob.length && glob[i] == '!') {
                    out.append('^')
                    i++
                }
                var closed = false
                while (i < glob.length) {
                    val d = glob[i++]
                    if (d == ']') {
                        closed = true
                        break
                    }
                    require(d != '/') { "Explicit 'name separator' in class" }
                    if (d == '\\' || d == '[' || d == '&' && i < glob.length && glob[i] == '&') out.append('\\')
                    out.append(d)
                }
                require(closed) { "Missing ']'" }
                out.append(']')
            }
            '{' -> {
                require(!inGroup) { "Cannot nest groups" }
                out.append("(?:(?:")
                inGroup = true
            }
            '}' -> if (inGroup) {
                out.append("))")
                inGroup = false
            } else out.append('}')
            ',' -> if (inGroup) out.append(")|(?:") else out.append(',')
            '*' -> if (i < glob.length && glob[i] == '*') {
                out.append(".*")
                i++
            } else out.append("[^/]*")
            '?' -> out.append("[^/]")
            else -> appendLiteral(out, c)
        }
    }
    require(!inGroup) { "Missing '}'" }
    return Regex(out.append('$').toString())
}

private fun appendLiteral(out: StringBuilder, c: Char) {
    if (c in "\\.[]{}()<>*+-=!?^$|") out.append('\\')
    out.append(c)
}
