package ditto.ide

import ditto.ide.code.Place
import ditto.ide.code.kotlin.KotlinSymbolsCodec
import ditto.ide.code.kotlin.PageKotlin
import ditto.ide.code.kotlin.PageWorker
import ditto.ide.code.kotlin.kotlinInPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import toolkit.files.FilePath

/** The declarations of the project in [root] for Go to Symbol in a page: its Kotlin, as the page's worker reads it. */
internal class ProjectSymbols private constructor(private val root: FilePath) : SymbolSource {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val counted = MutableStateFlow(0)
    override val changes: StateFlow<Int> = counted
    private var reading: Job? = null

    override fun refresh() {
        if (reading?.isActive == true) return
        reading = scope.launch {
            service.read(root.text)
            // The worker reads while it is asked to: until it has no more.
            var seen = 0L
            while (true) {
                val now = service.next(root.text, seen)
                counted.value++
                if (now == seen) break
                seen = now
            }
        }
    }

    override fun find(pattern: String): Flow<List<CodeSymbol>> = flow {
        emit(service.find(root.text, pattern).map { declared ->
            val (mark, tint) = KotlinCompletion.mark(declared.kind)
            CodeSymbol(declared.name, mark, tint, declared.container, FilePath.of(declared.file), Place(declared.line, declared.column))
        })
    }

    companion object {
        private val service by lazy { KotlinSymbolsCodec.client(PageWorker.service(PageKotlin.SYMBOLS)) }
        private val sources = HashMap<FilePath, ProjectSymbols>()

        /** The one for [root]'s project; null where the page has no Kotlin analysis. */
        fun of(root: FilePath): ProjectSymbols? = if (kotlinInPage) sources.getOrPut(root) { ProjectSymbols(root) } else null
    }
}
