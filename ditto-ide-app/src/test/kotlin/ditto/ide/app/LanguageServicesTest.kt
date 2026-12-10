package ditto.ide.app

import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import ditto.ide.code.Place
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The services each language with names has in the standalone IDE's window (IDE-32, docs/languages.md): going to a
 * name's definition (Ctrl+B), completion as a name is typed, and its errors marked. Kotlin's, Rust's and a version
 * catalog's have tests of their own; these are the other languages'.
 */
class LanguageServicesTest {
    private val directory = Files.createTempDirectory("ditto-ide-languages")

    @AfterTest
    fun cleanUp() {
        directory.toFile().deleteRecursively()
    }

    private fun write(path: String, text: String): Path = directory.resolve(path).also { it.parent.createDirectories() }.also { it.writeText(text) }

    private fun scene(workspace: IdeTestWindow) = CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() })

    @Test
    fun aShadersNamesAndItsModulesCompleteAndCtrlBGoesToWhereTheyAreDeclared() {
        write("shaders/lighting.slang", "module lighting;\n\npublic struct Light {\n    public float3 colour;\n    public float strength;\n}\n")
        val shader = write("shaders/surface.slang", "import lighting;\n\nfloat4 shade(Light light) {\n    float3 lit = light.colour * light.strength;\n    return float4(lit, 1.0);\n}\n")
        val workspace = IdeTestWindow(directory)
        workspace.open(shader)
        scene(workspace).use { scene ->
            scene.frames(5)
            val document = assertNotNull(workspace.front)
            val editor = document.editor
            // Ctrl+B on the module's type goes to its declaration, in the module's file.
            editor.selectOne(Place(2, 14))
            scene.key(KeyEvent.VK_B, InputEvent.CTRL_DOWN_MASK)
            scene.frames(5)
            val module = assertNotNull(workspace.front)
            assertTrue(module.file.endsWith("lighting.slang"), "Ctrl+B opens the module: ${module.file}")
            assertEquals(Place(2, 14), module.editor.primary.caret, "at the struct's name")
            // Back in the shader, a local's use goes to its declaration.
            workspace.front = document
            scene.frames(3)
            editor.selectOne(Place(4, 19))
            scene.key(KeyEvent.VK_B, InputEvent.CTRL_DOWN_MASK)
            scene.frames(3)
            assertEquals(document, workspace.front)
            assertEquals(Place(3, 11), editor.primary.caret, "the local lit, where it is declared")
            // After a dot, the type's fields complete, Enter puts the one chosen in.
            editor.selectOne(Place(4, 4))
            scene.type("light.str")
            scene.renderUntil("strength offered") { document.commands.offered()?.firstOrNull() == "strength" }
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-slang-completion-open.png")) }
            scene.key(KeyEvent.VK_ENTER)
            scene.frames(3)
            assertTrue(editor.buffer.line(4).startsWith("    light.strength"), "the field completed: ${editor.buffer.line(4)}")
        }
        workspace.close()
    }

    @Test
    fun jsonsProblemsAreMarkedAsVsCodeMarksThemAndJsonWithCommentsTakesItsComments() {
        val broken = write("data.json", "{\n  // which\n  \"a\": 1\n  \"b\": 2\n}\n")
        val commented = write("tasks.jsonc", "{\n  // which\n  \"a\": 1\n}\n")
        val workspace = IdeTestWindow(directory)
        workspace.open(broken)
        scene(workspace).use { scene ->
            val document = assertNotNull(workspace.front)
            scene.renderUntil("the missing comma marked") { document.hasErrors }
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-json-problems.png")) }
            // Fixed, the comment is all that is left: an error in JSON.
            document.editor.selectOne(Place(2, 8))
            scene.type(",")
            scene.renderUntil("the comment left marked") { document.hasErrors }
            workspace.open(commented)
            val other = assertNotNull(workspace.front)
            assertTrue(other.file.endsWith("tasks.jsonc"))
            scene.frames(30)
            assertTrue(!other.hasErrors, "JSON with comments takes its comment")
        }
        workspace.close()
    }

    @Test
    fun aYamlAliasGoesToItsAnchorAndCompletesAfterItsStar() {
        val file = write("ci.yaml", "defaults: &defaults\n  os: linux\nother: &other 1\nbuild:\n  <<: *defaults\n  use: \n---\nsecond: &late 2\n")
        val workspace = IdeTestWindow(directory)
        workspace.open(file)
        scene(workspace).use { scene ->
            scene.frames(5)
            val document = assertNotNull(workspace.front)
            val editor = document.editor
            editor.selectOne(Place(4, 9))
            scene.key(KeyEvent.VK_B, InputEvent.CTRL_DOWN_MASK)
            scene.frames(3)
            assertEquals(Place(0, 11), editor.primary.caret, "the alias goes to its anchor's name")
            // After a star where a value starts, the anchors before it in its document, the nearest first; none from the
            // next document. (In plain text, `make *`, a star is text and opens nothing.)
            editor.selectOne(Place(5, 7))
            scene.type("*")
            scene.renderUntil("the anchors offered") { document.commands.offered()?.firstOrNull() == "other" }
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-yaml-aliases.png")) }
            scene.key(KeyEvent.VK_ENTER)
            scene.frames(3)
            assertEquals("  use: *other", editor.buffer.line(5))
        }
        workspace.close()
    }

    @Test
    fun yamlProblemsAreMarkedAsVsCodesYamlExtensionGivesThem() {
        val broken = write("bad.yaml", "a: 1\na: 2\nb: [1, 2\n")
        val good = write("good.yaml", "a: &x 1\nb: *x\nc:\n  - d\n")
        val workspace = IdeTestWindow(directory)
        workspace.open(broken)
        scene(workspace).use { scene ->
            val document = assertNotNull(workspace.front)
            scene.renderUntil("a key given twice and an unclosed sequence marked") { document.hasErrors }
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-yaml-problems.png")) }
            workspace.open(good)
            val other = assertNotNull(workspace.front)
            assertTrue(other.file.endsWith("good.yaml"))
            scene.frames(30)
            assertTrue(!other.hasErrors, "good YAML has no problems")
        }
        workspace.close()
    }

    @Test
    fun aShadersProblemsAreMarkedAsSlangdGivesThemWithItsModulesFoundInTheProject() {
        write("shaders/lighting.slang", "module lighting;\n\npublic struct Light {\n    public float3 colour;\n    public float strength;\n}\n")
        // In another directory than its module: found in the project, as slangd finds it in VS Code's workspace.
        val shader = write("materials/glow.slang", "import lighting;\n\nfloat4 glow(Light light) {\n    float3 lit = light.colour * light.strength;\n    return float4(lit, 1.0)\n}\n")
        val workspace = IdeTestWindow(directory)
        workspace.open(shader)
        scene(workspace).use { scene ->
            val document = assertNotNull(workspace.front)
            scene.renderUntil("the missing semicolon marked") { document.hasErrors }
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-slang-problems.png")) }
            // Fixed, nothing is left: the module's names are known.
            document.editor.selectOne(Place(4, 27))
            scene.type(";")
            scene.renderUntil("the shader left with no problems") { !document.hasErrors }
        }
        workspace.close()
    }

    @Test
    fun aTomlFilesSchemaMarksItsProblemsAndCompletesItsKeysAndValues() {
        // SchemaStore's Cargo manifest schema, as ditto-ide's tests carry it, named by the file's directive (no web).
        val cargo = Path.of(System.getProperty("user.dir")).resolve("../ditto-ide/src/jvmTest/resources/schemastore/cargo.json").normalize()
        Files.copy(cargo, directory.resolve("cargo.json"))
        val manifest = write("Cargo.toml", "#:schema ./cargo.json\n[package]\nname = \"demo\"\nedition = \"2077\"\n\n\n")
        val workspace = IdeTestWindow(directory)
        workspace.open(manifest)
        scene(workspace).use { scene ->
            val document = assertNotNull(workspace.front)
            val editor = document.editor
            scene.renderUntil("the edition the schema does not name marked") { document.hasErrors }
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-toml-schema-problems.png")) }
            // A key of the table, those not there yet, with the schema's words on each.
            editor.selectOne(Place(4, 0))
            scene.type("ver")
            scene.renderUntil("version offered") { document.commands.offered()?.firstOrNull() == "version" }
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-toml-schema-keys.png")) }
            scene.key(KeyEvent.VK_ENTER)
            scene.frames(3)
            assertEquals("version", editor.buffer.line(4))
            // A value the schema names, after `=`.
            editor.selectOne(Place(5, 0))
            scene.type("publish = ")
            scene.renderUntil("the values offered") { document.commands.offered()?.containsAll(listOf("true", "false")) == true }
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-toml-schema-values.png")) }
            scene.key(KeyEvent.VK_ENTER)
            scene.frames(3)
            assertTrue(editor.buffer.line(5).startsWith("publish = true") || editor.buffer.line(5).startsWith("publish = false"), editor.buffer.line(5))
        }
        workspace.close()
    }
}
