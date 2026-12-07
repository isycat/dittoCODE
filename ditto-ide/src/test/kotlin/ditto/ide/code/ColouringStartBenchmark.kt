package ditto.ide.code

import ditto.ide.textmate.TextMateWarmup
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test

/**
 * What the interface's thread pays the first time each language is opened under a VS Code theme, in a fresh process:
 * opening it, colouring it while its grammar is made ready off the interface's thread, and colouring it once it is,
 * beside how long making it ready took off that thread. Runs when asked: `-Pditto.ide.bench=true`.
 */
class ColouringStartBenchmark {
    private inline fun <T> timed(into: MutableList<Double>, block: () -> T): T {
        val start = System.nanoTime()
        return block().also { into += (System.nanoTime() - start) / 1e6 }
    }

    @Test
    fun measureTheFirstOpenOfEachLanguage() {
        Assumptions.assumeTrue(System.getProperty("ditto.ide.bench") == "true", "measures run when asked (-Pditto.ide.bench=true)")
        val theme = VsCodeThemes.theme(VsCodeThemes.bundled("Dark 2026")!!)
        val report = StringBuilder("First open of each language under Dark 2026, ms: open, colour while made ready, made ready (off the interface), colour once ready\n")
        for ((id, text) in SAMPLES) {
            val language = Language.all.first { it.id == id }
            val times = ArrayList<Double>()
            val editor = timed(times) { CodeEditor(text, language).also { it.colourFor(theme) } }
            timed(times) { editor.highlighter.readUpTo(editor.buffer.lineCount - 1) }
            timed(times) { TextMateWarmup.settle() }
            timed(times) {
                editor.colourFor(theme)
                editor.highlighter.readUpTo(editor.buffer.lineCount - 1)
            }
            report.append("  %-9s %s%s\n".format(id, times.joinToString("  ") { "%7.1f".format(it) }, if (editor.standingIn) "  (still waiting)" else ""))
        }
        println(report)
    }

    private companion object {
        val SAMPLES = mapOf(
            "kotlin" to "class A(val b: Int) { fun c() = \"x\$b\" }\n",
            "yaml" to "key: 'value' # comment\nlist:\n  - a\n",
            "markdown" to "# Title with `code` and **bold**\n\n```kotlin\nval x = 1\n```\n",
            "rust" to "fn main() { let x: u32 = 5; println!(\"{x}\"); }\n",
            "json" to "{\"a\": [1, 2, true]}\n",
            "slang" to "float4 f(float3 p) : SV_Target { return float4(p, 1); }\n",
        )
    }
}
