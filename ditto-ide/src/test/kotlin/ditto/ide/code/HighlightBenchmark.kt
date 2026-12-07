package ditto.ide.code

import ditto.ide.textmate.Grammars
import ditto.ide.textmate.TextMateLexer
import ditto.ide.textmate.VsCodeTheme
import org.junit.jupiter.api.Assumptions
import java.nio.file.Path
import kotlin.io.path.name
import kotlin.io.path.readText
import org.junit.jupiter.api.Test

/**
 * How long colouring a whole file takes, warm (best of eight, as a long session is), for each file the
 * `ditto.ide.bench.corpus` directory holds: through VS Code's grammars (moonshine's port of its tokenizer) and through
 * moonshine's own lexers. Runs when asked: `-Pditto.ide.bench=true`.
 */
class HighlightBenchmark {
    @Test
    fun measureColouring() {
        Assumptions.assumeTrue(System.getProperty("ditto.ide.bench") == "true", "measures run when asked (-Pditto.ide.bench=true)")
        val corpus = Path.of(System.getProperty("ditto.ide.bench.corpus") ?: return)
        val theme = VsCodeThemes.theme(VsCodeTheme.load(Path.of(System.getProperty("ditto.ide.vscode")).resolve("ext/theme-defaults/themes/2026-dark.json")), grammars = Grammars.installed)
        val report = StringBuilder()
        for (name in listOf("big.kt", "all.slang", "editor.md", "Tree.yaml")) {
            val file = corpus.resolve(name)
            val text = file.readText().replace("\r\n", "\n")
            val language = Language.forFile(file.name)
            val lines = text.count { it == '\n' } + 1
            fun best(make: () -> Lexer): Double = (1..8).minOf {
                val buffer = TextBuffer(text)
                val highlighter = Highlighter(buffer, make())
                val start = System.nanoTime()
                highlighter.readUpTo(buffer.lineCount - 1)
                (System.nanoTime() - start) / 1e6
            }
            val textMate = best { TextMateLexer(theme.textMate!!.grammar(language)!!) }
            val own = best { language.lexer() }
            report.append("%s, %d lines: VS Code's grammar %.1f ms, moonshine's own lexer %.1f ms\n".format(name, lines, textMate, own))
        }
        println(report)
        System.getProperty("ditto.ide.bench.out")?.let { Path.of(it).toFile().writeText(report.toString()) }
    }
}
