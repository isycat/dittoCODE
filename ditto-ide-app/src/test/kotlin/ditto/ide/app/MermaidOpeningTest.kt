package ditto.ide.app

import com.isycat.editormodule.ui.DocumentMode
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals

/** Mermaid in the program: a file of it opens with its source and its diagram side by side, and a Markdown file with its diagrams drawn. */
class MermaidOpeningTest {
    @Test
    fun aDiagramOpensBesideItsSourceAndInMarkdown() {
        val directory = Files.createTempDirectory("ditto-ide-mermaid")
        val diagram = "%% How an order goes\nflowchart TD\n    A[Order] --> B{In stock?}\n    B -->|Yes| C[Send it]\n    B -->|No| D[Order more]\n    D --> B\n"
        val file = directory.resolve("order.mmd").also { it.writeText(diagram) }
        val readme = directory.resolve("README.md").also { it.writeText("# Orders\n\nHow an order goes:\n\n```mermaid\n$diagram```\n\nThat is all.\n") }
        try {
            IdeTestWindow().use { window ->
                CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, density = 1f, content = { window.Content() }).use { scene ->
                    fun shown(name: String) {
                        scene.frames(30)
                        CodeScene.captures?.let { scene.save(scene.render(), it.resolve("$name.png")) }
                    }
                    ditto.ide.code.onUi { window.open(file) }
                    scene.renderUntil("the file open", 30) { window.front?.file?.name == "order.mmd" }
                    val modes = checkNotNull(window.front?.modes)
                    assertEquals(DocumentMode.Split, modes.mode)
                    assertEquals(listOf("Preview"), modes.views.map { it.name })
                    shown("ide-app-mermaid-file")
                    ditto.ide.code.onUi { window.open(readme) }
                    scene.renderUntil("the README open", 30) { window.front?.file?.name == "README.md" }
                    shown("ide-app-mermaid-markdown")
                }
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
