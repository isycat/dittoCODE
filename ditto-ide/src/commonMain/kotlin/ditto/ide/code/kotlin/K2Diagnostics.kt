package ditto.ide.code.kotlin

import ditto.ide.CodeIntelligence
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.AsyncDiagnostics
import ditto.ide.code.CodeMark
import ditto.ide.code.Place
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One standalone Kotlin source module, in memory. Paths identify buffers, never files to open. */
data class K2Source(val path: String, val text: String)

data class K2Diagnostic(
    val file: Int, val name: String, val error: Boolean,
    val start: Int, val end: Int, val message: String,
)

/** One session per library configuration. Share between tabs checking the same set of buffers. */
class K2Diagnostics(private val analyse: suspend (List<K2Source>) -> List<K2Diagnostic>) {
    private val lock = Mutex()
    private var previous = emptyList<K2Source>()
    private var result = emptyList<K2Diagnostic>()

    suspend fun check(files: List<K2Source>): List<K2Diagnostic> {
        val snapshot = files.toList()
        return lock.withLock {
            currentCoroutineContext().ensureActive()
            if (snapshot != previous) {
                require(snapshot.map { it.path }.toSet().size == snapshot.size)
                val found = if (snapshot.isEmpty()) emptyList() else analyse(snapshot)
                currentCoroutineContext().ensureActive()
                for (d in found) {
                    require(d.start >= 0 && d.end in d.start..snapshot[d.file].text.length)
                }
                previous = snapshot
                result = found.toList()
            }
            result.toList()
        }
    }

    /** Keep completion and hover available while the compiler checks an embedded editor. */
    fun forEditor(path: String, assistance: CodeIntelligence): CodeIntelligence =
        forEditor(assistance, { null }) { text -> listOf(K2Source(path, text)) to 0 }

    fun forDocument(document: CodeDocument, documents: CodeDocuments, assistance: CodeIntelligence): CodeIntelligence {
        fun buffers() = documents.documents.filter { it.name.endsWith(".kt") }.let {
            if (document in it) it else it + document
        }
        return forEditor(assistance, { buffers().map { it.file to it.editor.revision } }) { text ->
            val open = buffers()
            open.map { K2Source(it.file.text, if (it === document) text else it.editor.text) } to open.indexOf(document)
        }
    }

    private fun forEditor(
        assistance: CodeIntelligence, revisions: () -> Any?, sources: (String) -> Pair<List<K2Source>, Int>,
    ): CodeIntelligence =
        object : CodeIntelligence by assistance, AsyncDiagnostics {
            override fun dependencies() = revisions()

            override suspend fun diagnostics(text: String): List<CodeMark> {
                val (buffers, index) = sources(text)
                val found = check(buffers).filter { it.file == index }
                if (found.isEmpty()) return emptyList()
                val starts = mutableListOf(0)
                text.forEachIndexed { index, c -> if (c == '\n') starts.add(index + 1) }
                fun place(offset: Int): Place {
                    val hit = starts.binarySearch(offset)
                    val line = if (hit < 0) -hit - 2 else hit
                    return Place(line, offset - starts[line])
                }
                return found.map { CodeMark(place(it.start), place(it.end), it.error, it.message) }
            }
        }
}

/** Available when the embedding program provides the native compiler or the browser runtime. */
expect fun standaloneK2(): K2Diagnostics?
