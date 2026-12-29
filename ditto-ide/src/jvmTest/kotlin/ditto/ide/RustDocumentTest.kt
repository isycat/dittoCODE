package ditto.ide

import toolkit.files.FilePath
import toolkit.files.path
import toolkit.files.filePath
import ditto.ide.code.CodeScene
import ditto.ide.code.Place
import ditto.ide.code.rust.RustAnalyzer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A Rust file open in its panel: rust-analyzer's problems on it, gone as they are fixed, and completion putting a call in. */
@org.junit.jupiter.api.TestInstance(org.junit.jupiter.api.TestInstance.Lifecycle.PER_CLASS)
class RustDocumentTest {
    private val defaultMain = "fn add_one(x: i32) -> i32 {\n    x + 1\n}\n\nfn main() {\n    let wrong: i32 = \"text\";\n}\n"
    private lateinit var sharedDir: Path
    private lateinit var dir: Path
    private lateinit var documents: CodeDocuments

    /** What the editor told its log. */
    private val told = java.util.concurrent.CopyOnWriteArrayList<String>()

    private fun newDocuments(root: Path): CodeDocuments = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = root.filePath
        override val sourceDirectory: FilePath? get() = null
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) { told += message }
            override fun warning(message: String) = Unit
            override fun error(message: String, failure: Throwable?) = Unit
        }
        override fun show(document: CodeDocument) = Unit
        override val projectFind: ProjectFindState = ProjectFindState({ root.filePath }, { emptyMap() }, { null })
    })

    private fun newWorkspace(prefix: String = "rust-document"): Path = Files.createTempDirectory(prefix).also { root ->
        Files.writeString(root.resolve("Cargo.toml"), "[package]\nname = \"fixture\"\nversion = \"0.1.0\"\nedition = \"2021\"\n")
        Files.createDirectories(root.resolve("src"))
        Files.writeString(root.resolve("src/main.rs"), defaultMain)
    }

    /** Runs [body] with a fresh Cargo workspace and rust-analyzer of its own, closed when done. */
    private fun <T> withIsolatedWorkspace(body: (Path, CodeDocuments) -> T): T {
        val isolated = newWorkspace("rust-document-iso")
        val docs = newDocuments(isolated)
        return try {
            body(isolated, docs)
        } finally {
            docs.close()
            RustAnalyzer.runningIn(isolated.filePath).forEach { it.close() }
            isolated.toFile().deleteRecursively()
        }
    }

    @org.junit.jupiter.api.BeforeAll
    fun startSharedWorkspace() {
        Assumptions.assumeTrue(RustAnalyzer.command(java.nio.file.Path.of(".").filePath) != null, "a rust-analyzer: the one dittoCODE ships (the build gives it), else the toolchain's")
        sharedDir = newWorkspace("rust-document-shared")
    }

    @BeforeEach
    fun fixture() {
        told.clear()
        dir = sharedDir
        Files.writeString(dir.resolve("src/main.rs"), defaultMain)
        documents = newDocuments(dir)
    }

    @AfterEach
    fun cleanUp() {
        if (!::documents.isInitialized) return
        documents.close()
    }

    @org.junit.jupiter.api.AfterAll
    fun closeSharedWorkspace() {
        if (!::sharedDir.isInitialized) return
        RustAnalyzer.closeAll()
        sharedDir.toFile().deleteRecursively()
    }

    @Test
    fun problemsShowAndGoAsTheyAreFixed() = withIsolatedWorkspace { isoDir, isoDocs ->
        val document = assertNotNull(isoDocs.openFile(isoDir.resolve("src/main.rs").filePath))
        val file = document.file.path
        // What passed between rust-analyzer and the editor, said where a wait fails.
        val notes = { RustAnalyzer.running(file.filePath)?.notes() ?: "no rust-analyzer runs for ${file.fileName}" }
        CodeScene(document.editor, width = 900, height = 400) { CodeDocumentPanel(isoDocs, document) }.use { scene ->
            // Frames drawn only as answers come from rust-analyzer: nothing is looked at again and again.
            scene.renderAsWorkComes("rust-analyzer's problems", said = notes) { document.hasErrors }
            // The wrong value made right and saved: rust-analyzer's own problem goes with the change, `cargo check`'s as it
            // runs again on saving, as in VS Code.
            val line = document.editor.buffer.line(5)
            val at = line.indexOf("\"text\"")
            ditto.ide.code.onUi {
                document.editor.buffer.replace(Place(5, at), Place(5, at + 6), "add_one(1)")
                document.save()
            }
            scene.renderAsWorkComes("no problems once fixed", said = notes) { !document.hasErrors }
        }
    }

    @Test
    fun completionPutsTheCallInWithItsParentheses() = runBlocking {
        val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
        val file = document.file.path
        val server = assertNotNull(RustAnalyzer.start(file.filePath))
        assertTrue(server.started())
        val editor = document.editor
        editor.buffer.replace(Place(5, 0), Place(5, 0), "    add_o\n")
        server.opened(file.filePath, editor.text)
        editor.selectOne(Place(5, 9))
        // Answers come once it has read the workspace, which its first problems say.
        kotlinx.coroutines.withTimeout(120_000) { server.problems(file.filePath).first { it.isNotEmpty() } }
        val completion = ServerCompletion(editor, document, this) { ditto.ide.code.rust.RustAnalyzer.running(document.file) }
        completion.offer(asked = true)!!.join()
        val open = assertNotNull(completion.open, "offers for add_o")
        completion.accept(open.offers.first { it.label.startsWith("add_one") })
        assertEquals("    add_one()", editor.buffer.line(5))
        assertEquals(Place(5, 12), editor.primary.caret, "between the parentheses: it takes an argument")
        server.closed(file.filePath)
    }

    /** As a dot typed right after the program starts, while rust-analyzer still reads the workspace and answers nothing. */
    @Test
    fun completionAskedWhileTheWorkspaceLoadsOpensOnceItHas() = withIsolatedWorkspace { isoDir, isoDocs -> runBlocking {
        val document = assertNotNull(isoDocs.openFile(isoDir.resolve("src/main.rs").filePath))
        val file = document.file.path
        val server = assertNotNull(RustAnalyzer.start(file.filePath))
        assertTrue(server.started())
        val editor = document.editor
        editor.buffer.replace(Place(5, 0), Place(5, 0), "    \"text\".\n")
        server.opened(file.filePath, editor.text)
        editor.selectOne(Place(5, 11))
        assertTrue(!server.loaded.value, "still loading")
        val completion = ServerCompletion(editor, document, this) { RustAnalyzer.running(document.file) }
        kotlinx.coroutines.withTimeout(120_000) { completion.offer(asked = false)!!.join() }
        val open = assertNotNull(completion.open, "offers for the string\n${server.notes()}")
        assertTrue(open.offers.any { it.label.startsWith("len") }, open.offers.joinToString { it.label })
        server.closed(file.filePath)
    } }

    @Test
    fun completionOfAnItemNotImportedAddsItsUseLine() = runBlocking {
        val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
        val file = document.file.path
        val server = assertNotNull(RustAnalyzer.start(file.filePath))
        assertTrue(server.started())
        val editor = document.editor
        editor.buffer.replace(Place(5, 0), Place(5, 0), "    let m: HashMa\n")
        server.opened(file.filePath, editor.text)
        editor.selectOne(Place(5, 17))
        kotlinx.coroutines.withTimeout(120_000) { server.loaded.first { it } }
        val completion = ServerCompletion(editor, document, this) { ditto.ide.code.rust.RustAnalyzer.running(document.file) }
        completion.offer(asked = true)!!.join()
        val open = assertNotNull(completion.open, "offers for HashMa")
        completion.accept(open.offers.firstOrNull { it.label.startsWith("HashMap") } ?: error(open.offers.joinToString { it.label }))?.join()
        assertTrue(editor.text.lines().any { it.trim() == "use std::collections::HashMap;" }, editor.text)
        // rust-analyzer puts a generic type in with its brackets, the caret between them.
        val line = editor.text.lines().indexOf("    let m: HashMap<>")
        assertEquals(Place(line, "    let m: HashMap<".length), editor.primary.caret, "between its brackets, on its line as moved by the use line\n${editor.text}")
        server.closed(file.filePath)
    }

    @Test
    fun findUsagesListsTheUsesInEveryFileAndOpensTheChosenOne() = withIsolatedWorkspace { isoDir, isoDocs ->
        Files.writeString(isoDir.resolve("src/main.rs"), "mod other;\n\nfn add_one(x: i32) -> i32 {\n    x + 1\n}\n\nfn main() {\n    let two = add_one(1);\n}\n")
        Files.writeString(isoDir.resolve("src/other.rs"), "pub fn three() -> i32 {\n    crate::add_one(2)\n}\n")
        val document = assertNotNull(isoDocs.openFile(isoDir.resolve("src/main.rs").filePath))
        val file = document.file.path
        val notes = { RustAnalyzer.running(file.filePath)?.notes() ?: "no rust-analyzer runs for ${file.fileName}" }
        CodeScene(document.editor, width = 900, height = 400) { CodeDocumentPanel(isoDocs, document) }.use { scene ->
            scene.renderAsWorkComes("rust-analyzer loaded", said = notes) { RustAnalyzer.running(file.filePath)?.loaded?.value == true }
            // Alt+F7 on the declaration's name.
            ditto.ide.code.onUi { assertNotNull(document.commands.findUsages)(Place(2, 4)) }
            scene.renderAsWorkComes("the usages listed", said = notes) { isoDocs.usages.visible }
            val hits = isoDocs.usages.hits
            assertEquals("add_one", isoDocs.usages.name)
            assertEquals(listOf("main.rs" to 7, "other.rs" to 1), hits.map { it.file.path.fileName.toString() to it.line }.sortedBy { it.first }, hits.toString())
            val other = hits.first { it.file.path.fileName.toString() == "other.rs" }
            ditto.ide.code.onUi { isoDocs.usages.go(other) }
            scene.renderAsWorkComes("the chosen use opened") { isoDocs.documents.any { it.file.path.fileName.toString() == "other.rs" } }
            val opened = isoDocs.documents.first { it.file.path.fileName.toString() == "other.rs" }.editor
            assertEquals(Place(1, 11) to Place(1, 18), opened.primary.let { it.anchor to it.caret }, "its name selected")
        }
    }

    // Shift+F6 at [at] in [document], [newName] typed over the name at every use here, then Enter; done once [done].
    private fun renameInPlace(document: CodeDocument, at: Place, newName: String, docs: CodeDocuments = documents, done: () -> Boolean) {
        val file = document.file.path
        val notes = { RustAnalyzer.running(file.filePath)?.notes() ?: "no rust-analyzer runs for ${file.fileName}" }
        CodeScene(document.editor, width = 900, height = 400) { CodeDocumentPanel(docs, document) }.use { scene ->
            // Loading gives the scene no work of its own to wake it: waited for as it comes.
            runBlocking { kotlinx.coroutines.withTimeout(120_000) { assertNotNull(RustAnalyzer.start(file.filePath)).loaded.first { it } } }
            ditto.ide.code.onUi { document.editor.selectOne(at) }
            scene.key(java.awt.event.KeyEvent.VK_F6, java.awt.event.InputEvent.SHIFT_DOWN_MASK)
            scene.renderAsWorkComes("the uses here selected", said = notes) { document.editor.selections.size > 1 || document.editor.selections.any { !it.empty } }
            scene.type(newName)
            scene.key(java.awt.event.KeyEvent.VK_ENTER)
            // A workspace edit can reach the other file before it reaches the open buffer.
            scene.renderAsWorkComes("renamed", said = notes) {
                document.editor.buffer.line(at.line).contains(newName) && done()
            }
            // Only then are its edits, here and on disk, made one step to undo: said in the log once they are.
            scene.renderUntil("one step to undo") { told.any { it.startsWith("Renamed ") && " to $newName in " in it } }
        }
    }

    @Test
    fun renameInPlaceRenamesAStructInEveryFileAsOneStep() = withIsolatedWorkspace { isoDir, isoDocs ->
        Files.writeString(isoDir.resolve("src/main.rs"), "mod other;\n\npub struct Point {\n    pub x: i32,\n}\n\nfn main() {\n    let p: Point = Point { x: 1 };\n    other::show(&p);\n}\n")
        Files.writeString(isoDir.resolve("src/other.rs"), "use crate::Point;\n\npub fn show(p: &Point) -> i32 {\n    p.x\n}\n")
        val document = assertNotNull(isoDocs.openFile(isoDir.resolve("src/main.rs").filePath))
        val editor = document.editor
        renameInPlace(document, Place(2, 12), "Spot", isoDocs) { Files.readString(isoDir.resolve("src/other.rs")).contains("Spot") }
        assertEquals("pub struct Spot {", editor.buffer.line(2))
        assertEquals("    let p: Spot = Spot { x: 1 };", editor.buffer.line(7))
        assertEquals("use crate::Spot;\n\npub fn show(p: &Spot) -> i32 {\n    p.x\n}\n", Files.readString(isoDir.resolve("src/other.rs")))
        // One step, here and in the file on disk: undone from here, both are as they were.
        ditto.ide.code.onUi { editor.undo.undo() }
        assertEquals("pub struct Point {", editor.buffer.line(2))
        assertEquals("    let p: Point = Point { x: 1 };", editor.buffer.line(7))
        assertTrue(Files.readString(isoDir.resolve("src/other.rs")).startsWith("use crate::Point;"))
    }

    @Test
    fun renameInPlaceOfAFieldKeepsAShorthandInitialisersValue() {
        Files.writeString(dir.resolve("src/main.rs"), "struct Point {\n    x: i32,\n}\n\nfn main() {\n    let x = 1;\n    let p = Point { x };\n    let _ = p.x;\n}\n")
        val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
        val editor = document.editor
        renameInPlace(document, Place(1, 4), "width") { editor.buffer.line(7).contains("width") }
        assertEquals("    width: i32,", editor.buffer.line(1))
        assertEquals("    let x = 1;", editor.buffer.line(5))
        assertEquals("    let p = Point { width: x };", editor.buffer.line(6), "as rust-analyzer gives it")
        assertEquals("    let _ = p.width;", editor.buffer.line(7))
    }

    @Test
    fun renameInPlaceOfAModuleRenamesItsFile() = withIsolatedWorkspace { isoDir, isoDocs ->
        Files.writeString(isoDir.resolve("src/main.rs"), "mod other;\n\nfn main() {\n    other::show();\n}\n")
        Files.writeString(isoDir.resolve("src/other.rs"), "pub fn show() {}\n")
        val document = assertNotNull(isoDocs.openFile(isoDir.resolve("src/main.rs").filePath))
        val editor = document.editor
        renameInPlace(document, Place(0, 5), "shown", isoDocs) { Files.exists(isoDir.resolve("src/shown.rs")) }
        assertEquals("mod shown;", editor.buffer.line(0))
        assertEquals("    shown::show();", editor.buffer.line(3))
        assertTrue(!Files.exists(isoDir.resolve("src/other.rs")))
        assertEquals("pub fn show() {}\n", Files.readString(isoDir.resolve("src/shown.rs")))
        // Undone, the file has its old name again.
        ditto.ide.code.onUi { editor.undo.undo() }
        assertEquals("mod other;", editor.buffer.line(0))
        assertTrue(Files.exists(isoDir.resolve("src/other.rs")) && !Files.exists(isoDir.resolve("src/shown.rs")))
    }

    @Test
    fun anUnresolvedNameOffersItsImportAndChoosingItAddsTheUseLine() {
        Files.writeString(dir.resolve("src/main.rs"), "fn main() {\n    let m: HashMap<i32, i32> = HashMap::new();\n    drop(m);\n}\n")
        val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
        val file = document.file.path
        val notes = { RustAnalyzer.running(file.filePath)?.notes() ?: "no rust-analyzer runs for ${file.fileName}" }
        CodeScene(document.editor, width = 900, height = 400) { CodeDocumentPanel(documents, document) }.use { scene ->
            ditto.ide.code.onUi { document.editor.selectOne(Place(1, 12)) }
            // Its own problems say the name is unresolved; the bulb, red, comes on that line with its fix.
            scene.renderAsWorkComes("the bulb on the unresolved name's line", said = notes) { document.commands.bulb()?.line == 1 }
            assertEquals(ditto.ide.code.BulbKind.QUICK_FIX, document.commands.bulb()!!.kind)
            scene.key(java.awt.event.KeyEvent.VK_ENTER, java.awt.event.InputEvent.ALT_DOWN_MASK)
            scene.renderAsWorkComes("the list of actions", said = notes) { document.commands.intentionsOffered() != null }
            val offered = document.commands.intentionsOffered()!!
            val import = offered.indexOfFirst { it.contains("std::collections::HashMap") }
            assertTrue(import >= 0, "offers its import: $offered")
            // The import is the first of the fixes; chosen, it adds the use line in one undo step.
            repeat(import) { scene.key(java.awt.event.KeyEvent.VK_DOWN) }
            scene.key(java.awt.event.KeyEvent.VK_ENTER)
            scene.renderAsWorkComes("the use line added", said = notes) { document.editor.text.lines().any { it.trim() == "use std::collections::HashMap;" } }
            assertEquals("use std::collections::HashMap;", document.editor.buffer.line(0).trim())
            assertEquals(null, document.commands.intentionsOffered(), "the list closed")
            // Undone in one step.
            ditto.ide.code.onUi { document.editor.undo.undo() }
            assertTrue(document.editor.text.lines().none { it.trim().startsWith("use ") }, document.editor.text)
        }
    }

    /**
     * Runs [command] with [source] open and [from] to [to] selected (the caret at [from] where equal), once rust-analyzer has
     * loaded, and [then] with the scene once [done] holds of the document.
     */
    private fun refactored(source: String, from: Place, to: Place, command: (CodeCommands) -> (() -> Unit)?, done: (CodeDocument) -> Boolean, then: (CodeScene, CodeDocument) -> Unit) {
        Files.writeString(dir.resolve("src/main.rs"), source)
        val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
        val file = document.file.path
        val notes = { RustAnalyzer.running(file.filePath)?.notes() ?: "no rust-analyzer runs for ${file.fileName}" }
        CodeScene(document.editor, width = 900, height = 400) { CodeDocumentPanel(documents, document) }.use { scene ->
            scene.renderAsWorkComes("rust-analyzer loaded", said = notes) { RustAnalyzer.running(file.filePath)?.loaded?.value == true }
            ditto.ide.code.onUi { document.editor.select(listOf(ditto.ide.code.Selection(from, to)), 0) }
            ditto.ide.code.onUi { assertNotNull(command(document.commands))() }
            scene.renderAsWorkComes("the refactoring made", said = notes) { done(document) }
            then(scene, document)
        }
    }

    @Test
    fun introduceVariableTakesTheSelectionAndRenamesTheNewNameInPlace() {
        refactored("fn main() {\n    let total = 1 + 2 * 3;\n    drop(total);\n}\n", Place(1, 20), Place(1, 25), { it.introduceVariable }, { it.editor.text.contains("var_name") }) { scene, document ->
            assertEquals("fn main() {\n    let var_name = 2 * 3;\n    let total = 1 + var_name;\n    drop(total);\n}\n", document.editor.text)
            // Its name is renamed in place: a caret on each of its two uses, so what is typed names them both.
            scene.renderAsWorkComes("the name's uses under carets") { document.editor.selections.size == 2 }
            scene.type("sum")
            scene.key(java.awt.event.KeyEvent.VK_ENTER)
            scene.renderAsWorkComes("the name given") { document.editor.text == "fn main() {\n    let sum = 2 * 3;\n    let total = 1 + sum;\n    drop(total);\n}\n" && document.editor.selections.size == 1 }
        }
    }

    @Test
    fun extractFunctionTakesTheSelectionAndRenamesTheNewNameInPlace() {
        refactored("fn main() {\n    let a = 1;\n    let b = a + 2;\n    drop(b);\n}\n", Place(2, 4), Place(2, 19), { it.extractFunction }, { it.editor.text.contains("fun_name") }) { scene, document ->
            assertEquals("fn main() {\n    let a = 1;\n    let b = fun_name(a);\n    drop(b);\n}\n\nfn fun_name(a: i32) -> i32 {\n    let b = a + 2;\n    b\n}\n", document.editor.text)
            scene.renderAsWorkComes("the name's uses under carets") { document.editor.selections.size == 2 }
            scene.type("plus_two")
            scene.key(java.awt.event.KeyEvent.VK_ENTER)
            scene.renderAsWorkComes("the name given") { document.editor.text.contains("fn plus_two(a: i32)") && document.editor.text.contains("let b = plus_two(a);") && document.editor.selections.size == 1 }
        }
    }

    @Test
    fun inlineTakesTheVariableAtTheCaret() {
        refactored("fn main() {\n    let n = 1 + 2;\n    drop(n * 3);\n}\n", Place(1, 8), Place(1, 8), { it.inline }, { !it.editor.text.contains("let n") }) { _, document ->
            assertEquals("fn main() {\n    drop((1 + 2) * 3);\n}\n", document.editor.text)
        }
    }

    @Test
    fun aBindingsTypeShowsAfterItsNameButNotWhereAConstructorOrALiteralSaysIt() {
        Files.writeString(dir.resolve("src/main.rs"), "fn main() {\n    let v = vec![1u8];\n    let s = String::new();\n    let n = 5;\n    let total = v.len();\n    let add = |x| x + 1u8;\n    drop((s, n, total, add(2)));\n}\n")
        val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
        val file = document.file.path
        val notes = { RustAnalyzer.running(file.filePath)?.notes() ?: "no rust-analyzer runs for ${file.fileName}" }
        CodeScene(document.editor, width = 900, height = 400) { CodeDocumentPanel(documents, document) }.use { scene ->
            scene.renderAsWorkComes("the types after the bindings", said = notes) { document.commands.marks.hints.toList().size >= 3 }
            val hints = document.commands.marks.hints.toList().map { it.place to it.text }
            assertEquals(Place(1, 9) to ": Vec<u8>", hints.first { it.first.line == 1 })
            assertEquals(Place(4, 13) to ": usize", hints.first { it.first.line == 4 })
            assertEquals(listOf(Place(5, 16) to ": u8"), hints.filter { it.first.line == 5 && it.first.column > 12 }, "the closure's parameter")
            assertEquals(emptyList(), hints.filter { it.first.line == 2 || it.first.line == 3 }, "String::new() and 5 say their types")
            scene.save(scene.render(), java.nio.file.Path.of("build/type-hints/rust.png"))
        }
    }

    @Test
    fun theNameOfAParameterShowsBeforeItsArgumentAndNotBeforeOneNamedAsIt() {
        Files.writeString(dir.resolve("src/main.rs"), "fn f(width: u32, height: u32) -> u32 {\n    width * height\n}\n\nfn main() {\n    let width = 3;\n    drop(f(width, 4));\n}\n")
        val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
        val file = document.file.path
        val notes = { RustAnalyzer.running(file.filePath)?.notes() ?: "no rust-analyzer runs for ${file.fileName}" }
        CodeScene(document.editor, width = 900, height = 400) { CodeDocumentPanel(documents, document) }.use { scene ->
            scene.renderAsWorkComes("a name before the argument 4", said = notes) { document.commands.marks.hints.toList().isNotEmpty() }
            // `width:` is not shown before `width`, which is named as its parameter; `height:` before 4 is, as Kotlin's `name:`.
            assertEquals(listOf(Place(6, 18) to "height:"), document.commands.marks.hints.toList().map { it.place to it.text })
            // It moves with the text typed before it.
            ditto.ide.code.onUi { document.editor.buffer.replace(Place(6, 4), Place(6, 4), " ") }
            assertEquals(listOf(Place(6, 19) to "height:"), document.commands.marks.hints.toList().map { it.place to it.text })
        }
    }

    @Test
    fun theUsesOfTheNameAtTheCaretAreMarkedAndClearedAsTheCaretLeaves() {
        Files.writeString(dir.resolve("src/main.rs"), "fn main() {\n    let n = 1;\n    drop(n + n);\n    drop(n);\n\n}\n")
        val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
        val file = document.file.path
        val notes = { RustAnalyzer.running(file.filePath)?.notes() ?: "no rust-analyzer runs for ${file.fileName}" }
        CodeScene(document.editor, width = 900, height = 400) { CodeDocumentPanel(documents, document) }.use { scene ->
            scene.renderAsWorkComes("rust-analyzer loaded", said = notes) { RustAnalyzer.running(file.filePath)?.loaded?.value == true }
            // The caret on the first use: the declaration and the three uses are marked, a tick for each .
            ditto.ide.code.onUi { document.editor.selectOne(Place(2, 9)) }
            scene.renderAsWorkComes("the uses of n marked", said = notes) { document.commands.marks.stripes.size == 4 }
            assertEquals(listOf(1, 2, 2, 3), document.commands.marks.stripes.map { it.line }.sorted())
            // Painted in the theme's word highlight (this theme is a VS Code one, whose grammar colours Rust), the four ranges on their lines.
            val painted = assertNotNull(document.editor.uses)
            assertEquals(listOf(1 to 8, 2 to 9, 2 to 13, 3 to 9), painted.on(document.editor.buffer, 0, 5).map { it.first.line to it.first.column })
            // The caret on an empty line: none.
            ditto.ide.code.onUi { document.editor.selectOne(Place(4, 0)) }
            scene.renderAsWorkComes("the marks cleared", said = notes) { document.commands.marks.stripes.isEmpty() }
        }
    }

    @Test
    fun goToImplementationListsATraitsImplsAndOpensTheChosenOne() {
        Files.writeString(dir.resolve("src/main.rs"), "trait Shape {\n    fn area(&self) -> f64;\n}\n\nstruct Square(f64);\nstruct Circle(f64);\n\n" +
            "impl Shape for Square {\n    fn area(&self) -> f64 { self.0 * self.0 }\n}\n\nimpl Shape for Circle {\n    fn area(&self) -> f64 { 3.14 * self.0 * self.0 }\n}\n\nfn main() {}\n")
        val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
        val file = document.file.path
        val notes = { RustAnalyzer.running(file.filePath)?.notes() ?: "no rust-analyzer runs for ${file.fileName}" }
        CodeScene(document.editor, width = 900, height = 400) { CodeDocumentPanel(documents, document) }.use { scene ->
            runBlocking { kotlinx.coroutines.withTimeout(120_000) { assertNotNull(RustAnalyzer.start(file.filePath)).loaded.first { it } } }
            ditto.ide.code.onUi { assertNotNull(document.commands.goToImplementation)(Place(0, 7)) }
            scene.renderUntil("the impls listed") { documents.usages.visible }
            assertTrue(documents.usages.implementations)
            assertEquals(listOf(7, 11), documents.usages.hits.map { it.line }.sorted(), documents.usages.hits.joinToString { it.lineText })
            // Enter opens the chosen one: the caret on its line.
            ditto.ide.code.onUi { documents.usages.chosen = documents.usages.hits.indexOfFirst { it.line == 11 }; documents.usages.go(documents.usages.hits[documents.usages.chosen]) }
            scene.renderUntil("Circle's impl opened") { document.editor.primary.caret.line == 11 }
            // On the trait's method: its two implementations.
            ditto.ide.code.onUi { assertNotNull(document.commands.goToImplementation)(Place(1, 8)) }
            scene.renderUntil("the methods listed") { documents.usages.visible && documents.usages.hits.map { it.line }.sorted() == listOf(8, 12) }
        }
    }

    @Test
    fun parameterInfoMarksTheParameterTheCaretsArgumentGoesToAndFollowsTheCaret() {
        Files.writeString(dir.resolve("src/main.rs"), "fn area(width: u32, height: u32) -> u32 {\n    width * height\n}\n\nfn main() {\n    let _ = area(2, 3);\n}\n")
        val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
        val file = document.file.path
        val editor = document.editor
        CodeScene(editor, width = 900, height = 400) { CodeDocumentPanel(documents, document) }.use { scene ->
            runBlocking { kotlinx.coroutines.withTimeout(120_000) { assertNotNull(RustAnalyzer.start(file.filePath)).loaded.first { it } } }
            // After the first comma: the second parameter.
            ditto.ide.code.onUi { editor.selectOne(Place(5, 20)); assertNotNull(document.commands.parameterInfo)() }
            fun shown() = document.commands.parameterInfoShown()?.let { it.signatures[it.chosen] }
            fun active(): String? = shown()?.let { s -> s.parameters.getOrNull(s.active)?.let { s.text.substring(it.first, it.last + 1) } }
            scene.renderUntil("height marked") { active() == "height: u32" }
            scene.save(scene.render(), java.nio.file.Path.of("build/parameter-info/rust.png"))
            assertEquals("width: u32, height: u32", shown()?.text)
            // Back before the comma: the first; out of the call: closed.
            ditto.ide.code.onUi { editor.selectOne(Place(5, 17)) }
            scene.renderUntil("width marked") { active() == "width: u32" }
            ditto.ide.code.onUi { editor.selectOne(Place(5, 4)) }
            scene.renderUntil("closed outside the call") { shown() == null }
            // Shown again, Esc closes it.
            ditto.ide.code.onUi { editor.selectOne(Place(5, 20)); assertNotNull(document.commands.parameterInfo)() }
            scene.renderUntil("shown again") { shown() != null }
            scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
            scene.renderUntil("closed by Esc") { shown() == null }
        }
    }

    @Test
    fun goToSymbolListsAFunctionOfAnotherFileByAPartialNameAndEnterOpensIt() = withIsolatedWorkspace { isoDir, isoDocs ->
        Files.writeString(isoDir.resolve("src/main.rs"), "mod shapes;\n\nfn main() {\n    let _ = shapes::square_area(2);\n}\n")
        Files.writeString(isoDir.resolve("src/shapes.rs"), "pub struct Square;\n\npub fn square_area(side: u32) -> u32 {\n    side * side\n}\n")
        val document = assertNotNull(isoDocs.openFile(isoDir.resolve("src/main.rs").filePath))
        val symbols = assertNotNull(isoDocs.symbols)
        CodeScene(document.editor, width = 900, height = 400) { CodeDocumentPanel(isoDocs, document) }.use { scene ->
            runBlocking { kotlinx.coroutines.withTimeout(120_000) { assertNotNull(RustAnalyzer.start(document.file)).loaded.first { it } } }
            ditto.ide.code.onUi { assertNotNull(document.commands.goToSymbol)() }
            scene.renderUntil("opened") { symbols.visible }
            repeat(3) { scene.render().close() }
            scene.type("sqar")
            scene.renderUntil("square_area listed") { symbols.found.firstOrNull()?.symbol?.name == "square_area" }
            assertEquals("shapes.rs", symbols.found.first().symbol.file.name)
            scene.save(scene.render(), java.nio.file.Path.of("build/go-to-symbol/rust.png"))
            scene.key(java.awt.event.KeyEvent.VK_ENTER)
            scene.renderUntil("shapes.rs opened at the name") { isoDocs.documents.any { it.file.name == "shapes.rs" && it.editor.primary.caret == Place(2, 7) } }
        }
    }

    @Test
    fun fileStructureIsRustAnalyzersOutlineAndEnterGoesToTheChosenDeclaration() {
        Files.writeString(dir.resolve("src/main.rs"), "struct Square {\n    side: u32,\n}\n\nimpl Square {\n    fn area(&self) -> u32 {\n        self.side * self.side\n    }\n}\n\nfn main() {\n    let _ = Square { side: 2 }.area();\n}\n")
        val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
        val structure = documents.structure
        CodeScene(document.editor, width = 900, height = 400) { CodeDocumentPanel(documents, document) }.use { scene ->
            runBlocking { kotlinx.coroutines.withTimeout(120_000) { assertNotNull(RustAnalyzer.start(document.file)).loaded.first { it } } }
            ditto.ide.code.onUi {
                document.editor.selectOne(Place(6, 12))
                assertNotNull(document.commands.fileStructure)()
            }
            scene.renderUntil("the tree, area chosen") { structure.rows.isNotEmpty() && structure.rows[structure.chosen].node.name == "area" }
            assertEquals(
                listOf("Square: 0", "side: u32: 1", "impl Square: 0", "area(&self) -> u32: 1", "main(): 0"),
                structure.rows.map { "${it.node.name}${it.node.detail.orEmpty()}: ${it.depth}" },
            )
            scene.save(scene.render(), java.nio.file.Path.of("build/file-structure/rust.png"))
            repeat(5) { scene.render().close() }
            scene.type("mai")
            scene.key(java.awt.event.KeyEvent.VK_ENTER)
            scene.renderUntil("at main") { document.editor.primary.caret == Place(10, 3) }
        }
    }

    @Test
    fun expandMacroShowsTheExpandedBodyAndEscapeClosesIt() {
        Files.writeString(dir.resolve("src/main.rs"), "macro_rules! square {\n    (\$x:expr) => {\n        \$x * \$x\n    };\n}\n\nfn main() {\n    let _ = square!(3);\n}\n")
        val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
        CodeScene(document.editor, width = 900, height = 400) { CodeDocumentPanel(documents, document) }.use { scene ->
            runBlocking { kotlinx.coroutines.withTimeout(120_000) { assertNotNull(RustAnalyzer.start(document.file)).loaded.first { it } } }
            ditto.ide.code.onUi {
                document.editor.selectOne(Place(7, 12))
                assertNotNull(document.commands.expandMacro)(Place(7, 12))
            }
            scene.renderUntil("the expansion") { document.commands.macroExpansionShown() != null }
            val shown = assertNotNull(document.commands.macroExpansionShown())
            assertEquals("square", shown.name)
            assertEquals("3*3", shown.code.filter { !it.isWhitespace() })
            scene.save(scene.render(), java.nio.file.Path.of("build/expand-macro/rust.png"))
            scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
            scene.renderUntil("closed") { document.commands.macroExpansionShown() == null }
            // Alt+Enter's list offers it on the call, as RustRover's does.
            ditto.ide.code.onUi { assertNotNull(document.commands.showIntentions)() }
            scene.renderUntil("offered in the list") { document.commands.intentionsOffered()?.contains("Show recursive expansion of square!") == true }
        }
    }

    @Test
    fun aFunctionUsedTwiceShowsItsCountAboveItAndAClickListsTheUses() {
        Files.writeString(dir.resolve("src/main.rs"), "fn add_one(x: i32) -> i32 {\n    x + 1\n}\n\nfn unused() {}\n\nfn main() {\n    let a = add_one(1);\n    let b = add_one(a);\n    drop(b);\n}\n")
        val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
        val file = document.file.path
        val notes = { RustAnalyzer.running(file.filePath)?.notes() ?: "no rust-analyzer runs for ${file.fileName}" }
        CodeScene(document.editor, width = 900, height = 400) { CodeDocumentPanel(documents, document) }.use { scene ->
            scene.renderAsWorkComes("the counts above the declarations", said = notes) { document.commands.marks.visions.toList().size >= 2 }
            val counts = document.commands.marks.visions.toList().associate { it.place.line to it.text }
            assertEquals("2 usages", counts[0], counts.toString())
            assertEquals("no usages", counts[4], counts.toString())
            // Its target is the name, which Find Usages lists the uses of.
            val vision = document.commands.marks.visions.toList().first { it.place.line == 0 }
            assertEquals(Place(0, 3), vision.target)
            ditto.ide.code.onUi { assertNotNull(document.commands.findUsages)(vision.target) }
            scene.renderAsWorkComes("the usages listed", said = notes) { documents.usages.visible }
            assertEquals(listOf(7, 8), documents.usages.hits.map { it.line }.sorted())
        }
    }

    @Test
    fun aServerThatCannotStartIsNotStartedAgainAtOnce() = withIsolatedWorkspace { isoDir, _ -> runBlocking {
        val first = assertNotNull(RustAnalyzer.start(isoDir.resolve("src/main.rs").filePath))
        first.close()
        // Stopped, it is still the one asked for within the retry time, and nothing runs for hover or completion.
        assertTrue(RustAnalyzer.start(isoDir.resolve("src/main.rs").filePath) === first)
        assertEquals(null, RustAnalyzer.running(isoDir.resolve("src/main.rs").filePath))
    } }
}
