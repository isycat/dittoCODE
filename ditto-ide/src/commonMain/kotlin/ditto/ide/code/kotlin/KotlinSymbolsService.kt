package ditto.ide.code.kotlin

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCalls
import com.isycat.editormodule.services.ServiceCodec
import com.isycat.editormodule.services.call

/** A declaration of a project's Kotlin, for Go to Symbol: its file, [name], [kind], what holds it, and where its name is. */
class KotlinDeclared(val file: String, val name: String, val kind: KotlinSymbolKind, val container: String?, val line: Int, val column: Int)

/** The declarations of a project's Kotlin as a service, read by Kotlin's parser where the program's analysis runs. */
interface KotlinSymbolsService {
    /** Begins reading [root]'s Kotlin files that are new or changed, which [readOn] does. */
    suspend fun read(root: String)

    /**
     * Reads on in [root] for a moment: whether there is more to read. Asked for again and again, so that what a file being
     * written needs comes between where one thread answers for both, as in a page.
     */
    suspend fun readOn(root: String): Boolean

    /** The declarations read of [root] whose names [pattern] matches (SymbolMatch). */
    suspend fun find(root: String, pattern: String): List<KotlinDeclared>
}

/** [KotlinSymbolsService]'s calls as messages. */
object KotlinSymbolsCodec : ServiceCodec<KotlinSymbolsService> {
    override val id = "ditto.ide.code.kotlin.KotlinSymbolsService"
    override val version = 2

    /** The JVM's implementation. */
    const val IMPLEMENTATION = "ditto.ide.code.kotlin.JvmKotlinSymbols"

    private const val READ = 0
    private const val READ_ON = 1
    private const val FIND = 2

    override fun client(calls: ServiceCalls): KotlinSymbolsService = object : KotlinSymbolsService {
        override suspend fun read(root: String) = calls.call(READ, { string(root) }) { }

        override suspend fun readOn(root: String) = calls.call(READ_ON, { string(root) }) { boolean() }

        override suspend fun find(root: String, pattern: String) = calls.call(FIND, { string(root); string(pattern) }) {
            list {
                val file = string()
                val name = string()
                val kind = KotlinSymbolKind.entries[int()]
                val container = if (boolean()) string() else null
                KotlinDeclared(file, name, kind, container, int(), int())
            }
        }
    }

    override suspend fun dispatch(service: KotlinSymbolsService, method: Int, request: MessageReader, reply: MessageWriter) = when (method) {
        READ -> service.read(request.string())
        READ_ON -> reply.boolean(service.readOn(request.string()))
        FIND -> reply.list(service.find(request.string(), request.string())) {
            string(it.file); string(it.name); int(it.kind.ordinal)
            boolean(it.container != null)
            it.container?.let(::string)
            int(it.line); int(it.column)
        }
        else -> error("$id has no call $method")
    }
}
