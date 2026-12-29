package ditto.ide.code.kotlin

import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An Alt+Enter action run on code: the caret stands at the `§` in the source, the action named is taken, and what it
 * makes is read by the Kotlin analysis, which must find no error in it.
 */
internal object IntentionRun {
    private val WANTED = Regex("""kotlin-stdlib-\d.*\.jar""")

    private val stdlib: List<java.io.File> by lazy {
        System.getProperty("java.class.path").split(java.io.File.pathSeparator).map(Path::of)
            .filter { jar -> jar.fileName.toString().matches(WANTED) }.map { it.toFile() }
    }

    private fun errorsIn(analysis: KotlinAnalysis, text: String): List<String> {
        val resolved = analysis.analyse(KotlinAnalysis.Source("Run.kt", text), emptyList()) ?: error("no tree")
        return resolved.file.collectDescendantsOfType<PsiErrorElement>().map { it.errorDescription } +
            resolved.diagnostics.filter { it.severity == org.jetbrains.kotlin.diagnostics.Severity.ERROR }.map { it.message }
    }

    /** The errors the analysis finds in [text]. */
    fun errors(text: String): List<String> = SharedTestAnalysis.use(stdlib) { errorsIn(it, text) }

    /** The actions offered with the caret at the `§` of [marked], by name; asked [times] over, all the answers' in turn. */
    fun offered(marked: String, times: Int = 1): List<String> = SharedTestAnalysis.use(stdlib) { analysis ->
        val caret = marked.indexOf('§')
        val text = marked.removeRange(caret, caret + 1)
        val resolved = analysis.analyse(KotlinAnalysis.Source("Run.kt", text), emptyList()) ?: error("no tree")
        List(times) { KotlinIntentions.at(resolved, caret).map { it.text } }.flatten()
    }

    /** What [action] makes of [marked] (the caret at its `§`), after the analysis has found it error-free. */
    fun apply(marked: String, action: String): String = SharedTestAnalysis.use(stdlib) { analysis ->
        val caret = marked.indexOf('§')
        val text = marked.removeRange(caret, caret + 1)
        val resolved = analysis.analyse(KotlinAnalysis.Source("Run.kt", text), emptyList()) ?: error("no tree")
        val listed = KotlinIntentions.at(resolved, caret)
        val taken = listed.firstOrNull { it.text == action } ?: error("'$action' is not offered; ${listed.map { it.text }}")
        val made = KotlinChanges.apply(text, taken.change())
        assertEquals(emptyList(), errorsIn(analysis, made), "the result has errors:\n$made")
        made
    }

    /** [apply] and the result's text compared with [expected]. */
    fun check(marked: String, action: String, expected: String) {
        assertEquals(expected.trimIndent(), apply(marked.trimIndent(), action).trimIndent())
    }

    fun notOffered(marked: String, action: String) = assertTrue(action !in offered(marked.trimIndent()), "'$action' is offered")
}
