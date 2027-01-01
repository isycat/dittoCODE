package ditto.ide.code

import kotlin.concurrent.Volatile
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * A kind of text a theme colours, named as JetBrains IDEs name theirs, so their schemes import as they are: a
 * language's own (`KOTLIN_KEYWORD`) falls back to a general one (`DEFAULT_KEYWORD`) where a theme says nothing of it.
 * Keys are made once each ([of]) and compared by identity; each has a small [id] that styles are looked up by.
 */
class HighlightKey private constructor(val name: String, val fallback: HighlightKey?, val id: Int, val layers: List<HighlightKey>? = null, val stacked: Boolean = false) {
    override fun toString(): String = name

    companion object {
        private val byName = SharedMap<String, HighlightKey>()
        private val lock = SynchronizedObject()

        // Keys by id, grown under the lock into a new array each time, so reading one takes no lock.
        @Volatile
        private var keys = arrayOfNulls<HighlightKey>(256)

        @Volatile
        private var made = 0

        private fun make(name: String, fallback: HighlightKey?, layers: List<HighlightKey>? = null, stacked: Boolean = false): HighlightKey {
            val key = HighlightKey(name, fallback, made, layers, stacked)
            if (made == keys.size) keys = keys.copyOf(made * 2)
            keys[made] = key
            made++
            return key
        }

        /** The key [name], made with [fallback] the first time it is asked for. */
        fun of(name: String, fallback: HighlightKey? = null): HighlightKey = byName[name] ?: synchronized(lock) {
            byName.getOrPut(name) { make(name, fallback) }
        }

        /**
         * Text of several kinds at once, as JetBrains layers a KDoc tag over its comment, or what analysis finds over what
         * the lexer read: each layer's colours over those beneath it.
         */
        fun layered(vararg layers: HighlightKey): HighlightKey {
            val name = layers.joinToString("+") { it.name }
            return byName[name] ?: synchronized(lock) {
                byName.getOrPut(name) { make(name, null, layers.toList()) }
            }
        }

        /**
         * Highlights painted over each other in the editor, as IntelliJ's IterationState combines them: for each
         * attribute, the topmost layer that sets it, and the topmost non-plain font style (not combined).
         */
        fun stacked(vararg layers: HighlightKey): HighlightKey {
            val name = layers.joinToString("/") { it.name }
            return byName[name] ?: synchronized(lock) {
                byName.getOrPut(name) { make(name, null, layers.toList(), stacked = true) }
            }
        }

        /** The key named [name], if one was made. */
        fun named(name: String): HighlightKey? = byName[name]

        /** The key whose [id] is [id]. */
        fun byId(id: Int): HighlightKey = keys[id]!!

        /** How many keys there are, so styles can be held in an array by id. */
        val count: Int get() = made
    }
}
