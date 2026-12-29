package ditto.ide

import androidx.compose.ui.graphics.toArgb
import toolkit.files.FilePath
import toolkit.files.filePath
import toolkit.files.path
import ditto.ide.code.CodeScene
import ditto.ide.code.CodeThemes
import ditto.ide.code.SemanticTokenClasses
import ditto.ide.code.StyledLexer
import ditto.ide.code.TextEffect
import ditto.ide.code.TokenStyle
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

/**
 * Rust coloured from rust-analyzer's semantic tokens under each VS Code theme dittoCODE carries, as VS Code with
 * rust-analyzer colours it: a mutable binding and a macro call, which the grammar cannot tell apart from others, take
 * the theme's styles; the rest stays as the grammar colours it. Each theme's picture is kept in build/rust-colours.
 * Under a JetBrains scheme, as RustRover colours it, by the Rust plugin's keys.
 */
@org.junit.jupiter.api.TestInstance(org.junit.jupiter.api.TestInstance.Lifecycle.PER_CLASS)
class RustColoursTest {
    private val sample = "fn main() {\n    let mut count = 1;\n    count += 1;\n    let total = count;\n    println!(\"{total}\");\n}\n"
    private lateinit var dir: Path
    private lateinit var documents: CodeDocuments

    @org.junit.jupiter.api.BeforeAll
    fun workspace() {
        Assumptions.assumeTrue(RustAnalyzer.command(Path.of(".").filePath) != null, "a rust-analyzer: the one dittoCODE ships (the build gives it), else the toolchain's")
        dir = Files.createTempDirectory("rust-colours")
        Files.writeString(dir.resolve("Cargo.toml"), "[package]\nname = \"fixture\"\nversion = \"0.1.0\"\nedition = \"2021\"\n")
        Files.createDirectories(dir.resolve("src"))
        Files.writeString(dir.resolve("src/main.rs"), sample)
    }

    @BeforeEach
    fun fixture() {
        Files.writeString(dir.resolve("src/main.rs"), sample)
        documents = CodeDocuments(object : CodeHost {
            override val root: FilePath get() = dir.filePath
            override val sourceDirectory: FilePath? get() = null
            override val log: CodeLog = object : CodeLog {
                override fun info(message: String) = Unit
                override fun warning(message: String) = Unit
                override fun error(message: String, failure: Throwable?) = Unit
            }
            override fun show(document: CodeDocument) = Unit
            override val projectFind: ProjectFindState = ProjectFindState({ dir.filePath }, { emptyMap() }, { null })
        })
    }

    @AfterEach
    fun cleanUp() {
        if (!::documents.isInitialized) return
        documents.close()
    }

    @org.junit.jupiter.api.AfterAll
    fun closeWorkspace() {
        if (!::dir.isInitialized) return
        RustAnalyzer.closeAll()
        dir.toFile().deleteRecursively()
    }

    @Test
    fun aMutableBindingAndAMacroTakeEachVsCodeThemesSemanticStyles() {
        val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
        val file = document.file.path
        val editor = document.editor
        val tokens = runBlocking {
            val server = assertNotNull(RustAnalyzer.start(file.filePath))
            assertTrue(server.started())
            server.opened(file.filePath, editor.text)
            kotlinx.coroutines.withTimeout(120_000) { server.loaded.first { it } }
            assertNotNull(server.semanticTokens(file.filePath), "rust-analyzer's semantic tokens")
        }
        fun classAt(line: Int, column: Int) = tokens.getOrNull(line)?.let { marks ->
            (marks.indices step 3).firstOrNull { marks[it] <= column && column < marks[it + 1] }?.let { SemanticTokenClasses.byId(marks[it + 2]) }
        }
        val mutable = assertNotNull(classAt(1, 12), "count's token")
        assertTrue("mutable" in mutable.modifiers, "${mutable.type} ${mutable.modifiers}")
        val macro = assertNotNull(classAt(4, 4), "println's token")
        assertEquals("macro", macro.type)

        val themes = CodeThemes.choices().map { it.label to it.load() }.filter { it.second.textMate != null }
        assertTrue(themes.size >= 8, themes.joinToString { it.first })
        for ((name, theme) in themes) {
            val textMate = theme.textMate!!
            CodeScene(editor, theme, width = 520, height = 140).use { scene ->
                fun styleAt(line: Int, column: Int): TokenStyle {
                    val spans = editor.highlighter.tokens(line)
                    val code = (spans.indices step 3).first { spans[it] <= column && column < spans[it + 1] }.let { spans[it + 2] }
                    return (editor.highlighter.lexer as StyledLexer).style(code)
                }
                // `let` as this theme's grammar colours it, read apart from the editor: the editor is this theme's once it shows that.
                val lexer = assertNotNull(textMate.lexer(ditto.ide.code.languages.RustLanguage))
                // On the interface's thread, as the editor lexes: a grammar is read by one thread at a time.
                val letStyle = ditto.ide.code.onUi {
                    var state = lexer.start
                    val out = ditto.ide.code.LineTokens()
                    for (line in 0..3) { out.clear(); state = lexer.line(editor.buffer.line(line), state, out) }
                    val spans = out.toArray()
                    lexer.style((spans.indices step 3).first { spans[it] <= 4 && 4 < spans[it + 1] }.let { spans[it + 2] })
                }
                scene.renderUntil("$name's grammar") { editor.takesSemantic && styleAt(3, 4) == letStyle }
                ditto.ide.code.onUi { editor.markSemantic(emptyList()) }
                val picture = name.replace(Regex("[^A-Za-z0-9]+"), "-")
                scene.save(scene.render(), Path.of("build/rust-colours/$picture-grammar.png"))
                val grammar = listOf(styleAt(1, 12), styleAt(4, 4), styleAt(3, 4))
                ditto.ide.code.onUi { editor.markSemantic(tokens) }
                scene.save(scene.render(), Path.of("build/rust-colours/$picture.png"))
                val semantic = textMate.semantic
                for ((at, token) in listOf((1 to 12) to mutable, (4 to 4) to macro)) {
                    val (line, column) = at
                    val before = if (line == 1) grammar[0] else grammar[1]
                    val wanted = semantic.style(token.type, token.modifiers, token.language)
                    val now = styleAt(line, column)
                    if (wanted == null) {
                        assertEquals(before, now, "$name: ${token.type} unstyled by the theme keeps the grammar's style")
                        continue
                    }
                    wanted.foreground?.let { hex ->
                        // A colour the editor's own foreground is drawn plain.
                        val drawn = now.foreground ?: ditto.ide.textmate.TextMateLexer.colorOf(textMate.theme.color("editor.foreground"))
                        assertEquals(ditto.ide.textmate.TextMateLexer.colorOf(hex)?.toArgb(), drawn?.toArgb(), "$name: ${token.type}'s colour")
                    }
                    wanted.underline?.let { assertEquals(it, now.effect == TextEffect.UNDERLINE, "$name: ${token.type} underlined") }
                    wanted.bold?.let { assertEquals(it, now.bold, "$name: ${token.type} bold") }
                    wanted.italic?.let { assertEquals(it, now.italic, "$name: ${token.type} italic") }
                }
                // Where the analysis gives no token, the grammar's style stands.
                if (classAt(3, 4) == null) assertEquals(grammar[2], styleAt(3, 4), "$name: `let`, no token of the analysis, as the grammar colours it")
            }
        }

        // VS Code's own default theme, worked out by hand from its files: the mutable binding underlined (`*.mutable` probes
        // `markup.underline`), the macro call (`macro` probes `entity.name.function.preprocessor`) in #569CD6, the colour
        // Dark (Visual Studio), which it includes, gives that scope; its own `entity.name.function` rule matches less of it.
        val default = assertNotNull(themes.firstOrNull { it.first == ditto.ide.code.VsCodeThemes.DEFAULT_THEME }, themes.joinToString { it.first }).second
        val styles = default.textMate!!.semantic
        assertEquals(true, styles.style(mutable.type, mutable.modifiers, "rust")?.underline)
        assertEquals("#569CD6", styles.style(macro.type, macro.modifiers, "rust")?.foreground?.uppercase())
    }

    /**
     * Under IntelliJ IDEA's Islands Dark (on Darcula), as the Rust plugin colours Rust there: the mutable binding underlined
     * in #BCA5C4, the macro call in #4EADE5 (what the plugin adds to Darcula, `org.rust.MUT_BINDING` and `org.rust.MACRO`),
     * and `let` as the grammar's keyword.
     */
    @Test
    fun underAJetBrainsSchemeRustIsColouredByTheRustPluginsKeys() {
        // The kept choice loaded first, so the theme put back after is the one the other tests take.
        CodeThemes.ensureLoaded()
        CodeThemes.settle()
        val was = CodeThemes.currentId
        val choices = CodeThemes.choices()
        CodeThemes.choose(choices.first { it.id == "jetbrains:Islands Dark" })
        CodeThemes.settle()
        try {
            val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
            val file = document.file.path
            val editor = document.editor
            val theme = ditto.ide.code.JetBrainsSchemes.islandsDark
            fun styleAt(line: Int, column: Int): TokenStyle {
                val spans = editor.highlighter.tokens(line)
                val code = (spans.indices step 3).firstOrNull { spans[it] <= column && column < spans[it + 1] }?.let { spans[it + 2] } ?: return TokenStyle.PLAIN
                return theme.style(code)
            }
            CodeScene(editor, theme, width = 520, height = 140) { CodeDocumentPanel(documents, document) }.use { scene ->
                runBlocking { kotlinx.coroutines.withTimeout(120_000) { assertNotNull(RustAnalyzer.start(file.filePath)).loaded.first { it } } }
                val keyword = styleAt(1, 4)
                scene.renderUntil("the mutable binding underlined") { editor.colouredByKeys && styleAt(1, 12).effect == TextEffect.UNDERLINE }
                scene.save(scene.render(), Path.of("build/rust-colours/Islands-Dark.png"))
                assertEquals(0xFFBCA5C4.toInt(), styleAt(1, 12).effectColor?.toArgb())
                assertEquals(0xFF4EADE5.toInt(), styleAt(4, 4).foreground?.toArgb(), "println!'s colour")
                assertEquals(theme.style(ditto.ide.code.DefaultKeys.KEYWORD).foreground, keyword.foreground, "let as the scheme's keyword")
                assertEquals(keyword, styleAt(1, 4), "let as the grammar colours it")
                assertTrue(styleAt(3, 8).effect == null, "total is not mutable")
            }
        } finally {
            choices.firstOrNull { it.id == was }?.let(CodeThemes::choose)
            CodeThemes.settle()
        }
    }

    @Test
    fun theOpenFileIsColouredAsRustAnalyzerReadsItAndKeepsItsColoursAsItIsEdited() {
        // The kept choice loaded first, so the theme put back after is the one the other tests take.
        CodeThemes.ensureLoaded()
        CodeThemes.settle()
        val was = CodeThemes.currentId
        val choices = CodeThemes.choices()
        CodeThemes.choose(choices.first { it.id == CodeThemes.DEFAULT_ID })
        CodeThemes.settle()
        try {
            val document = assertNotNull(documents.openFile(dir.resolve("src/main.rs").filePath))
            val file = document.file.path
            val editor = document.editor
            fun underlined(line: Int, column: Int): Boolean {
                val spans = editor.highlighter.tokens(line)
                val lexer = editor.highlighter.lexer as? StyledLexer ?: return false
                val code = (spans.indices step 3).firstOrNull { spans[it] <= column && column < spans[it + 1] }?.let { spans[it + 2] } ?: return false
                return lexer.style(code).effect == TextEffect.UNDERLINE
            }
            CodeScene(editor, width = 520, height = 140) { CodeDocumentPanel(documents, document) }.use { scene ->
                runBlocking { kotlinx.coroutines.withTimeout(120_000) { assertNotNull(RustAnalyzer.start(file.filePath)).loaded.first { it } } }
                // Asked after a pause, which passes as frames are drawn.
                scene.renderUntil("the mutable binding underlined") { underlined(1, 12) }
                assertTrue(!underlined(3, 8), "total is not mutable")
                // Typed before it on its line, it stays underlined where it moved, before rust-analyzer answers again.
                ditto.ide.code.onUi { editor.buffer.replace(ditto.ide.code.Place(1, 4), ditto.ide.code.Place(1, 4), "  ") }
                assertTrue(underlined(1, 14), "moved with the edit")
            }
        } finally {
            choices.firstOrNull { it.id == was }?.let(CodeThemes::choose)
            CodeThemes.settle()
        }
    }
}
