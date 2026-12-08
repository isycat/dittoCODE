package ditto.ide.code.kotlin

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import ditto.ide.code.HighlightKey

/**
 * The last analysis' marks of a Kotlin file, kept beside its project in the running product's directory
 * (`.dittocode/cache/kotlin-marks`, `.moonshine/...` in moonshine's editor; one small file for each source file), so a file opened again shows its colours at once, before its analysis, which a start with a
 * cold compiler takes seconds over (docs/ide-performance.md). Each is kept under a key of everything its marks are
 * made of: the file's text, its module's other sources, what it is analysed against (each library's and class directory's
 * files and the Java in its Java directories, by path, size and modified time, as its analysis read them) and the IDE's
 * own code and Java. A key that does not match gives nothing, so what shows is what an analysis of the same inputs
 * gives; the analysis that follows replaces it either way. One file for each source file, replaced whole each time.
 *
 * A mark's kind is kept by what its [HighlightKey] is (its name and fallback, or the keys it layers), never by its id:
 * ids are given in the order a process first asks for each key, so another process's ids name other keys or none.
 */
internal object StoredMarks {
    private const val FORMAT = 2

    // How a kept key is made again: by name and fallback, or from the keys it layers.
    private const val PLAIN = 0
    private const val LAYERED = 1
    private const val STACKED = 2

    /** Where the marks of [target], in the project at [root], are kept. */
    fun fileOf(root: Path, target: Path): Path =
        root.resolve(".${toolkit.files.Product.id}").resolve("cache").resolve("kotlin-marks").resolve(hex(digest(target.toAbsolutePath().normalize().toString().toByteArray())).take(32))

    /**
     * The key of [target]'s marks as [text], analysed with [sources] (described each with its module by
     * [moduleOf]) against what [environment] describes, whose files have [stamped] ([stamps]).
     */
    fun key(target: Path, text: String, sources: List<KotlinAnalysis.Source>, moduleOf: (KotlinAnalysis.Module?) -> String, environment: String, stamped: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        fun add(value: String) {
            val bytes = value.toByteArray()
            digest.update(java.nio.ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes.size).array())
            digest.update(bytes)
        }
        add("format $FORMAT")
        digest.update(code)
        add(target.toAbsolutePath().normalize().toString())
        add(text)
        for (source in sources) {
            add(source.name)
            add(source.text)
            add(moduleOf(source.module))
        }
        add(environment)
        digest.update(stamped)
        return digest.digest()
    }

    /**
     * The stamps of what an analysis reads beyond its sources: [classpath]'s files (each of a class directory's), and the
     * `.java` files in [javaDirectories] (their Kotlin is among the sources, by text).
     */
    fun stamps(classpath: List<File>, javaDirectories: List<File>): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val add = { value: String -> digest.update(value.toByteArray()); digest.update(0) }
        for (file in classpath) stamp(file, add) { true }
        for (directory in javaDirectories) stamp(directory, add) { it.fileName.toString().endsWith(".java") }
        return digest.digest()
    }

    /**
     * The marks kept at [file] under [key], each mark's kind as this process's [HighlightKey] id; null where none are,
     * or they are of other inputs.
     */
    fun read(file: Path, key: ByteArray): List<IntArray?>? = runCatching {
        DataInputStream(Files.newInputStream(file).buffered()).use { input ->
            if (input.readInt() != FORMAT) return null
            val kept = ByteArray(key.size).also(input::readFully)
            if (!kept.contentEquals(key)) return null
            val keys = ArrayList<HighlightKey>()
            repeat(input.readInt()) {
                keys += when (val kind = input.readByte().toInt()) {
                    PLAIN -> {
                        val name = input.readUTF()
                        val fallback = input.readInt()
                        HighlightKey.of(name, if (fallback < 0) null else keys[fallback])
                    }
                    LAYERED, STACKED -> {
                        val layers = Array(input.readInt()) { keys[input.readInt()] }
                        if (kind == LAYERED) HighlightKey.layered(*layers) else HighlightKey.stacked(*layers)
                    }
                    else -> return null
                }
            }
            List(input.readInt()) {
                val size = input.readInt()
                if (size < 0) null else IntArray(size) { input.readInt() }.also { line ->
                    for (i in 2 until line.size step 3) line[i] = keys[line[i]].id
                }
            }
        }
    }.getOrNull()

    /** Whether [file] holds marks kept under [key]. */
    fun holds(file: Path, key: ByteArray): Boolean = runCatching {
        DataInputStream(Files.newInputStream(file).buffered()).use { input ->
            input.readInt() == FORMAT && ByteArray(key.size).also(input::readFully).contentEquals(key)
        }
    }.getOrDefault(false)

    /**
     * Keeps [lines] (`[start, end, key id]` triples, each id naming a key by [keyOf]) at [file] under [key], replacing
     * what was there whole: a reader sees the old marks or the new.
     */
    fun write(file: Path, key: ByteArray, lines: List<IntArray?>, keyOf: (Int) -> HighlightKey = HighlightKey::byId) {
        Files.createDirectories(file.parent)
        // Under one name for each, which a write cut short leaves for the next to replace: two IDEs writing one key
        // write the same bytes.
        val written = file.resolveSibling(file.fileName.toString() + ".writing")
        try {
            DataOutputStream(Files.newOutputStream(written).buffered()).use { output ->
                output.writeInt(FORMAT)
                output.write(key)
                // The keys the marks use, each after those it is made of, written by what they are; marks name them by place.
                val places = java.util.IdentityHashMap<HighlightKey, Int>()
                val keys = ArrayList<HighlightKey>()
                fun place(key: HighlightKey): Int = places[key] ?: run {
                    key.fallback?.let(::place)
                    key.layers?.forEach { place(it) }
                    keys.size.also { places[key] = it; keys += key }
                }
                val placed = lines.map { line -> line?.copyOf()?.also { for (i in 2 until it.size step 3) it[i] = place(keyOf(it[i])) } }
                output.writeInt(keys.size)
                for (each in keys) {
                    val layers = each.layers
                    if (layers == null) {
                        output.writeByte(PLAIN)
                        output.writeUTF(each.name)
                        output.writeInt(each.fallback?.let { places.getValue(it) } ?: -1)
                    } else {
                        output.writeByte(if (each.stacked) STACKED else LAYERED)
                        output.writeInt(layers.size)
                        layers.forEach { output.writeInt(places.getValue(it)) }
                    }
                }
                output.writeInt(placed.size)
                for (line in placed) {
                    output.writeInt(line?.size ?: -1)
                    line?.forEach(output::writeInt)
                }
            }
            Files.move(written, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(written)
        }
    }

    /**
     * The IDE's own code and the Java it runs on, which make the marks too: its classpath's and Java's modules' files,
     * stamped once a process, as they do not change under it.
     */
    private val code: ByteArray by lazy {
        val digest = MessageDigest.getInstance("SHA-256")
        val files = System.getProperty("java.class.path").split(File.pathSeparator).filter(String::isNotEmpty).map(::File) +
            File(System.getProperty("java.home"), "lib/modules")
        digest.update(System.getProperty("java.runtime.version").orEmpty().toByteArray())
        for (file in files) stamp(file, { digest.update(it.toByteArray()); digest.update(0) }) { true }
        digest.digest()
    }

    /** Gives [add] [file]'s path, size and modified time; for a directory, each of the files in it [taken], in order. */
    private fun stamp(file: File, add: (String) -> Unit, taken: (Path) -> Boolean) {
        if (file.isDirectory) {
            add("directory ${file.path}")
            Files.walk(file.toPath()).use { paths ->
                paths.filter { Files.isRegularFile(it) && taken(it) }.sorted().forEach { add("$it ${Files.size(it)} ${Files.getLastModifiedTime(it).toMillis()}") }
            }
        } else add("${file.path} ${if (file.isFile) "${file.length()} ${file.lastModified()}" else "none"}")
    }

    private fun digest(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}
