package ditto.ide.code.kotlin

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest

/**
 * The Java files whose top-level types the compiler's Java finder misses in a source directory, which finds a class by
 * its file's name alone: those declaring a top-level type of another name (`Circle` in `Shapes.java`), which javac
 * compiles with the rest and IntelliJ resolves. The compiler is given them one by one besides their directories.
 */
internal object JavaFileTypes {
    /**
     * The .java files under [roots] (directories) that declare a top-level type not named as their file. Each file's
     * answer is kept by its size and time of change, in this process and in its project's cache ([KotlinColouring.keptIn]),
     * so only a file new or changed since is read; those are read in parallel.
     */
    fun othersNamed(roots: List<File>): List<File> = roots.filter(File::isDirectory).flatMap { root ->
        val kept = keptOf(root)
        val files = javaFiles(root)
        val changed = files.filter { (file, stamp) -> kept[file]?.first != stamp }
        if (changed.isEmpty() && kept.size == files.size) return@flatMap files.filter { kept.getValue(it.first).second }.map { it.first }
        changed.parallelStream().forEach { (file, stamp) -> kept[file] = stamp to topLevelTypes(file.readBytes()).any { it != file.nameWithoutExtension } }
        val present = files.mapTo(HashSet()) { it.first }
        kept.keys.retainAll(present)
        store(root, kept)
        files.filter { kept.getValue(it.first).second }.map { it.first }
    }

    /** [root]'s Java files with their stamps (size and time of change), from one look at each. */
    private fun javaFiles(root: File): List<Pair<File, Long>> {
        val files = ArrayList<Pair<File, Long>>()
        Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attributes: BasicFileAttributes): FileVisitResult {
                val name = file.fileName.toString()
                if (attributes.isRegularFile && name.endsWith(".java") && name != "module-info.java" && name != "package-info.java") {
                    files += file.toFile() to attributes.size() * 31 + attributes.lastModifiedTime().toMillis()
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult = FileVisitResult.CONTINUE
        })
        return files
    }

    /** Each Java directory's files scanned: their stamps and whether each declares a top-level type of another name. */
    private val scanned = java.util.concurrent.ConcurrentHashMap<File, MutableMap<File, Pair<Long, Boolean>>>()

    /** What is kept of [root]'s files: in this process, else read from its project's cache. */
    private fun keptOf(root: File): MutableMap<File, Pair<Long, Boolean>> = scanned.getOrPut(root) {
        val kept = java.util.concurrent.ConcurrentHashMap<File, Pair<Long, Boolean>>()
        storeOf(root)?.takeIf(Files::isRegularFile)?.let { store ->
            runCatching {
                DataInputStream(Files.newInputStream(store).buffered()).use { input ->
                    if (input.readInt() != FORMAT) return@use
                    repeat(input.readInt()) {
                        val file = File(root, input.readUTF())
                        kept[file] = input.readLong() to input.readBoolean()
                    }
                }
            }.onFailure { kept.clear() }
        }
        kept
    }

    /** Keeps [kept] in [root]'s project's cache, where it has one: written under another name, then moved over the old. */
    private fun store(root: File, kept: Map<File, Pair<Long, Boolean>>) {
        val store = storeOf(root) ?: return
        runCatching {
            Files.createDirectories(store.parent)
            val written = store.resolveSibling(store.fileName.toString() + ".writing")
            DataOutputStream(Files.newOutputStream(written).buffered()).use { output ->
                output.writeInt(FORMAT)
                output.writeInt(kept.size)
                for ((file, value) in kept) {
                    output.writeUTF(file.relativeTo(root).path)
                    output.writeLong(value.first)
                    output.writeBoolean(value.second)
                }
            }
            Files.move(written, store, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
    }

    /** Where [root]'s scan is kept: its project's cache, by the directory's path; null for a directory of no project. */
    private fun storeOf(root: File): Path? {
        val project = KotlinColouring.keptIn(root.toPath()) ?: return null
        val name = MessageDigest.getInstance("SHA-256").digest(root.absoluteFile.normalize().path.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
        return project.resolve(".${toolkit.files.Product.id}").resolve("cache").resolve("java-types").resolve(name)
    }

    private const val FORMAT = 1

    /** Forgets what this process scanned, as a process started again would: the projects' caches stay. */
    internal fun forget() = scanned.clear()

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
