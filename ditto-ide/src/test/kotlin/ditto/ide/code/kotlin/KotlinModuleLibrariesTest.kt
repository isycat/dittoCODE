package ditto.ide.code.kotlin

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The libraries of the modules an analysed module compiles against: read in one session with the analysis' own, however
 * many modules with classpaths of their own it has (each its own session read the same libraries again: IDE-89), while
 * the analysed module's code sees its own classpath alone.
 */
class KotlinModuleLibrariesTest {
    private val jars = System.getProperty("java.class.path").split(File.pathSeparator).map(::File)
    private val stdlib = jars.first { it.name.matches(Regex("""kotlin-stdlib-\d.*\.jar""")) }
    private val coroutines = jars.first { it.name.matches(Regex("""kotlinx-coroutines-core-jvm-\d.*\.jar""")) }
    private val annotations = jars.first { it.name.matches(Regex("""annotations-\d.*\.jar""")) }

    @Test
    fun modulesShareOneLibrarySession() {
        KotlinAnalysis(listOf(stdlib, coroutines, annotations), moduleClasspath = listOf(stdlib)).use { analysis ->
            // Three projects, each with a classpath of its own.
            val modules = listOf(listOf(stdlib, coroutines, annotations), listOf(coroutines), listOf(stdlib, annotations)).mapIndexed { i, classpath ->
                KotlinAnalysis.Module("p$i", KotlinAnalysis.Module.Use.DEPENDENCY, classpath = classpath)
            }
            val sources = listOf(
                KotlinAnalysis.Source("App.kt", "package app\n\nval job = p0.job()\nval unseen: kotlinx.coroutines.Job? = null\n"),
            ) + modules.mapIndexed { i, module ->
                KotlinAnalysis.Source("P$i.kt", "package p$i\n\nfun job(): kotlinx.coroutines.Job? = null\n", module)
            }
            val errors = analysis.checkModule(sources).first().filter { it.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR }
            // The module's code resolves its library; the analysed module's does not see it, and, as the compiler says,
            // cannot use what the module's function gives.
            assertEquals(listOf("MISSING_DEPENDENCY_CLASS", "UNRESOLVED_REFERENCE"), errors.map { it.name }, errors.joinToString { it.message })
            // The analysis' libraries and the analysed module's own: no more for the three projects (one each before).
            assertEquals(2, analysis.librarySessions)
        }
    }
}
