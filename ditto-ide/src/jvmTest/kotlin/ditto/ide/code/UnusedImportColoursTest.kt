package ditto.ide.code

import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * An import nothing uses is grey under every theme (CODE-75): in a JetBrains scheme's style for what is unused, or under a
 * VS Code theme in its plain text faded, with no line under it. Each picture is kept in build/unused-imports.
 */
class UnusedImportColoursTest {
    private val text = "package game\n\nimport kotlin.math.abs\nimport kotlin.math.max\n\nval most = max(1, 2)\n"

    @Test
    fun itIsGreyUnderEveryThemeAndTheUsedOneIsNot() = runBlocking {
        val sources = Files.createTempDirectory("ditto-unused-imports")
        try {
            val themes = CodeThemes.choices().map { it.label to it.load() }
            assertTrue(themes.any { it.second.textMate != null } && themes.any { it.second.textMate == null }, themes.joinToString { it.first })
            for ((name, theme) in themes) {
                val editor = CodeEditor(text, ditto.ide.code.languages.KotlinLanguage)
                CodeScene(editor, theme, width = 420, height = 150).use { scene ->
                    fun colours(line: Int): Set<Color> = editor.highlighter.tokens(line, Long.MAX_VALUE / 4).let { spans ->
                        spans.indices.step(3).filter { editor.buffer.line(line).substring(spans[it], spans[it + 1]).isNotBlank() }
                            .mapTo(HashSet()) { at -> ((editor.highlighter.lexer as? StyledLexer)?.style(spans[at + 2]) ?: theme.style(spans[at + 2])).foreground ?: theme.palette.foreground }
                    }
                    scene.renderUntil("$name's colours") { editor.takesSemantic || editor.colouredByKeys && editor.highlighter.lexer !== PlainLexer }
                    scene.renderUntil("the imports folded") { editor.folds.all.isNotEmpty() }
                    onUi { editor.folds.all.forEach(editor.folds::expand) }
                    val problem = kotlinProblems(sources.resolve("Use.kt"), text, sources, editor).single()
                    scene.save(scene.render(), Path.of("build/unused-imports/${name.replace(Regex("[^A-Za-z0-9]+"), "-")}.png"))
                    assertEquals("Unused import directive", problem.message)
                    assertEquals("import kotlin.math.abs", text.substring(problem.start, problem.end))
                    val grey = colours(2).single()
                    assertNotEquals(theme.palette.foreground, grey, name)
                    assertTrue(grey !in colours(3), "$name: the import used keeps its colours")
                }
            }
        } finally {
            sources.toFile().deleteRecursively()
        }
    }
}
