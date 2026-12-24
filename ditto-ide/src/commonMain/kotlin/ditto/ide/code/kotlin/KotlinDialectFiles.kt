package ditto.ide.code.kotlin

import kotlin.concurrent.Volatile

/**
 * The files of a language written in Kotlin's grammar under [extensions] of its own (without the dot, `msl`), shown as
 * [displayName] (`MSL`) where a file's language is named. A program gives those it brings as it starts ([install]), on
 * every platform: their files then open as Kotlin, coloured, commented and typed as it is.
 *
 * What the Kotlin compiler says of them (problems, hints, completion) takes the dialect itself (`KotlinDialect`) on the
 * class path of the JVM the analysis runs in: the program's own, or the one a native program carries. The JVM program
 * finds those by itself, and may be given the same dialects here too. Where no such JVM is, their files have no analysis.
 */
class KotlinDialectFiles(val displayName: String, vararg extensions: String) {
    val extensions: List<String> = extensions.map { it.lowercase() }

    init {
        require(this.extensions.isNotEmpty() && this.extensions.none { it.isEmpty() || '.' in it }) { "a dialect's extensions are given without a dot: ${this.extensions}" }
    }

    companion object {
        /** The dialects given, in place of any given before. */
        @Volatile
        var all: List<KotlinDialectFiles> = emptyList()
            private set

        /** Gives the editor [dialects], all there are: before their files open. */
        fun install(dialects: List<KotlinDialectFiles>) {
            all = dialects.toList()
        }

        /** The dialect given whose files are named like [name] (`Blur.msl`); null for none, and for Kotlin's own files. */
        fun of(name: String): KotlinDialectFiles? {
            val extension = name.substringAfterLast('.', "").lowercase()
            if (extension == "kt" || extension == "kts") return null
            return all.firstOrNull { extension in it.extensions }
        }
    }
}
