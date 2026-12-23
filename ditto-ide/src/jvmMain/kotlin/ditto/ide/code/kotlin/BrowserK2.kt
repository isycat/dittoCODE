package ditto.ide.code.kotlin

import ditto.ide.gradle.GradleModel
import java.io.File
import kotlinx.serialization.json.*
import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.fir.analysis.diagnostics.FirDiagnosticRenderers
import org.jetbrains.kotlin.psi.KtDeclaration

/**
 * The page's compiler on a JVM, a request a line: what its WebAssembly (scripts/k2/browser.py) is compared with, and
 * what GraalVM's agent follows to find the reflection the compiler uses.
 */
object BrowserK2 {
    @JvmStatic
    fun main(args: Array<String>) {
        K2Session(args.map(::File)).use { session ->
            val input = System.`in`.bufferedReader(Charsets.UTF_8)
            while (true) println("K2 " + session.answer(input.readLine() ?: break))
        }
    }
}

/**
 * Answers a page's requests, each a line of JSON, over [libraries] (klibs of Kotlin/Wasm for JS): `[what, sources, ...]`,
 * where a source is `[path, text]` and `what` is
 * `check`: every source's problems, or with a source's index that one's alone;
 * `complete`, with a source's index and the typed word's start and end: the offers for it;
 * `describe`, with a source's index and an offset: what the name there stands for, or null.
 * What fails is answered with the failure's name, a string.
 */
internal class K2Session(libraries: List<File>) : AutoCloseable {
    private val analysis = KotlinAnalysis(libraries, platform = GradleModel.Platform(GradleModel.Platform.WASM, "js"))

    fun answer(line: String): String = try {
        val request = Json.parseToJsonElement(line).jsonArray
        val files = request[1].jsonArray.map { it.jsonArray[0].jsonPrimitive.content to it.jsonArray[1].jsonPrimitive.content }
        fun number(at: Int) = request[at].jsonPrimitive.int
        when (val what = request[0].jsonPrimitive.content) {
            "check" -> if (request.size > 2) checkOne(files, number(2)) else check(files)
            "complete" -> complete(files, number(2), number(3), number(4))
            "describe" -> buildJsonArray { add(describe(files, number(2), number(3))) }
            else -> error("No request $what")
        }.toString()
    } catch (failure: Throwable) {
        // Code nested deeper than the page's stack too: what was left half resolved is not kept.
        analysis.releaseModules(own = true)
        JsonPrimitive(failure.javaClass.name).toString()
    }

    // Named by their place: two buffers may have one file name.
    private fun source(index: Int, text: String) = KotlinAnalysis.Source("Buffer$index.kt", text)

    private fun check(files: List<Pair<String, String>>) = buildJsonArray {
        analysis.checkModule(files.mapIndexed { i, (_, text) -> source(i, text) }, includeSyntax = true)
            .forEachIndexed { index, problems -> for (problem in problems) add(told(index, problem)) }
    }

    private fun checkOne(files: List<Pair<String, String>>, index: Int) = buildJsonArray {
        val others = files.indices.filter { it != index }.map { source(it, files[it].second) }
        val resolved = analysis.analyse(source(index, files[index].second), others) ?: return@buildJsonArray
        for (problem in KotlinAnalysis.syntaxErrors(resolved.file) + resolved.diagnostics) add(told(index, problem))
    }

    private fun told(index: Int, problem: KotlinAnalysis.Diagnostic) = buildJsonArray {
        add(index)
        add(problem.name)
        add(problem.severity.name == "ERROR")
        add(problem.ranges.firstOrNull()?.startOffset ?: 0)
        add(problem.ranges.lastOrNull()?.endOffset ?: 0)
        add(problem.message)
    }

    private fun complete(files: List<Pair<String, String>>, index: Int, start: Int, end: Int) = buildJsonArray {
        val text = files[index].second
        val placed = source(index, text.substring(0, start) + KotlinCompletions.PLACEHOLDER + text.substring(end))
        val others = files.indices.filter { it != index }.map { source(it, files[it].second) }
        val resolved = analysis.analyse(placed, others, checks = false, passing = true, at = start) ?: return@buildJsonArray
        for (offer in KotlinCompletions.at(resolved, start, text.substring(start, end))) addJsonArray {
            add(offer.text)
            add(offer.kind.name)
            add(offer.detail)
            add(offer.insert)
            add(offer.caretAt)
        }
    }

    private fun describe(files: List<Pair<String, String>>, index: Int, offset: Int): String? {
        val resolved = analysis.analyseModule(files.mapIndexed { i, (_, text) -> source(i, text) }, bodies = { it == index })[index]
        val symbol = KotlinColours.symbolAt(resolved, offset) ?: return null
        val declaration = (symbol.source as? KtPsiSourceElement)?.psi as? KtDeclaration
            // A library's declaration, of which a klib holds no source.
            ?: return FirDiagnosticRenderers.SYMBOL.render(symbol)
        val file = declaration.containingKtFile
        val path = files[file.name.removePrefix("Buffer").removeSuffix(".kt").toInt()].first
        return KotlinDocumentation.of(declaration, symbol, path.substringAfterLast('/').substringAfterLast('\\'), file.packageFqName.asString())
    }

    override fun close() = analysis.close()
}
