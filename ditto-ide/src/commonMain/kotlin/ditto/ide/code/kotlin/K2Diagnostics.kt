package ditto.ide.code.kotlin

import ditto.ide.CodeIntelligence
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.AsyncAssistance
import ditto.ide.AsyncDiagnostics
import ditto.ide.CodeOffer
import ditto.ide.code.CodeMark
import ditto.ide.code.Place
import ditto.ide.ioDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One standalone Kotlin source module, in memory. Paths identify buffers, never files to open. */
data class K2Source(val path: String, val text: String)

data class K2Diagnostic(
    val file: Int, val name: String, val error: Boolean,
    val start: Int, val end: Int, val message: String,
)

/** What a compiler that stays running tells of [K2Source]s beside their problems. A source is named by its index. */
interface K2Assistance {
    /** The problems of one source alone, the others read for what it uses of them. */
    suspend fun check(files: List<K2Source>, file: Int): List<K2Diagnostic>

    /** The offers for the word typed from [start] to [end]. */
    suspend fun complete(files: List<K2Source>, file: Int, start: Int, end: Int): List<CodeOffer>

    /** What the name at [offset] stands for, as shown when the pointer rests on it; null for none. */
    suspend fun describe(files: List<K2Source>, file: Int, offset: Int): String?
}

/** One session per library configuration. Share between tabs checking the same set of buffers. */
class K2Diagnostics(private val compiler: K2Assistance? = null, private val analyse: suspend (List<K2Source>) -> List<K2Diagnostic>) {
    private val lock = Mutex()

    /** Whether the compiler has answered: until then it is starting, or failing. */
    private var answered = false
    private var previous = emptyList<K2Source>()
    private var result = emptyList<K2Diagnostic>()

    /** Of the sources last checked one by one ([checkOne]), the problems of those asked for, by their index. */
    private var single = emptyList<K2Source>()
    private val singles = HashMap<Int, List<K2Diagnostic>>()

    suspend fun check(files: List<K2Source>): List<K2Diagnostic> {
        val snapshot = files.toList()
        return lock.withLock {
            currentCoroutineContext().ensureActive()
            if (snapshot != previous) {
                val found = if (snapshot.isEmpty()) emptyList() else checked(snapshot) { analyse(snapshot) }
                answered = snapshot.isNotEmpty() || answered
                previous = snapshot
                result = found.toList()
            }
            result.toList()
        }
    }

    /** The problems of [files]' [file], without checking the others where the compiler can: it is the one shown. */
    private suspend fun checkOne(files: List<K2Source>, file: Int): List<K2Diagnostic> {
        val compiler = compiler ?: return check(files).filter { it.file == file }
        return lock.withLock {
            currentCoroutineContext().ensureActive()
            if (files != single) {
                singles.clear()
                single = files
            }
            singles[file] ?: checked(files) { compiler.check(files, file) }.also {
                singles[file] = it
                answered = true
            }
        }
    }

    private suspend fun checked(files: List<K2Source>, ask: suspend () -> List<K2Diagnostic>): List<K2Diagnostic> {
        require(files.map { it.path }.toSet().size == files.size)
        val found = ask()
        currentCoroutineContext().ensureActive()
        for (d in found) require(d.start >= 0 && d.end in d.start..files[d.file].text.length)
        return found
    }

    /**
     * An embedded editor's code checked by the compiler; its offers and hover too, where the compiler stays running,
     * [assistance]'s until it has started.
     */
    fun forEditor(path: String, assistance: CodeIntelligence): CodeIntelligence =
        forEditor(assistance, { null }) { text -> listOf(K2Source(path, text)) to 0 }

    fun forDocument(document: CodeDocument, documents: CodeDocuments, assistance: CodeIntelligence): CodeIntelligence {
        fun buffers() = documents.documents.filter { it.name.endsWith(".kt") }.let {
            if (document in it) it else it + document
        }
        val neighbours = KotlinNeighbours()
        return forEditor(assistance, { buffers().map { it.file to it.editor.revision } }) { text ->
            val open = buffers()
            val sources = open.map { K2Source(it.file.text, if (it === document) text else it.editor.text) }
            val names = sources.mapTo(HashSet()) { it.path }
            val (file, directory) = document.file to documents.host.sourceDirectory
            // One no file is made of yet has none beside it.
            val closed = if (document.untitled) emptyList() else withContext(ioDispatcher) { neighbours.of(file, directory) }
            sources + closed.filter { it.path !in names } to open.indexOf(document)
        }
    }

    private fun forEditor(
        assistance: CodeIntelligence, revisions: () -> Any?, sources: suspend (String) -> Pair<List<K2Source>, Int>,
    ): CodeIntelligence {
        val checked = Checked(assistance, revisions, sources)
        return if (compiler == null) checked else Assisted(checked, compiler, sources)
    }

    private inner class Checked(
        assistance: CodeIntelligence, private val revisions: () -> Any?, private val sources: suspend (String) -> Pair<List<K2Source>, Int>,
    ) : CodeIntelligence by assistance, AsyncDiagnostics {
        override fun dependencies() = revisions()

        override suspend fun diagnostics(text: String): List<CodeMark> {
            val (buffers, index) = sources(text)
            val found = checkOne(buffers, index)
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

    private inner class Assisted(
        checked: Checked, private val compiler: K2Assistance, private val sources: suspend (String) -> Pair<List<K2Source>, Int>,
    ) : CodeIntelligence by checked, AsyncDiagnostics by checked, AsyncAssistance {
        override val answers get() = answered

        override suspend fun offers(text: String, wordStart: Int, offset: Int): List<CodeOffer> {
            val (buffers, index) = sources(text)
            return compiler.complete(buffers, index, wordStart, offset).also { answered = true }
        }

        override suspend fun describe(text: String, offset: Int): String? {
            val (buffers, index) = sources(text)
            return compiler.describe(buffers, index, offset).also { answered = true }
        }
    }
}

/** Available when the embedding program provides the native compiler or the browser runtime. */
expect fun standaloneK2(): K2Diagnostics?
