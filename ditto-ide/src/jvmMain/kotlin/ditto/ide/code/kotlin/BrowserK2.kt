package ditto.ide.code.kotlin

import ditto.ide.gradle.GradleModel
import java.io.File
import kotlinx.serialization.json.*

/** Entry point inside OpenJDK/Wasm. No disk project or network, just the page's in-memory buffers. */
object BrowserK2 {
    @JvmStatic
    fun main(args: Array<String>) {
        val platform = GradleModel.Platform(GradleModel.Platform.WASM, "js")
        KotlinAnalysis(args.map(::File), platform = platform).use { analysis ->
            val input = System.`in`.bufferedReader(Charsets.UTF_8)
            while (true) {
                val line = input.readLine() ?: break
                val response = try {
                    val sources = Json.parseToJsonElement(line).jsonArray.mapIndexed { i, text ->
                        KotlinAnalysis.Source("Buffer$i.kt", text.jsonPrimitive.content)
                    }
                    val diagnostics = analysis.checkModule(sources, includeSyntax = true)
                    buildJsonArray {
                        diagnostics.forEachIndexed { index, problems ->
                            for (problem in problems) addJsonArray {
                                add(index)
                                add(problem.name)
                                add(problem.severity.name == "ERROR")
                                add(problem.ranges.firstOrNull()?.startOffset ?: 0)
                                add(problem.ranges.lastOrNull()?.endOffset ?: 0)
                                add(problem.message)
                            }
                        }
                    }
                } catch (failure: Exception) {
                    JsonPrimitive(failure.javaClass.name)
                }
                println("K2 $response")
            }
        }
    }
}
