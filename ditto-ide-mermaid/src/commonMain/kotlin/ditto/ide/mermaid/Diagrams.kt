package ditto.ide.mermaid

import ditto.ide.ShippedFiles
import ditto.ide.script.ScriptEngine
import ditto.ide.script.ScriptException
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.time.TimeSource

/** What a diagram's text gave: its picture, or why there is none. */
internal sealed interface Diagram {
    class Drawn(val picture: SvgPicture) : Diagram

    /** Mermaid's own words, and the line of the text it stopped at (from 1). */
    class Failed(val message: String, val line: Int?) : Diagram
}

/**
 * Diagrams drawn from their texts by Mermaid (`mermaid.pack`, made by src/bundle) in a small JavaScript engine
 * ([ScriptEngine]), one after another and off the interface's thread; those drawn last are kept. Nothing is read before
 * the first is asked for.
 */
internal object Diagrams {
    private const val MILLISECONDS = 5000
    private const val KEPT = 64

    /** The colour of a link, as GitHub has it on a dark page and a light one. */
    private const val DARK_LINK = 0xFF4493F8.toInt()
    private const val LIGHT_LINK = 0xFF0969DA.toInt()

    private val thread = Dispatchers.Default.limitedParallelism(1)

    // Taken for as long as a diagram draws; [kept] has its own, so looking up what is drawn never waits.
    private val drawing = SynchronizedObject()
    private var engine: ScriptEngine? = null

    private val keeping = SynchronizedObject()
    private val kept = LinkedHashMap<Pair<String, Boolean>, Diagram>()

    /** Whether this program can draw them at all. */
    val available: Boolean get() = ScriptEngine.available

    /** [text]'s diagram if it is drawn already, for a [dark] page or a light one. */
    fun ready(text: String, dark: Boolean): Diagram? = synchronized(keeping) {
        val key = text to dark
        kept.remove(key)?.also { kept[key] = it }
    }

    suspend fun of(text: String, dark: Boolean): Diagram = ready(text, dark)
        ?: if (ScriptEngine.waits) withContext(thread) { drawn(text, dark) } else later.withLock { ready(text, dark) ?: keep(text, dark, draw(text, dark) { engine, given -> engine.answer("mermaid.js", "draw", given, MILLISECONDS) }) }

    // A page's engine answers later, so its diagrams are drawn one after another without a thread held.
    private val later = kotlinx.coroutines.sync.Mutex()

    /** Draws [texts]' diagrams here and now, as many as [milliseconds] are enough for; none where the engine cannot be waited for (a page's). */
    fun ahead(texts: List<String>, dark: Boolean, milliseconds: Int) {
        if (!ScriptEngine.waits) return
        val start = TimeSource.Monotonic.markNow()
        for (text in texts) {
            if (start.elapsedNow().inWholeMilliseconds >= milliseconds) return
            drawn(text, dark)
        }
    }

    private fun drawn(text: String, dark: Boolean): Diagram = synchronized(drawing) {
        ready(text, dark) ?: keep(text, dark, draw(text, dark) { engine, given -> engine.call("mermaid.js", "draw", given, MILLISECONDS) })
    }

    private fun keep(text: String, dark: Boolean, diagram: Diagram): Diagram = diagram.also {
        synchronized(keeping) {
            kept[text to dark] = diagram
            if (kept.size > KEPT) kept.remove(kept.keys.first())
        }
    }

    /** [text]'s diagram, [asked] of the engine: held for on a desktop, waited for in a page. */
    private inline fun draw(text: String, dark: Boolean, asked: (ScriptEngine, String) -> String): Diagram {
        val given = buildJsonObject {
            put("text", text)
            put("dark", dark)
            put("family", DiagramFont.measured)
        }
        return try {
            val engine = engine ?: ScriptEngine(checkNotNull(ShippedFiles.bytes("mermaid/mermaid.pack")) { "mermaid.pack is missing" }).also { engine = it }
            val answer = Json.parseToJsonElement(asked(engine, given.toString())).jsonObject
            answer.text("error")?.let { return Diagram.Failed(it, answer["line"]?.jsonPrimitive?.intOrNull) }
            Diagram.Drawn(SvgPainter(if (dark) DARK_LINK else LIGHT_LINK).paint(SvgReader(checkNotNull(answer.text("svg"))).read()))
        } catch (e: ScriptException) {
            // An engine that ran out of time or memory is done with.
            engine?.close()
            engine = null
            Diagram.Failed(if (e.timedOut) "The diagram takes too long to draw" else e.message.orEmpty(), null)
        } catch (e: IllegalArgumentException) {
            Diagram.Failed(e.message.orEmpty(), null)
        } catch (e: IllegalStateException) {
            Diagram.Failed(e.message.orEmpty(), null)
        }
    }

    private fun JsonObject.text(key: String): String? = get(key)?.jsonPrimitive?.contentOrNull
}
