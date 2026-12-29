package ditto.ide

import com.isycat.editormodule.services.ServiceCodec

/**
 * Where this program's Kotlin is read: Kotlin's own compiler and parser, ktlint and Gradle's models, which are Java's. The
 * code that answers is one, ditto-ide's on the JVM ([ServiceCodec]s name its services); only how it is reached differs: the
 * JVM program calls it, the native one asks the library it was compiled to or the JVM it carries, and a page asks its
 * worker. What is made of the answers is common code, so a feature is the same in every program.
 */
internal expect object AnalysisServices {
    /** Whether the program carries it: a page may be made without, and a native test's program is. */
    val available: Boolean

    /** Whether it reads builds and what they bring (libraries, Kotlin dialects): it starts Gradle, which a page can't. */
    val readsBuilds: Boolean

    /** The service [codec] speaks for, which on the JVM [implementation] is. Nothing starts before its first call. */
    fun <S : Any> of(codec: ServiceCodec<S>, implementation: String): S
}
