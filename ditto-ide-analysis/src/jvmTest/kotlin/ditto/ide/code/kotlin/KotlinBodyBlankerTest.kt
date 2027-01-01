package ditto.ide.code.kotlin

import org.jetbrains.kotlin.psi.KtAnonymousInitializer
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtDeclarationWithBody
import org.jetbrains.kotlin.psi.KtProperty
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Verifies [KotlinBodyBlanker] preserves declarations/expressions and never over-blanks across edge cases and real repo files. */
class KotlinBodyBlankerTest {
    private fun psiBlank(analysis: KotlinAnalysis, name: String, text: String): String {
        val whole = analysis.parse(name, text)
        val blank = StringBuilder(text)
        fun blank(body: KtBlockExpression?) {
            val range = body?.textRange ?: return
            if (range.endOffset - range.startOffset <= 2) return
            if (text[range.startOffset] != '{' || text[range.endOffset - 1] != '}') return
            val hit = text.indexOf("contract", range.startOffset)
            if (hit in range.startOffset until range.endOffset) return
            for (i in range.startOffset + 1 until range.endOffset - 1) if (blank[i] != '\n') blank[i] = ' '
        }
        fun visit(declaration: KtDeclaration) {
            when (declaration) {
                is KtClassOrObject -> declaration.declarations.forEach(::visit)
                is KtProperty -> declaration.accessors.forEach { blank(it.bodyBlockExpression) }
                is KtDeclarationWithBody -> blank(declaration.bodyBlockExpression)
                is KtAnonymousInitializer -> blank(declaration.body as? KtBlockExpression)
            }
        }
        whole.declarations.forEach(::visit)
        return blank.toString()
    }

    @Test
    fun edgeCasesMatchPsiBlankingExactly() {
        val sample = """
            package test

            fun interface Callback {
                fun invoke(x: Int)
            }

            fun blockFn(x: Int = run { 1 }): Int {
                val s = "brace } in string"
                val r = ${"\"\"\""}raw { } ${"\"\"\""}
                return x + s.length + r.length
            }

            fun exprFn() = run {
                val y = 2
                y * 3
            }

            fun lambdaReturn(): () -> Int = { 42 }

            fun withContract(x: Any?) {
                contract { returns() implies (x != null) }
                requireNotNull(x)
            }

            val anonFun = fun(x: Int): Int { return x + 1 }

            val objProp = object : Callback {
                override fun invoke(x: Int) { println(x) }
            }

            val delegated by lazy { 123 }

            class PrimaryCtor internal constructor(val x: Int) {
                private val y = x + 1
                fun f() {
                    println(y)
                }
            }

            class Sample(val a: Int) {
                init {
                    println(a)
                }

                constructor() : this(0) {
                    println("secondary")
                }

                val computed: Int
                    get() {
                        return a * 2
                    }

                var tracked: Int = 0
                    private set(value) {
                        field = value
                    }

                val exprGetter: Int
                    get() = run { a + 1 }

                companion object {
                    fun helper() {
                        println("hi")
                    }
                }
            }

            enum class Kind {
                FIRST {
                    override fun label(): String {
                        return "first"
                    }
                },
                SECOND;
                open fun label(): String {
                    return name
                }
            }
        """.trimIndent() + "\n"

        KotlinAnalysis(emptyList()).use { analysis ->
            val expected = psiBlank(analysis, "Sample.kt", sample)
            val actual = KotlinBodyBlanker.blank(sample) ?: sample
            assertEquals(expected, actual)
        }
    }

    @Test
    fun neverOverBlanksAndMatchesPsiAcrossItsOwnSources() {
        val root = File("src").takeIf { it.isDirectory } ?: File("ditto-ide-analysis/src")
        val files = root.walkTopDown().filter { it.isFile && it.extension == "kt" && "resources" !in it.path }.toList()
        assertTrue(files.size > 100, "expected ditto-ide-analysis .kt files, found ${files.size}")
        KotlinAnalysis(emptyList()).use { analysis ->
            var blankedCharsExpected = 0L
            var blankedCharsActual = 0L
            val failures = ArrayList<String>()
            for (file in files) {
                val text = file.readText().replace("\r\n", "\n")
                val expected = psiBlank(analysis, file.name, text)
                val actual = KotlinBodyBlanker.blank(text) ?: text
                assertEquals(text.length, actual.length, "${file.name}: length changed")
                var over = -1
                for (i in text.indices) {
                    if (text[i] == '\n') assertEquals('\n', actual[i], "${file.name}: newline lost at $i")
                    if (over < 0 && expected[i] != ' ' && actual[i] == ' ') over = i
                    if (expected[i] == ' ' && text[i] != ' ') blankedCharsExpected++
                    if (actual[i] == ' ' && text[i] != ' ') blankedCharsActual++
                }
                if (over >= 0) {
                    val context = text.substring((over - 50).coerceAtLeast(0), (over + 50).coerceAtMost(text.length)).replace("\n", "\\n")
                    failures += "${file.name}@$over: $context"
                }
            }
            assertTrue(failures.isEmpty(), "Over-blanked in ${failures.size} files:\n${failures.take(15).joinToString("\n")}")
            val coverage = blankedCharsActual.toDouble() / blankedCharsExpected.coerceAtLeast(1)
            assertTrue(coverage > 0.98, "expected >98% body blanking coverage, got ${"%.2f".format(coverage * 100)}%")
        }
    }
}
