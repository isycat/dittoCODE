package ditto.ide.code.languages

import androidx.compose.ui.graphics.Color
import ditto.ide.StructureNode
import ditto.ide.code.Place
import ditto.ide.code.lineStarts
import ditto.ide.code.search
import ditto.ide.toml.TomlSyntax

/**
 * The outlines of data files, for File Structure, as VS Code's outline shows them: JSON's and YAML's keys holding the
 * keys of the objects they hold, an array's objects by their index; TOML's tables (`[a.b]`, `[[a]]`) holding their
 * keys, the keys before the first table at the top. A key's mark says what it holds: `o` an object or table, `a` an
 * array, `p` a value. They read past what is broken, as the text is being typed.
 */
object DataOutlines {
    private val OBJECT = "o" to Color(0xFF6FD0C5)
    private val ARRAY = "a" to Color(0xFFF2B07A)
    private val VALUE = "p" to Color(0xFFE8C46A)

    private class Places(text: CharSequence) {
        private val starts = lineStarts(text)

        fun of(offset: Int): Place {
            val found = starts.search(offset)
            val line = if (found >= 0) found else -found - 2
            return Place(line, offset - starts[line])
        }
    }

    private fun node(name: String, kind: Pair<String, Color>, at: Place, start: Place, end: Place, children: List<StructureNode>) =
        StructureNode(name, null, kind.first, kind.second, at, start, end, children)

    /** JSON's (and JSONC's) keys. */
    fun json(text: CharSequence): List<StructureNode> = JsonReader(text).document()

    private class JsonReader(val text: CharSequence) {
        var at = 0
        val places = Places(text)

        fun document(): List<StructureNode> {
            space()
            return if (at < text.length) value().second else emptyList()
        }

        /** Reads a value: what it holds, and the nodes inside it. */
        fun value(): Pair<Pair<String, Color>, List<StructureNode>> {
            space()
            if (at >= text.length) return VALUE to emptyList()
            return when (text[at]) {
                '{', '[' -> collections()
                '"' -> { string(); VALUE to emptyList() }
                else -> {
                    while (at < text.length && text[at] !in ",}]\n" ) at++
                    VALUE to emptyList()
                }
            }
        }

        /** An object or array open around [at]: its nodes so far, and the key (or index) and start of the one being read. */
        private inner class Open(val kind: Pair<String, Color>) {
            val nodes = ArrayList<StructureNode>()
            var key = ""
            var keyStart = 0
            var index = 0
        }

        private fun open(): Open = Open(if (text[at] == '{') OBJECT else ARRAY).also { at++ }

        private fun opens(): Boolean = at < text.length && text[at].let { it == '{' || it == '[' }

        /**
         * The object or array at [at] and those inside it, read with a stack of their own, not the thread's: a file
         * nested deeper than a thread's stack holds reads as any other (IDE-131).
         */
        private fun collections(): Pair<Pair<String, Color>, List<StructureNode>> {
            val stack = ArrayList<Open>()
            stack += open()
            while (true) {
                val top = stack[stack.lastIndex]
                if (if (top.kind === OBJECT) members(top) else elements(top)) {
                    stack += open()
                    continue
                }
                stack.removeAt(stack.lastIndex)
                if (stack.isEmpty()) return top.kind to top.nodes
                val parent = stack[stack.lastIndex]
                parent.nodes += if (parent.kind === OBJECT) {
                    val keyStart = parent.keyStart
                    node(parent.key, top.kind, places.of(keyStart + if (text[keyStart] == '"') 1 else 0), places.of(keyStart), places.of(at), top.nodes)
                } else {
                    node(parent.index.toString(), top.kind, places.of(parent.keyStart), places.of(parent.keyStart), places.of(at), top.nodes)
                }
            }
        }

        /** Reads [holder]'s members up to one whose value is an object or array (true, at it) or to its end (false). */
        private fun members(holder: Open): Boolean {
            while (true) {
                space()
                if (at >= text.length) return false
                when (text[at]) {
                    '}' -> { at++; return false }
                    ',' -> { at++; continue }
                    ']' -> return false
                }
                val keyStart = at
                val key = if (text[at] == '"') string() else { while (at < text.length && text[at] !in ":,}\n") at++; text.substring(keyStart, at).trim() }
                space()
                if (at < text.length && text[at] == ':') at++ else continue
                space()
                if (opens()) {
                    holder.key = key
                    holder.keyStart = keyStart
                    return true
                }
                val (kind, inner) = value()
                holder.nodes += node(key, kind, places.of(keyStart + if (text[keyStart] == '"') 1 else 0), places.of(keyStart), places.of(at), inner)
            }
        }

        /** Reads [array]'s elements up to one that is an object or array (true, at it) or to its end (false). */
        private fun elements(array: Open): Boolean {
            while (true) {
                space()
                if (at >= text.length) return false
                when (text[at]) {
                    ']' -> { at++; return false }
                    ',' -> { at++; array.index++; continue }
                    '}' -> return false
                }
                if (opens()) {
                    array.keyStart = at
                    return true
                }
                // Only objects and arrays are shown of an array.
                val start = at
                value()
                if (at == start) at++
            }
        }

        /** Reads a string at its quote: its text, escapes read. */
        fun string(): String {
            val out = StringBuilder()
            at++
            while (at < text.length && text[at] != '"' && text[at] != '\n') {
                if (text[at] == '\\' && at + 1 < text.length) at++
                out.append(text[at])
                at++
            }
            if (at < text.length && text[at] == '"') at++
            return out.toString()
        }

        fun space() {
            while (at < text.length) {
                val c = text[at]
                when {
                    c.isWhitespace() -> at++
                    c == '/' && at + 1 < text.length && text[at + 1] == '/' -> while (at < text.length && text[at] != '\n') at++
                    c == '/' && at + 1 < text.length && text[at + 1] == '*' -> {
                        val end = text.indexOf("*/", at + 2)
                        at = if (end < 0) text.length else end + 2
                    }
                    else -> return
                }
            }
        }

        private fun CharSequence.substring(start: Int, end: Int) = subSequence(start, end).toString()
    }

    /** TOML's tables and keys. */
    fun toml(text: CharSequence): List<StructureNode> {
        val syntax = TomlSyntax.read(text)
        val places = Places(text)
        fun pairs(pairs: List<TomlSyntax.Pair>): List<StructureNode> = pairs.map { pair ->
            val value = pair.value
            val kind = when (value) {
                is TomlSyntax.InlineTable -> OBJECT
                is TomlSyntax.ArrayValue -> ARRAY
                else -> VALUE
            }
            val name = pair.key.parts.joinToString(".") { it.name }
            node(name, kind, places.of(pair.key.start), places.of(pair.start), places.of(pair.end), if (value is TomlSyntax.InlineTable) pairs(value.pairs) else emptyList())
        }
        val out = ArrayList<StructureNode>()
        val statements = syntax.statements
        var i = 0
        val top = ArrayList<TomlSyntax.Pair>()
        while (i < statements.size && statements[i] !is TomlSyntax.Header) {
            (statements[i] as? TomlSyntax.Pair)?.let(top::add)
            i++
        }
        out += pairs(top)
        while (i < statements.size) {
            val header = statements[i] as? TomlSyntax.Header
            i++
            if (header == null) continue
            val held = ArrayList<TomlSyntax.Pair>()
            while (i < statements.size && statements[i] !is TomlSyntax.Header && statements[i] !is TomlSyntax.BrokenHeader) {
                (statements[i] as? TomlSyntax.Pair)?.let(held::add)
                i++
            }
            val end = held.lastOrNull()?.end ?: header.end
            out += node(
                header.key.parts.joinToString(".") { it.name }, if (header.array) ARRAY else OBJECT,
                places.of(header.key.start), places.of(header.start), places.of(end), pairs(held),
            )
        }
        return out
    }

    /**
     * YAML's block mapping keys (`key:`), each holding the keys indented under it, and a sequence's items that are
     * mappings (`- key: ...`) by their index; a block scalar's lines (`|`, `>`) are its value, not keys; each document
     * after `---` goes on at the top.
     */
    fun yaml(text: CharSequence): List<StructureNode> {
        val places = Places(text)
        class Open(val indent: Int, val name: String, val at: Int, val start: Int, var kind: Pair<String, Color>, val item: Boolean = false) {
            val children = ArrayList<StructureNode>()
            var end = start
            var items = 0
        }
        val roots = ArrayList<StructureNode>()
        val open = ArrayList<Open>()
        fun close(downTo: Int) {
            while (open.isNotEmpty() && open.last().indent >= downTo) {
                val done = open.removeAt(open.lastIndex)
                // An item that is no mapping is a value, not shown.
                if (done.item && done.children.isEmpty()) continue
                val made = node(done.name, if (done.children.isEmpty() && done.kind === OBJECT) VALUE else done.kind, places.of(done.at), places.of(done.start), places.of(done.end), done.children)
                (open.lastOrNull()?.children ?: roots) += made
            }
        }
        var scalarIndent = -1 // Inside a block scalar: lines indented deeper than its key are its text.
        var lineStart = 0
        while (lineStart <= text.length) {
            val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
            val line = text.subSequence(lineStart, lineEnd).toString().trimEnd('\r')
            val indent = line.length - line.trimStart(' ').length
            val content = line.trim()
            val blank = content.isEmpty() || content.startsWith('#')
            if (scalarIndent >= 0 && (blank || indent > scalarIndent)) {
                open.lastOrNull()?.end = lineEnd
            } else if (!blank) {
                scalarIndent = -1
                if (content == "---" || content == "...") close(0)
                else {
                    var column = indent
                    var rest = content
                    // A sequence item: `- ` and what follows it, a mapping's first key where it is one.
                    while (rest.startsWith("- ") || rest == "-") {
                        close(column + 1)
                        val parent = open.lastOrNull()
                        if (parent != null && parent.indent < column + 1) {
                            parent.kind = ARRAY
                            // Indented past its dash: what follows the dash is its.
                            val item = Open(column + 1, parent.items.toString(), lineStart + column, lineStart + column, OBJECT, item = true)
                            parent.items++
                            open += item
                        }
                        val after = rest.removePrefix("-").trimStart(' ')
                        column += rest.length - after.length
                        rest = after
                    }
                    val key = keyOf(rest)
                    if (key != null) {
                        close(column)
                        val item = Open(column, key.first, lineStart + column + key.second, lineStart + column, OBJECT)
                        item.end = lineEnd
                        open += item
                        val value = rest.substring(key.third).trim().substringBefore(" #")
                        if (value.isNotEmpty()) {
                            item.kind = if (value.startsWith('[')) ARRAY else if (value.startsWith('{')) OBJECT else VALUE
                            if (value.startsWith('|') || value.startsWith('>')) scalarIndent = column
                        }
                    }
                }
                for (o in open) o.end = maxOf(o.end, lineEnd)
            }
            lineStart = lineEnd + 1
        }
        close(0)
        return roots
    }

    /** A block mapping key at [line]'s start: its name, where its name starts and where its value starts; null for none. */
    private fun keyOf(line: String): Triple<String, Int, Int>? {
        if (line.isEmpty() || line[0] in "[{&*!|>%@`") return null
        if (line[0] == '"' || line[0] == '\'') {
            val quote = line[0]
            val end = line.indexOf(quote, 1)
            if (end < 0 || end + 1 >= line.length || line[end + 1] != ':') return null
            return Triple(line.substring(1, end), 1, end + 2)
        }
        var i = 0
        while (i < line.length) {
            if (line[i] == ':' && (i + 1 == line.length || line[i + 1] == ' ')) return Triple(line.substring(0, i).trimEnd(), 0, i + 1)
            if (line[i] == '#' && i > 0 && line[i - 1] == ' ') return null
            i++
        }
        return null
    }
}
