package ditto.ide.code.kotlin

import ditto.ide.gradle.GradleModel
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.serialization.json.*
import org.jetbrains.kotlin.KtPsiSourceElement
import org.jetbrains.kotlin.fir.analysis.diagnostics.FirDiagnosticRenderers
import org.jetbrains.kotlin.psi.KtDeclaration

/**
 * Entry point inside OpenJDK/Wasm. No disk project or network, just the page's in-memory buffers. Its arguments are the
 * libraries, and a `.txt` of the classes the compiler loads as it starts (scripts/k2/browser.py), which are read ahead.
 */
object BrowserK2 {
    /** Threads reading classes ahead of the compiler's own. More made it no faster on 4 processors. */
    private const val READERS = 2
    private const val CLASSES_AT_ONCE = 16

    @JvmStatic
    fun main(args: Array<String>) {
        val (classes, libraries) = args.map(::File).partition { it.extension == "txt" }
        classes.forEach(::readAhead)
        K2Session(libraries).use { session ->
            val input = System.`in`.bufferedReader(Charsets.UTF_8)
            while (true) println("K2 " + session.answer(input.readLine() ?: break))
        }
    }

    /**
     * Loads the classes [list] names, in its order, beside the compiler as it starts: this JVM only interprets, and
     * loading them was a third of its start. None is initialised, so nothing of the compiler runs off its own thread.
     */
    private fun readAhead(list: File) {
        val names = list.readLines()
        val next = AtomicInteger()
        repeat(READERS) {
            thread(isDaemon = true, name = "Classes read ahead") {
                while (true) {
                    val from = next.getAndAdd(CLASSES_AT_ONCE)
                    if (from >= names.size) break
                    for (name in names.subList(from, minOf(from + CLASSES_AT_ONCE, names.size))) {
                        // One that is missing is only not read ahead: the compiler says so itself where it needs it.
                        try {
                            Class.forName(name, false, BrowserK2::class.java.classLoader)
                        } catch (_: ClassNotFoundException) {
                        } catch (_: LinkageError) {
                        }
                    }
                }
            }
        }
    }
}

/**
 * Answers a page's requests, each a line of JSON, over [libraries] (klibs of Kotlin/Wasm for JS): `[what, sources, ...]`,
 * where a source is `[path, text]` and `what` is
 * `check`: every source's problems;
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
            "check" -> check(files)
            "complete" -> complete(files, number(2), number(3), number(4))
            "describe" -> buildJsonArray { add(describe(files, number(2), number(3))) }
            else -> error("No request $what")
        }.toString()
    } catch (failure: Exception) {
        JsonPrimitive(failure.javaClass.name).toString()
    }

    // Named by their place: two buffers may have one file name.
    private fun source(index: Int, text: String) = KotlinAnalysis.Source("Buffer$index.kt", text)

    private fun check(files: List<Pair<String, String>>) = buildJsonArray {
        analysis.checkModule(files.mapIndexed { i, (_, text) -> source(i, text) }, includeSyntax = true).forEachIndexed { index, problems ->
            for (problem in problems) addJsonArray {
                add(index)
                add(problem.name)
                add(problem.severity.name == "ERROR")
                add(problem.ranges.firstOrNull()?.startOffset ?: 0)
                add(problem.ranges.lastOrNull()?.endOffset ?: 0)
                add(problem.message)
            }
        }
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
