package ditto.ide.code.kotlin

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCalls
import com.isycat.editormodule.services.ServiceCodec
import com.isycat.editormodule.services.call
import ditto.ide.code.HighlightKey

/**
 * Kotlin as the Kotlin compiler analyses it, where the compiler runs: in the JVM. The JVM program calls it directly; a
 * native program through the module bridge, in the JVM it starts beside its first frame. Each document an editor
 * follows has an id its caller gives, which later calls about its last analysis name, until [forget].
 */
interface KotlinAnalyses {
    /** Makes ready what [file] is analysed with (the compiler, its libraries), as a program opens with it. */
    suspend fun prepare(file: String, sourceDirectory: String?)

    /**
     * Document [document], the file [file] as [text], analysed among the Kotlin sources under [sourceDirectory], [open]
     * standing for what the module's open files hold: its colours, problems and hints. Kept as the document's last
     * analysis. Cancelled, it stops.
     */
    suspend fun colour(document: Long, file: String, text: String, sourceDirectory: String?, open: List<OpenText>): KotlinAnalysed

    /** The colours kept on disk of [file] as [text] with these inputs (StoredMarks); null where none are. */
    suspend fun storedLines(file: String, text: String, sourceDirectory: String?, open: List<OpenText>): KotlinLines?

    /** Whether what is read of document [document]'s build now differs from what its last analysis was made with. */
    suspend fun buildChanged(document: Long): Boolean

    /** Returns once any build was read anew after [revision] (0 at first): the revision read then. */
    suspend fun buildRead(revision: Long): Long

    /** Document [document] is no longer followed: what was kept of it is freed. */
    suspend fun forget(document: Long)

    /**
     * The extensions, lower case, of the files a module's Kotlin is read with beside `.kt`: the declarations of the
     * Kotlin dialects here (KotlinDialect).
     */
    suspend fun declarationExtensions(): List<String>
}

/** A file open in an editor, with its text as it stands, unsaved edits included. */
class OpenText(val file: String, val text: String)

/** Colours by line, as [ditto.ide.code.CodeEditor.mark] takes them: `[start, end, key id]` triples, null for none. */
class KotlinLines(val lines: List<IntArray?>)

/** What an analysis gives an editor: its colours, its problems, and the parameters' names and types to draw. */
class KotlinAnalysed(val lines: KotlinLines, val problems: List<KotlinProblem>, val hints: List<KotlinHint>)

/** A compiler's error or warning: from [start] to [end] of the text analysed, painted with [key] where coloured by keys. */
class KotlinProblem(val start: Int, val end: Int, val error: Boolean, val message: String, val key: HighlightKey?)

/** A parameter's name or a type to draw before [offset] of the text analysed. */
class KotlinHint(val offset: Int, val text: String)

/**
 * [KotlinAnalyses]' calls as messages. A [HighlightKey]'s id is its own runtime's, so keys cross as what they are made
 * of (name, fallback, layers), once each per message, and are made again on the other side.
 */
object KotlinAnalysesCodec : ServiceCodec<KotlinAnalyses> {
    override val id = "ditto.ide.code.kotlin.KotlinAnalyses"
    override val version = 1

    /** The JVM's implementation, with [classPath] (ditto-ide's jars and theirs). */
    const val IMPLEMENTATION = "ditto.ide.code.kotlin.JvmKotlinAnalyses"

    private const val PREPARE = 0
    private const val COLOUR = 1
    private const val STORED = 2
    private const val BUILD_CHANGED = 3
    private const val BUILD_READ = 4
    private const val FORGET = 5
    private const val DECLARATION_EXTENSIONS = 6

    override fun client(calls: ServiceCalls): KotlinAnalyses = object : KotlinAnalyses {
        override suspend fun prepare(file: String, sourceDirectory: String?) =
            calls.call(PREPARE, { string(file); optional(sourceDirectory) }) { }

        override suspend fun colour(document: Long, file: String, text: String, sourceDirectory: String?, open: List<OpenText>) =
            calls.call(COLOUR, { long(document); string(file); string(text); optional(sourceDirectory); open(open) }) { colours() }

        override suspend fun storedLines(file: String, text: String, sourceDirectory: String?, open: List<OpenText>) =
            calls.call(STORED, { string(file); string(text); optional(sourceDirectory); open(open) }) { if (boolean()) Keys.read(this).let { lines(it) } else null }

        override suspend fun buildChanged(document: Long) = calls.call(BUILD_CHANGED, { long(document) }) { boolean() }

        override suspend fun buildRead(revision: Long) = calls.call(BUILD_READ, { long(revision) }) { long() }

        override suspend fun forget(document: Long) = calls.call(FORGET, { long(document) }) { }

        override suspend fun declarationExtensions() = calls.call(DECLARATION_EXTENSIONS, { }) { list { string() } }
    }

    override suspend fun dispatch(service: KotlinAnalyses, method: Int, request: MessageReader, reply: MessageWriter) = when (method) {
        PREPARE -> service.prepare(request.string(), request.optional())
        COLOUR -> reply.colours(service.colour(request.long(), request.string(), request.string(), request.optional(), request.open()))
        STORED -> {
            val stored = service.storedLines(request.string(), request.string(), request.optional(), request.open())
            reply.boolean(stored != null)
            if (stored != null) {
                val keys = Keys()
                stored.lines.forEach { keys.addLine(it) }
                keys.write(reply)
                reply.lines(stored, keys)
            }
            Unit
        }
        BUILD_CHANGED -> reply.boolean(service.buildChanged(request.long()))
        BUILD_READ -> reply.long(service.buildRead(request.long()))
        FORGET -> service.forget(request.long())
        DECLARATION_EXTENSIONS -> reply.list(service.declarationExtensions()) { string(it) }
        else -> error("$id has no call $method")
    }

    private fun MessageWriter.optional(text: String?) {
        boolean(text != null)
        if (text != null) string(text)
    }

    private fun MessageReader.optional(): String? = if (boolean()) string() else null

    private fun MessageWriter.open(open: List<OpenText>) = list(open) { string(it.file); string(it.text) }

    private fun MessageReader.open(): List<OpenText> = list { OpenText(string(), string()) }

    private fun MessageWriter.colours(colours: KotlinAnalysed) {
        val keys = Keys()
        colours.lines.lines.forEach { keys.addLine(it) }
        colours.problems.forEach { problem -> problem.key?.let(keys::add) }
        keys.write(this)
        lines(colours.lines, keys)
        list(colours.problems) { problem ->
            int(problem.start)
            int(problem.end)
            boolean(problem.error)
            string(problem.message)
            int(problem.key?.let(keys::indexOf) ?: -1)
        }
        list(colours.hints) { int(it.offset); string(it.text) }
    }

    private fun MessageReader.colours(): KotlinAnalysed {
        val keys = Keys.read(this)
        val lines = lines(keys)
        val problems = list { KotlinProblem(int(), int(), boolean(), string(), int().let { if (it < 0) null else keys[it] }) }
        val hints = list { KotlinHint(int(), string()) }
        return KotlinAnalysed(lines, problems, hints)
    }

    /** Lines whose key ids are written as indices in [keys]. */
    private fun MessageWriter.lines(lines: KotlinLines, keys: Keys) = list(lines.lines) { line ->
        boolean(line != null)
        if (line != null) list(line.indices.toList()) { i -> int(if (i % 3 == 2) keys.indexOf(HighlightKey.byId(line[i])) else line[i]) }
    }

    private fun MessageReader.lines(keys: List<HighlightKey>): KotlinLines = KotlinLines(
        list {
            if (!boolean()) null
            else {
                val values = list { int() }
                IntArray(values.size) { i -> if (i % 3 == 2) keys[values[i]].id else values[i] }
            }
        },
    )

    /** The keys a message names, each after the keys it is made of (its fallback, its layers), so each is made in order. */
    private class Keys {
        private val order = ArrayList<HighlightKey>()
        private val index = HashMap<HighlightKey, Int>()

        fun addLine(line: IntArray?) {
            if (line == null) return
            var i = 2
            while (i < line.size) {
                add(HighlightKey.byId(line[i]))
                i += 3
            }
        }

        fun add(key: HighlightKey) {
            if (key in index) return
            key.fallback?.let(::add)
            key.layers?.forEach(::add)
            index[key] = order.size
            order += key
        }

        fun indexOf(key: HighlightKey): Int = index.getValue(key)

        fun write(writer: MessageWriter) = writer.list(order) { key ->
            val layers = key.layers
            string(key.name)
            int(if (layers == null) 0 else if (key.stacked) 2 else 1)
            if (layers != null) list(layers) { int(indexOf(it)) }
            else int(key.fallback?.let(::indexOf) ?: -1)
        }

        companion object {
            /** The keys a message names, made here in its order. */
            fun read(reader: MessageReader): List<HighlightKey> {
                val made = ArrayList<HighlightKey>()
                reader.list {
                    val name = string()
                    made += when (int()) {
                        0 -> int().let { fallback -> HighlightKey.of(name, if (fallback < 0) null else made[fallback]) }
                        1 -> list { made[int()] }.let { HighlightKey.layered(*it.toTypedArray()) }
                        else -> list { made[int()] }.let { HighlightKey.stacked(*it.toTypedArray()) }
                    }
                }
                return made
            }
        }
    }
}
