package ditto.ide.code.kotlin

import ditto.ide.services.KotlinChecks
import ditto.ide.services.Problem
import ditto.ide.services.SourceFile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * [KotlinChecks] in the JVM: the files checked as one module, as the compiler compiles it ([KotlinAnalysis.checkModule]).
 * What a native host's code editor reaches through its module bridge (KotlinChecksCodec.part); an analysis is kept while
 * the class path stays the same, as its sessions over the libraries are the costly part.
 */
class JvmKotlinChecks : KotlinChecks {
    private var analysis: KotlinAnalysis? = null
    private var classpathOf: List<String>? = null
    private val one = Mutex()

    override suspend fun check(classpath: List<String>, files: List<SourceFile>): List<List<Problem>> = one.withLock {
        val analysis = analysis.takeIf { classpathOf == classpath } ?: KotlinAnalysis(classpath.map(::File)).also {
            analysis?.close()
            analysis = it
            classpathOf = classpath
        }
        analysis.checkModule(files.map { KotlinAnalysis.Source(it.name, it.text) }).map { diagnostics ->
            diagnostics.map { Problem(it.name, it.severity.name, it.ranges.firstOrNull()?.startOffset ?: 0, it.ranges.lastOrNull()?.endOffset ?: 0, it.message) }
        }
    }
}
