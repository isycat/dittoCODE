package ditto.ide.code.kotlin

import java.io.File

/**
 * The Java files whose top-level types the compiler's Java finder misses in a source directory, which finds a class by
 * its file's name alone: those declaring a top-level type of another name (`Circle` in `Shapes.java`), which javac
 * compiles with the rest and IntelliJ resolves. The compiler is given them one by one besides their directories.
 */
internal object JavaFileTypes {
    /**
     * The .java files under [roots] (directories) that declare a top-level type not named as their file: read in
     * parallel, each file's answer kept by its size and time of change, so another analysis of the same code reads none.
     */
    fun othersNamed(roots: List<File>): List<File> {
        val files = roots.filter(File::isDirectory).flatMap { root ->
            root.walk().filter { it.isFile && it.extension == "java" && it.name != "module-info.java" && it.name != "package-info.java" }.toList()
        }
        return files.parallelStream().filter { file ->
            val stamp = file.length() * 31 + file.lastModified()
            val known = scanned[file]
            if (known != null && known.first == stamp) known.second
            else topLevelTypes(file.readBytes()).any { it != file.nameWithoutExtension }.also { scanned[file] = stamp to it }
        }.toList()
    }

    /** Each file scanned: its stamp (size and time of change) and whether it declares a top-level type of another name. */
    private val scanned = java.util.concurrent.ConcurrentHashMap<File, Pair<Long, Boolean>>()

    fun topLevelTypes(source: String): List<String> = topLevelTypes(source.toByteArray())

    /**
     * The names of the types [source] (UTF-8) declares outside braces: its top-level classes, interfaces, enums, records
     * and annotation types. Read as bytes: every character that steers it (braces, quotes, comment marks) is ASCII.
     */
    fun topLevelTypes(source: ByteArray): List<String> {
        val names = ArrayList<String>(1)
        val n = source.size
        var depth = 0
        var i = 0
        var declares = false
        var dot = false
        while (i < n) {
            val c = source[i].toInt()
            when {
                c == '/'.code && i + 1 < n && source[i + 1] == '/'.code.toByte() -> { i = skipTo(source, i + 2, '\n'.code); dot = false }
                c == '/'.code && i + 1 < n && source[i + 1] == '*'.code.toByte() -> i = comment(source, i + 2)
                c == '"'.code && i + 2 < n && source[i + 1] == '"'.code.toByte() && source[i + 2] == '"'.code.toByte() -> i = textBlock(source, i + 3)
                c == '"'.code || c == '\''.code -> i = literal(source, i + 1, c)
                c == '{'.code -> { depth++; i++; declares = false }
                c == '}'.code -> { depth--; i++ }
                identifierByte(c) && !(c in '0'.code..'9'.code) -> {
                    var end = i + 1
                    while (end < n && identifierByte(source[end].toInt())) end++
                    if (depth == 0) {
                        if (declares) names += String(source, i, end - i, Charsets.UTF_8)
                        declares = !declares && !dot && keyword(source, i, end)
                    }
                    dot = false
                    i = end
                }
                else -> { if (c > ' '.code) dot = c == '.'.code; i++ }
            }
        }
        return names
    }

    /** ASCII letters, digits, `_`, `$`, and every byte of a multi-byte UTF-8 character (Java names may hold any letter). */
    private fun identifierByte(c: Int): Boolean =
        c < 0 || c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code || c == '_'.code || c == '$'.code

    private fun keyword(source: ByteArray, from: Int, end: Int): Boolean = KEYWORDS.any { word ->
        word.size == end - from && word.indices.all { source[from + it] == word[it] }
    }

    private fun skipTo(source: ByteArray, from: Int, byte: Int): Int {
        var i = from
        while (i < source.size && source[i].toInt() != byte) i++
        return i
    }

    private fun comment(source: ByteArray, from: Int): Int {
        var i = from
        while (i + 1 < source.size && !(source[i] == '*'.code.toByte() && source[i + 1] == '/'.code.toByte())) i++
        return minOf(i + 2, source.size)
    }

    private fun literal(source: ByteArray, from: Int, quote: Int): Int {
        var i = from
        while (i < source.size) {
            val c = source[i].toInt()
            if (c == '\\'.code) i += 2 else if (c == quote || c == '\n'.code) return i + 1 else i++
        }
        return source.size
    }

    private fun textBlock(source: ByteArray, from: Int): Int {
        var i = from
        while (i + 2 < source.size) {
            if (source[i] == '\\'.code.toByte()) i += 2
            else if (source[i] == '"'.code.toByte() && source[i + 1] == '"'.code.toByte() && source[i + 2] == '"'.code.toByte()) return i + 3
            else i++
        }
        return source.size
    }

    private val KEYWORDS = listOf("class", "interface", "enum", "record").map { it.toByteArray() }
}
