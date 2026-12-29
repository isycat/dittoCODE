package ditto.ide.code.kotlin

import org.jetbrains.kotlin.config.LanguageFeature
import java.io.File

/**
 * Pool of [KotlinAnalysis] instances for tests that share an immutable classpath and language feature set: starting
 * the compiler environment is most of a small test's processor cost, whereas each [KotlinAnalysis.analyse] call creates
 * a fresh source session over the kept libraries. At most one instance per concurrent test thread is created per key,
 * and every pooled instance is closed on JVM exit.
 */
internal object SharedTestAnalysis {
    private data class Key(val classpath: List<String>, val features: Set<LanguageFeature>)

    private val idle = HashMap<Key, ArrayDeque<KotlinAnalysis>>()
    private val created = ArrayList<KotlinAnalysis>()

    init {
        Runtime.getRuntime().addShutdownHook(Thread {
            synchronized(idle) {
                for (analysis in created) runCatching { analysis.close() }
                created.clear()
                idle.clear()
            }
        })
    }

    fun <T> use(classpath: List<File>, features: Set<LanguageFeature> = emptySet(), body: (KotlinAnalysis) -> T): T {
        val key = Key(classpath.map { it.absolutePath }, features)
        val analysis = synchronized(idle) {
            idle[key]?.removeLastOrNull() ?: KotlinAnalysis(classpath, features).also { created += it }
        }
        return try {
            body(analysis)
        } finally {
            synchronized(idle) {
                idle.getOrPut(key) { ArrayDeque() }.addLast(analysis)
            }
        }
    }
}
