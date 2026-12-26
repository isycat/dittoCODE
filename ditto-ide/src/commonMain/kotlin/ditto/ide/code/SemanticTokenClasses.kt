package ditto.ide.code

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * What an analysis says a stretch of code is, as the Language Server Protocol's semantic tokens say it: its [type]
 * (`function`, `macro`), its [modifiers] (`mutable`, `library`), in [language]. A theme gives each class its style.
 */
class SemanticTokenClass internal constructor(val id: Int, val language: String, val type: String, val modifiers: List<String>)

/**
 * The semantic token classes, each with a number of its own, so an analysis' marks are `[start, end, class id]` as
 * other marks are, the same under every theme ([CodeEditor.markSemantic]).
 */
object SemanticTokenClasses {
    private val lock = SynchronizedObject()
    private val byKey = HashMap<String, SemanticTokenClass>()
    private val byId = ArrayList<SemanticTokenClass>()

    /** The class of a [type] with [modifiers] (in any order) in [language]. */
    fun of(language: String, type: String, modifiers: List<String>): SemanticTokenClass {
        val sorted = modifiers.distinct().sorted()
        val key = "$language:$type." + sorted.joinToString(".")
        return synchronized(lock) {
            byKey.getOrPut(key) { SemanticTokenClass(byId.size, language, type, sorted).also { byId += it } }
        }
    }

    /** Code that does nothing, as VS Code calls it, which a theme fades whatever else it is: no server's token. */
    val UNNECESSARY = of("", "ditto.unnecessary", emptyList())

    /** The class numbered [id]. */
    fun byId(id: Int): SemanticTokenClass = synchronized(lock) { byId[id] }
}
