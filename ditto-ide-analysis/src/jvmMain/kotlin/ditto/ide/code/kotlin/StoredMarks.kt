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
 * What a Kotlin file's last analysis gave ([KotlinStored]), kept beside its project in the running product's directory
 * (`.dittocode/cache/kotlin-marks`), so a file opened again shows its colours, hints and usage counts at once, before its
 * analysis, which a start with a cold compiler takes seconds over (docs/ide-performance.md). It is kept under a key of the
 * file's text and of the IDE's own code and Java, and shown for the same text whatever else of the module changed
 * meanwhile, as IntelliJ shows what it kept of a file's last highlighting: the analysis that follows replaces it. No
 * error is kept, which another file's change may have put right. One file for each source file, replaced whole each time.
 *
 * A mark's kind is kept by what its [HighlightKey] is (its name and fallback, or the keys it layers), never by its id:
 * ids are given in the order a process first asks for each key, so another process's ids name other keys or none.
 */
internal object StoredMarks {
    private const val FORMAT = 3

    // How a kept key is made again: by name and fallback, or from the keys it layers.
    private const val PLAIN = 0
    private const val LAYERED = 1
    private const val STACKED = 2

    /** Where the marks of [target], in the project at [root], are kept. */
    fun fileOf(root: Path, target: Path): Path =
        root.resolve(".${toolkit.files.Product.id}").resolve("cache").resolve("kotlin-marks").resolve(hex(digest(target.toAbsolutePath().normalize().toString().toByteArray())).take(32))

    /** The file of the project at [root] kept last, where one is and it is there still. */
    fun last(root: Path): Path? = runCatching { root.resolve(Files.readString(lastOf(root))).takeIf(Files::isRegularFile) }.getOrNull()

    /** Says [target] is the file of the project at [root] kept last. */
    fun lastIs(root: Path, target: Path) {
        val said = root.toAbsolutePath().normalize().relativize(target.toAbsolutePath().normalize()).joinToString("/")
        val at = lastOf(root)
        if (runCatching { Files.readString(at) }.getOrNull() != said) Files.writeString(at, said)
    }

    // Read by a program before it has the compiler (the editor's KotlinFollow.ready).
    private fun lastOf(root: Path): Path = root.resolve(".${toolkit.files.Product.id}").resolve(KotlinCaches.LAST)

    /** The key of what is kept of [target] as [text]. */
    fun key(target: Path, text: String): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("format $FORMAT".toByteArray())
        digest.update(code)
        digest.update(digest(target.toAbsolutePath().normalize().toString().toByteArray()))
        digest.update(digest(text.toByteArray()))
        return digest.digest()
    }

    /**
     * What is kept at [file] under [key], each mark's kind as this process's [HighlightKey] id; null where nothing is,
     * or it is of another text.
     */
    fun read(file: Path, key: ByteArray): KotlinStored? = runCatching {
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
            val lines = List(input.readInt()) {
                val size = input.readInt()
                if (size < 0) null else IntArray(size) { input.readInt() }.also { line ->
                    for (i in 2 until line.size step 3) line[i] = keys[line[i]].id
                }
            }
            val hints = List(input.readInt()) { KotlinHint(input.readInt(), input.readUTF()) }
            val counts = input.readInt().takeIf { it >= 0 }?.let { size -> List(size) { KotlinUsageCount(input.readInt(), input.readInt(), input.readInt()) } }
            KotlinStored(KotlinLines(lines), hints, counts)
        }
    }.getOrNull()

    /**
     * Keeps [stored] (its lines' `[start, end, key id]` triples, each id naming a key by [keyOf]) at [file] under [key],
     * replacing what was there whole: a reader sees the old or the new.
     */
    fun write(file: Path, key: ByteArray, stored: KotlinStored, keyOf: (Int) -> HighlightKey = HighlightKey::byId) {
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
                val placed = stored.lines.lines.map { line -> line?.copyOf()?.also { for (i in 2 until it.size step 3) it[i] = place(keyOf(it[i])) } }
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
                output.writeInt(stored.hints.size)
                for (hint in stored.hints) { output.writeInt(hint.offset); output.writeUTF(hint.text) }
                output.writeInt(stored.counts?.size ?: -1)
                stored.counts?.forEach { output.writeInt(it.start); output.writeInt(it.name); output.writeInt(it.count) }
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
        for (file in files) stamp(file) { digest.update(it.toByteArray()); digest.update(0) }
        digest.digest()
    }

    /** Gives [add] [file]'s path, size and modified time; for a directory, each of the files in it, in order. */
    private fun stamp(file: File, add: (String) -> Unit) {
        if (file.isDirectory) {
            add("directory ${file.path}")
            Files.walk(file.toPath()).use { paths ->
                paths.filter { Files.isRegularFile(it) }.sorted().forEach { add("$it ${Files.size(it)} ${Files.getLastModifiedTime(it).toMillis()}") }
            }
        } else add("${file.path} ${if (file.isFile) "${file.length()} ${file.lastModified()}" else "none"}")
    }

    private fun digest(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}
