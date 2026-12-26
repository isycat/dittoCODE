package ditto.ide.code.kotlin

import com.isycat.editormodule.services.MessageReader
import com.isycat.editormodule.services.MessageWriter
import com.isycat.editormodule.services.ServiceCalls
import com.isycat.editormodule.services.ServiceCodec
import com.isycat.editormodule.services.call

/** A declaration of a project's Kotlin, for Go to Symbol: its file, [name], [kind], what holds it, and where its name is. */
class KotlinDeclared(val file: String, val name: String, val kind: KotlinSymbolKind, val container: String?, val line: Int, val column: Int)

/**
 * The declarations of a project's Kotlin as a service, for the native program, which reads them in the JVM it starts
 * inside itself (Kotlin's parser), as the JVM program reads them.
 */
interface KotlinSymbolsService {
    /** Starts reading [root]'s Kotlin files that are new or changed, where it is not being read already. */
    suspend fun read(root: String)

    /**
     * Waits until more of [root] has been read than [seen] counts; the count then. In a page, whose one thread there reads
     * only while it is asked, it reads on for a moment, and answers [seen] once all is read.
     */
    suspend fun next(root: String, seen: Long): Long

    /** The declarations read of [root] whose names [pattern] matches (SymbolMatch). */
    suspend fun find(root: String, pattern: String): List<KotlinDeclared>
}

/** [KotlinSymbolsService]'s calls as messages. */
object KotlinSymbolsCodec : ServiceCodec<KotlinSymbolsService> {
    override val id = "ditto.ide.code.kotlin.KotlinSymbolsService"
    override val version = 1

    /** The JVM's implementation. */
    const val IMPLEMENTATION = "ditto.ide.code.kotlin.JvmKotlinSymbols"

    private const val READ = 0
    private const val NEXT = 1
    private const val FIND = 2

    override fun client(calls: ServiceCalls): KotlinSymbolsService = object : KotlinSymbolsService {
        override suspend fun read(root: String) = calls.call(READ, { string(root) }) { }

        override suspend fun next(root: String, seen: Long) = calls.call(NEXT, { string(root); long(seen) }) { long() }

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
        NEXT -> reply.long(service.next(request.string(), request.long()))
        FIND -> reply.list(service.find(request.string(), request.string())) {
            string(it.file); string(it.name); int(it.kind.ordinal)
            boolean(it.container != null)
            it.container?.let(::string)
            int(it.line); int(it.column)
        }
        else -> error("$id has no call $method")
    }
}
