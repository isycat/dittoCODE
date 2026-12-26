package ditto.ide.code

import ditto.ide.code.kotlin.KotlinAnalysis
import ditto.ide.code.kotlin.SharedLibraries
import org.jetbrains.kotlin.fir.renderer.FirRenderer
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What two analyses hold of the libraries they both read. Alone: what another test's analysis reads meanwhile would be counted too. */
@org.junit.jupiter.api.parallel.Isolated
class SharedLibrariesTest {
    private val classpath = System.getProperty("java.class.path").split(File.pathSeparator).map(::File).filter { it.isFile }
    private val text = """
        import kotlinx.coroutines.flow.*
        val names = listOf("a", "b").mapIndexed { i, name -> name.padStart(i) }.associateWith { it.length }
        fun doubled(numbers: Flow<Int>) = numbers.map { it * 2 }.filter { it > 2 }
    """.trimIndent()

    /** [text] as the compiler resolved it, every call and type with it. */
    private fun resolved(analysis: KotlinAnalysis): String = analysis.analyse(KotlinAnalysis.Source("Names.kt", text), checkDialects = false)!!.fir.let(FirRenderer()::renderElementAsString)

    private fun collected(done: () -> Boolean): Boolean {
        repeat(50) {
            System.gc()
            if (done()) return true
            Thread.sleep(100)
        }
        return false
    }

    /** What a type of Java's has besides its Kotlin one, as the compiler gives it. */
    @Test
    fun kotlinsTypesHaveWhatJavasBeneathThemHave() = KotlinAnalysis(classpath).use { analysis ->
        val text = "fun a(all: List<Int>) = all.stream()\nfun b(text: String) = text.chars()\nfun c(failure: Throwable) = failure.suppressed\n"
        val said = analysis.analyse(KotlinAnalysis.Source("Mapped.kt", text), checkDialects = false)!!.fir.let(FirRenderer()::renderElementAsString)
        assertTrue("ERROR" !in said && "Unresolved" !in said, said)
    }

    @Test
    fun twoAnalysesHoldOneDescriptionOfALibrarysClass() {
        val before = SharedLibraries.held
        fun both() {
            KotlinAnalysis(classpath).use { one ->
                val said = resolved(one)
                assertTrue("R|kotlinx/coroutines/flow/Flow<kotlin/Int>|" in said && "ERROR" !in said, said)
                val held = SharedLibraries.held
                assertTrue(held > 50, "$held")
                // Another set of libraries, so sessions of its own.
                KotlinAnalysis(classpath.dropLast(1)).use { two ->
                    assertEquals(said, resolved(two))
                    assertTrue(SharedLibraries.held <= held, "the second reads the same classes and holds none of its own")
                }
            }
        }
        both()
        assertTrue(collected { SharedLibraries.held <= before }, "none is held once both are closed: ${SharedLibraries.held}, $before before")
    }
}
