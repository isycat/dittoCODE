package ditto.ide.app

import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import ditto.ide.code.Place
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** The structure view in the standalone IDE's window (IDE-91, docs/structure.md): the outline of the file in front. */
class StructureViewTest {
    private val directory = Files.createTempDirectory("ditto-ide-structure")

    @AfterTest
    fun cleanUp() {
        directory.toFile().deleteRecursively()
    }

    private fun showStructure(workspace: IdeTestWindow) {
        val docks = workspace.documents.docks
        docks.show(docks.panels.first { it.name == "STRUCTURE" })
    }

    @Test
    fun aKotlinFilesOutlineFollowsTheCaretAndAClickGoesToItsNode() {
        val file = directory.resolve("Shapes.kt").also {
            it.writeText(
                """
                package shapes

                /** A shape with an area. */
                interface Shape {
                    val area: Double
                }

                class Circle(val radius: Double) : Shape {
                    override val area: Double get() = Math.PI * radius * radius

                    fun scaled(by: Double): Circle = Circle(radius * by)

                    private fun check() = require(radius >= 0)

                    companion object {
                        val UNIT = Circle(1.0)
                    }
                }

                enum class Colour { RED, GREEN, BLUE }

                fun describe(shape: Shape): String = "area ${'$'}{shape.area}"
                """.trimIndent() + "\n",
            )
        }
        val workspace = IdeTestWindow(directory)
        workspace.open(file)
        showStructure(workspace)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            val document = assertNotNull(workspace.front)
            val editor = document.editor
            // The Kotlin parser's environment made first (some 0.7 s, once per program), as the program makes it after its first frame.
            ditto.ide.structure.KotlinStructure.structure("", "Shapes.kt")
            scene.frames(5)
            // The caret in `scaled`: its node chosen.
            editor.selectOne(Place(10, 10))
            scene.frames(5)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-structure-kotlin.png")) }
            // Typing a new function: the outline has it, never blank meanwhile.
            editor.selectOne(Place(22, 0))
            scene.type("\nfun area(shapes: List<Shape>) = shapes.sumOf { it.area }\n")
            // Read again once the typing pauses (300 ms).
            scene.frames(30)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-structure-kotlin-typed.png")) }
            assertEquals("fun area(shapes: List<Shape>) = shapes.sumOf { it.area }", editor.buffer.line(23))
            // A click on `describe`'s row puts the caret at its name.
            scene.click(70f, 379f)
            scene.frames(3)
            assertEquals(Place(21, 4), editor.primary.caret)
            assertEquals(Place(21, 4), editor.primary.anchor)
            // Typing over the tree filters it, the matched letters marked.
            scene.type("sca")
            scene.frames(3)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-structure-kotlin-filtered.png")) }
        }
        workspace.close()
    }

    @Test
    fun aJsonFilesKeysShowWithTheirProblems() {
        val file = directory.resolve("settings.json").also {
            it.writeText(
                """
                {
                  "name": "demo",
                  "build": {
                    "targets": ["linux", "windows"],
                    "release": tru
                  },
                  "tools": [{ "id": "fmt" }, { "id": "lint" }]
                }
                """.trimIndent() + "\n",
            )
        }
        val workspace = IdeTestWindow(directory)
        workspace.open(file)
        showStructure(workspace)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            val document = assertNotNull(workspace.front)
            scene.renderUntil("the value JSON does not have marked") { document.hasErrors }
            scene.frames(5)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-structure-json-problems.png")) }
        }
        workspace.close()
    }

    @Test
    fun aRustFilesOutlineIsRustAnalyzers() {
        val file = directory.resolve("shapes.rs").also {
            it.writeText(
                """
                /// Shapes with an area.
                pub mod shapes {
                    pub struct Circle {
                        pub radius: f64,
                    }

                    impl Circle {
                        pub fn area(&self) -> f64 {
                            std::f64::consts::PI * self.radius * self.radius
                        }
                    }

                    pub trait Named {
                        fn name(&self) -> String;
                    }

                    impl Named for Circle {
                        fn name(&self) -> String { "circle".into() }
                    }

                    pub enum Colour { Red, Green, Blue(u8) }
                }

                const LIMIT: usize = 8;

                fn main() {
                    let c = shapes::Circle { radius: 2.0 };
                    println!("{}", c.area());
                }
                """.trimIndent() + "\n",
            )
        }
        val workspace = IdeTestWindow(directory)
        workspace.open(file)
        showStructure(workspace)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            val document = assertNotNull(workspace.front)
            document.editor.selectOne(Place(7, 15))
            scene.frames(10)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-structure-rust.png")) }
        }
        workspace.close()
    }
}
