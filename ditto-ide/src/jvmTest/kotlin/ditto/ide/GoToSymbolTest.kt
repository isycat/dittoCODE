package ditto.ide

import ditto.ide.code.kotlin.KotlinSymbolKind
import ditto.ide.code.CodeScene
import ditto.ide.code.Place
import ditto.ide.code.SymbolMatch
import ditto.ide.code.kotlin.KotlinCompletions
import ditto.ide.code.kotlin.KotlinSymbols
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Go to Symbol, as IntelliJ's: the project's declarations matched by name as typed, the chosen one opened at its name. */
class GoToSymbolTest {
    private val directory: Path = Files.createTempDirectory("ditto-symbols")
    private var front: CodeDocument? = null
    private val documents = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = directory.filePath
        override val sourceDirectory: FilePath? get() = null
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) = Unit
            override fun warning(message: String) = Unit
            override fun error(message: String, failure: Throwable?) = Unit
        }
        override fun show(document: CodeDocument) {
            front = document
        }
        override val projectFind: ProjectFindState = ProjectFindState({ directory.filePath }, { emptyMap() }, { null })
    })

    @AfterEach
    fun cleanUp() {
        documents.close()
        directory.toFile().deleteRecursively()
    }

    private fun matched(name: String, pattern: String): List<Int>? = SymbolMatch.indices(name, pattern)?.toList()

    @Test
    fun lettersMatchWhereWordsStartOrRunOn() {
        assertEquals(listOf(0, 2, 4), matched("GoToSymbolState", "GTS"))
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6), matched("GoToSymbolState", "goToSym"))
        assertEquals(listOf(4, 5, 6, 7, 8, 9), matched("GoToSymbolState", "symbol"))
        assertEquals(listOf(0, 1, 6, 7), matched("squareArea", "sqar"))
        assertEquals(listOf(4, 5, 6), matched("HTTPServer", "ser"))
        assertEquals(listOf(5, 6), matched("read_file", "fi"))
        assertNull(matched("GoToSymbolState", "oTo"), "o starts no word")
        assertNull(matched("squareArea", "ra"))
        // The whole name first, then fewer runs, then one starting with it, then shorter.
        val ranked = listOf("Area", "squareArea", "area", "areaOf", "AnotherRealArea").sortedByDescending { name -> SymbolMatch.score(name, "area", SymbolMatch.indices(name, "area")!!) }
        assertEquals(listOf("area", "Area", "areaOf", "squareArea", "AnotherRealArea"), ranked)
    }

    @Test
    fun aFileListsItsClassesMembersAndTopLevelDeclarationsButNoLocals() {
        val text = "package game\n\nclass Square(val side: Double, size: Int) {\n    fun area(): Double {\n        val local = side\n        fun inner() = 1\n        return local * side\n    }\n" +
            "    companion object {\n        const val UNIT = 1.0\n    }\n    enum class Kind { FLAT, ROUND }\n}\n\ninterface Shape\nobject Shapes\ntypealias Sides = List<Double>\nval origin = 0\nfun squareArea(side: Double) = side * side\n"
        val listed = KotlinSymbols.declarations("Square.kt", text).map { "${it.name} ${it.kind} ${it.container} ${it.line}:${it.column}" }
        assertEquals(
            listOf(
                "Square CLASS game 2:6", "side PROPERTY Square 2:17", "area FUNCTION Square 3:8", "UNIT PROPERTY Square 9:18",
                "Kind ENUM Square 11:15", "FLAT ENUM_ENTRY Square.Kind 11:22", "ROUND ENUM_ENTRY Square.Kind 11:28",
                "Shape INTERFACE game 14:10", "Shapes OBJECT game 15:7", "Sides TYPE_ALIAS game 16:10", "origin PROPERTY game 17:4", "squareArea FUNCTION game 18:4",
            ),
            listed,
        )
        assertEquals(KotlinSymbolKind.CLASS, KotlinSymbols.declarations("A.kt", "class A").single().kind)
    }

    @Test
    fun aPartialCamelCaseNameListsADeclarationInAnotherFileAndEnterOpensItAtTheName() {
        Files.createDirectories(directory.resolve("shapes"))
        val shapes = "package game\n\nclass Square(val side: Double)\n\nfun squareArea(square: Square) = square.side * square.side\n"
        Files.writeString(directory.resolve("shapes/Shapes.kt"), shapes)
        Files.writeString(directory.resolve("Main.kt"), "package game\n\nfun main() {\n    println(1)\n}\n")
        // Made by tools: not the project's own.
        Files.createDirectories(directory.resolve("build/generated"))
        Files.writeString(directory.resolve("build/generated/Made.kt"), "fun squareAreaMade() = 1\n")
        val document = assertNotNull(documents.openFile(directory.resolve("Main.kt").filePath))
        val symbols = assertNotNull(documents.symbols)
        CodeScene(document.editor, width = 900, height = 500) { CodeDocumentPanel(documents, document) }.use { scene ->
            ditto.ide.code.onUi { assertNotNull(document.commands.goToSymbol)() }
            scene.renderUntil("opened") { symbols.visible }
            repeat(5) { scene.render().close() }
            for (c in "sqAr") {
                scene.type(c.toString())
                repeat(3) { scene.render().close() }
            }
            assertEquals("sqAr", symbols.query, "each letter typed after the one before")
            runCatching { scene.renderUntil("squareArea listed", limitSeconds = 20) { symbols.found.firstOrNull()?.symbol?.name == "squareArea" } }
                .onFailure { error("query '${symbols.query}', found ${symbols.found.map { it.symbol.name }}, read ${symbols.changes.value} times, drawn ${symbols.drawnBy != null}") }
            assertEquals(listOf("squareArea"), symbols.found.map { it.symbol.name })
            scene.save(scene.render(), Path.of("build/go-to-symbol/kotlin.png"))
            scene.key(java.awt.event.KeyEvent.VK_ENTER)
            scene.renderUntil("Shapes.kt opened") { front?.file?.name == "Shapes.kt" }
            val opened = assertNotNull(front)
            assertEquals(Place(4, 4), opened.editor.primary.caret)
            assertEquals(false, symbols.visible)
            assertSame(opened, documents.documents.single { it.file.name == "Shapes.kt" })
        }
    }

    /** Keys come faster than a search: Enter opens what is typed by then, never what the earlier letters had found. */
    @Test
    fun enterOpensWhatIsTypedByThenBeforeItIsSearchedFor() {
        Files.writeString(directory.resolve("Shapes.kt"), "class Square\nfun squareArea() = 1\n")
        val document = assertNotNull(documents.openFile(directory.resolve("Shapes.kt").filePath))
        val declared = listOf(Triple("squareArea", 1, 4), Triple("Square", 0, 6)).map { (name, line, column) -> CodeSymbol(name, "f", androidx.compose.ui.graphics.Color.Red, null, document.file, Place(line, column)) }
        val answers = kotlinx.coroutines.CompletableDeferred<Unit>()
        val source = object : SymbolSource {
            override val changes = kotlinx.coroutines.flow.MutableStateFlow(0)
            override fun refresh() = Unit
            override fun find(pattern: String) = kotlinx.coroutines.flow.flow {
                if (pattern != "sq") answers.await()
                emit(declared)
            }
        }
        val symbols = GoToSymbolState(source, { directory.filePath }, { document.editor })
        CodeScene(document.editor, width = 900, height = 500) { GoToSymbolPopup(symbols) }.use { scene ->
            ditto.ide.code.onUi { symbols.open(null) }
            repeat(5) { scene.render().close() }
            scene.type("sq")
            scene.renderUntil("both listed") { symbols.found.map { it.symbol.name } == listOf("squareArea", "Square") }
            repeat(3) { scene.render().close() }
            for (c in "uare") scene.type(c.toString())
            scene.key(java.awt.event.KeyEvent.VK_ENTER)
            repeat(5) { scene.render().close() }
            assertEquals(true, symbols.visible, "waits for the search")
            answers.complete(Unit)
            scene.renderUntil("opened") { !symbols.visible }
            assertEquals(Place(0, 6), document.editor.primary.caret)
        }
    }

    /** As every quick search: Escape empties it, and closes it empty. */
    @Test
    fun escapeClearsThenCloses() {
        Files.writeString(directory.resolve("Shapes.kt"), "class Square\n")
        val document = assertNotNull(documents.openFile(directory.resolve("Shapes.kt").filePath))
        val symbols = assertNotNull(documents.symbols)
        CodeScene(document.editor, width = 900, height = 500) { CodeDocumentPanel(documents, document) }.use { scene ->
            ditto.ide.code.onUi { symbols.open("Square") }
            repeat(5) { scene.render().close() }
            scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
            assertEquals("" to true, symbols.query to symbols.visible)
            scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
            assertEquals(false, symbols.visible)
        }
    }

    @Test
    fun aCargoPackagesFunctionsAreListedAsRustAnalyzerFindsThem() {
        org.junit.jupiter.api.Assumptions.assumeTrue(ditto.ide.code.rust.RustAnalyzer.command(directory.filePath) != null, "a rust-analyzer")
        Files.createDirectories(directory.resolve("src"))
        Files.writeString(directory.resolve("Cargo.toml"), "[package]\nname = \"shapes\"\nversion = \"0.1.0\"\nedition = \"2021\"\n")
        Files.writeString(directory.resolve("src/main.rs"), "fn square_area(side: f64) -> f64 {\n    side * side\n}\n\nfn main() {\n    println!(\"{}\", square_area(2.0));\n}\n")
        val symbols = assertNotNull(ProjectSymbols.of(directory.filePath))
        try {
            symbols.refresh()
            val found = kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeout(120_000) {
                    while (ditto.ide.code.rust.RustAnalyzer.running(directory.resolve("Cargo.toml").filePath)?.loaded?.value != true) kotlinx.coroutines.delay(50)
                    symbols.find("squarea").let { flow -> var last = emptyList<CodeSymbol>(); flow.collect { last = it }; last }
                }
            }
            val area = assertNotNull(found.singleOrNull { it.name == "square_area" }, "found: ${found.map { it.name }}")
            assertEquals(directory.resolve("src/main.rs").filePath, area.file)
            assertEquals(Place(0, 3), area.place)
        } finally {
            ditto.ide.code.rust.RustAnalyzer.closeAll()
        }
    }
}
