package ditto.ide.code

import androidx.compose.ui.graphics.Color
import ditto.ide.code.languages.SlangLanguage
import ditto.ide.textmate.TextMateWarmup
import java.nio.file.Path
import kotlin.io.path.readText
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Themes imported from JetBrains IDEs and VS Code: resolved as those IDEs resolve them, and drawn off the screen to look at. */
class ThemeImportTest {
    private val themes = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/themes")
    private val worktree = Path.of(System.getProperty("user.dir")).parent

    @Test
    fun aSchemeWithADoctypeIsRefusedSoNothingIsFetchedOrExpanded() {
        val hostile = """
            <?xml version="1.0"?>
            <!DOCTYPE scheme [ <!ENTITY secret SYSTEM "file:///C:/Windows/win.ini"> ]>
            <scheme name="&secret;" version="142" parent_scheme="Darcula"><colors/></scheme>
        """.trimIndent()
        assertTrue(runCatching { JetBrainsSchemes.load(hostile, "hostile.icls") }.isFailure)
    }

    @Test
    fun aJetBrainsSchemeResolvesAsIntelliJResolvesIt() {
        val isycat = JetBrainsSchemes.load(themes.resolve("isycat.icls"))
        assertEquals("isycat", isycat.name)
        // Her scheme's own: block comments in lavender.
        assertEquals(Color(0xFF8A87BE), isycat.style(DefaultKeys.BLOCK_COMMENT).foreground)
        // A Slang comment falls back to it, as a key the scheme leaves out falls back in IntelliJ.
        assertEquals(Color(0xFF8A87BE), isycat.style(SlangLanguage.BLOCK_COMMENT).foreground)
        // DEFAULT_FUNCTION_CALL is marked to inherit, so it takes DEFAULT_IDENTIFIER's.
        assertEquals(isycat.style(DefaultKeys.IDENTIFIER), isycat.style(DefaultKeys.FUNCTION_CALL))
        // Darcula's own, where the scheme says nothing: Darcula's caret row.
        assertEquals(Color(0xFF1F1E1F), isycat.palette.caretRow, "her scheme gives the caret row its own colour")
        val darcula = JetBrainsSchemes.darcula
        assertEquals(Color(0xFF323232), darcula.palette.caretRow)
        assertEquals(Color(0xFFCC7832), darcula.style(DefaultKeys.KEYWORD).foreground)
        assertTrue(darcula.style(DefaultKeys.KEYWORD).bold.not())
        // Kotlin's additions to Darcula: named arguments blue.
        assertEquals(Color(0xFF467CDA), darcula.style(HighlightKey.of("KOTLIN_NAMED_ARGUMENT")).foreground)
    }

    @Test
    fun vsCodeSettingsLayerAsVsCodeLayersThem() {
        val settings = ditto.ide.textmate.VsCodeSettings.parse(
            """
            "editor.tokenColorCustomizations": {
                "comments": "#111111",
                "textMateRules": [{ "scope": "comment", "settings": { "foreground": "#222222" } }],
                "[Dark 2026]": { "comments": "#333333", "textMateRules": [{ "scope": "comment.line", "settings": { "foreground": "#444444" } }] },
                "[Other]": { "comments": "#999999" },
                "[*2026]": { "textMateRules": [{ "scope": "string", "settings": { "foreground": "#555555" } }] }
            },
            "workbench.colorCustomizations": {
                "editor.background": "#101010",
                "editorCursor.foreground": "default",
                "[Dark*]": { "editor.foreground": "#EEEEEE" }
            }
            """.trimIndent(),
        )
        val theme = assertNotNull(VsCodeThemes.bundled("Dark 2026")).customized(settings)
        // In each of the general and the theme's own: the groups, then the rules, so a rule wins where both name a scope.
        assertEquals(
            listOf(
                "comment" to "#111111", "punctuation.definition.comment" to "#111111", "comment" to "#222222",
                "comment" to "#333333", "punctuation.definition.comment" to "#333333", "comment.line" to "#444444", "string" to "#555555",
            ),
            theme.rules().takeLast(7).map { it.scope to it.foreground },
        )
        assertEquals("#101010", theme.color("editor.background"))
        assertEquals("#EEEEEE", theme.color("editor.foreground"), "[Dark*] names Dark 2026")
        assertEquals("#AEAFAD", theme.color("editorCursor.foreground"), "`default` is VS Code's own colour, not the theme's")
    }

    @Test
    fun vsCodeSettingsLayTheirCustomisationsOverTheDefaultTheme() {
        val green = VsCodeThemes.fromSettings(themes.resolve("green.vscode-settings.jsonc").readText(), "green", "test", install = null)
        assertNotNull(green.textMate)
        val font = assertNotNull(green.font)
        assertEquals("Source Code Pro", font.families.first())
        assertEquals(13f, font.size)
        assertEquals(18f, font.lineSpacing, "13 × 1.4, rounded, as VS Code works it out")
        assertEquals(Color(0xFF121314), green.palette.background, "Dark 2026's editor background")
        val purple = VsCodeThemes.fromSettings(themes.resolve("purple.vscode-settings.jsonc").readText(), "purple", "test", install = null)
        // The caret's line as Dark 2026 has it: a background, so no border round it.
        assertEquals(Color(0xFF242526), purple.palette.caretRow)
        assertNull(purple.palette.caretRowBorder)
    }

    @Test
    fun theThemesLookAsTheyShould() {
        val captures = CodeScene.captures ?: return
        val shader = worktree.resolve("ditto-ide/src/jvmTest/resources/conformance/foliage_material.slang").readText()
        val kotlin = worktree.resolve("ditto-ide/src/jvmMain/kotlin/ditto/ide/code/CodeActions.kt").readText()
        val cases = listOf(
            "ditto" to Themes.DITTO_DARK,
            "one-dark-pro" to VsCodeThemes.theme(VsCodeThemes.oneDarkPro()),
            "one-dark-pro-night-flat" to VsCodeThemes.theme(VsCodeThemes.oneDarkPro(nightFlat = true)),
            "github-dark-default" to VsCodeThemes.theme(VsCodeThemes.githubDark()),
            "dracula" to VsCodeThemes.theme(VsCodeThemes.dracula()),
            "ayu-dark" to VsCodeThemes.theme(VsCodeThemes.ayuDark()),
            "islands-dark" to JetBrainsSchemes.islandsDark,
            "isycat" to JetBrainsSchemes.load(themes.resolve("isycat.icls"), CodeFont(listOf("Source Code Pro"), 13f, 1.2f)),
            "purple" to VsCodeThemes.fromSettings(themes.resolve("purple.vscode-settings.jsonc").readText(), "purple", "test"),
            "green" to VsCodeThemes.fromSettings(themes.resolve("green.vscode-settings.jsonc").readText(), "green", "test"),
        )
        val samples = listOf(
            Triple("slang", shader, SlangLanguage),
            Triple("kotlin", kotlin, Language.forFile("x.kt")),
            Triple("yaml", worktree.resolve("ditto-ide/src/jvmTest/resources/conformance/Tree.yaml").readText(), Language.forFile("x.yaml")),
            Triple("json", themes.resolve("green.vscode-settings.jsonc").readText().let { "{\n$it\n}" }, Language.forFile("x.json")),
            Triple("markdown", worktree.resolve("ditto-ide/src/jvmTest/resources/conformance/editor.md").readText(), Language.forFile("x.md")),
            Triple("rust", RUST, Language.forFile("x.rs")),
        )
        for ((name, theme) in cases) {
            for ((file, text, language) in samples) {
                val editor = CodeEditor(text, language)
                CodeScene(editor, theme, width = 1400, height = 900).use { scene ->
                    editor.selectOne(Place(20, 4))
                    val scroll = if (file == "slang" || file == "kotlin") 18f * 16f else 0f
                    editor.scrollY = scroll
                    var image = scene.render()
                    // Grammars are made ready off the interface's thread, then slow ones read a slice a frame: draw
                    // until they have caught up.
                    TextMateWarmup.settle()
                    repeat(60) { if (editor.standingIn || !editor.highlighter.caughtUp) image = scene.render() }
                    assertFalse(editor.standingIn, "$name $file is coloured")
                    // The language's fold regions are found off the interface's thread too, and those that start
                    // collapsed (Markdown's long link addresses) collapse once given: draw until they are, then once more.
                    if (language.folding != null) {
                        val deadline = System.nanoTime() + 30_000_000_000
                        while (!editor.folds.given && System.nanoTime() < deadline) scene.render()
                        assertTrue(editor.folds.given, "$name $file has its fold regions")
                        image = scene.render()
                    }
                    // The frames drawn so far differ from run to run: scroll again once the regions have folded (where
                    // it stood after folding depended on when they came), draw until nothing still moves, then show the
                    // caret afresh, as a key does, since it blinks on the scene's clock.
                    editor.scrollY = scroll
                    repeat(600) { if (scene.wantsFrame) scene.render().close() }
                    editor.selectOne(Place(19, 0))
                    scene.render().close()
                    editor.selectOne(Place(20, 4))
                    image = scene.render()
                    scene.save(image, captures.resolve("theme-$name-$file.png"))
                }
            }
        }
        // Kotlin under a JetBrains scheme once its analysis has run: the corpus' CodeActions.kt among the sources kept
        // beside it, as IntelliJ's dump of it was made.
        val corpus = worktree.resolve("ditto-ide/src/jvmTest/resources/conformance")
        val text = corpus.resolve("CodeActions.kt").readText().replace("\r\n", "\n")
        val context = java.util.zip.ZipInputStream(java.nio.file.Files.newInputStream(corpus.resolve("CodeActions.context.zip"))).use { zip ->
            generateSequence { zip.nextEntry }.map { ditto.ide.code.kotlin.KotlinAnalysis.Source(it.name, zip.readAllBytes().decodeToString().replace("\r\n", "\n")) }.toList()
        }
        val stdlib = System.getProperty("java.class.path").split(java.io.File.pathSeparator).filter { java.nio.file.Path.of(it).fileName.toString().matches(Regex("""kotlin-stdlib-\d.*\.jar""")) }.map { java.io.File(it) }
        // The uses of `single` highlighted with the caret on it, as IntelliJ highlights the element under the caret.
        val singleAt = text.indexOf("single != null")
        // The Alt+Enter list with the caret in a call's arguments, the light bulb on its line.
        val callAt = text.indexOf("pairs, single)")
        var actions = emptyList<ditto.ide.code.kotlin.KotlinIntentions.Action>()
        val (marks, under) = ditto.ide.code.kotlin.KotlinAnalysis(stdlib).use { analysis ->
            val resolved = analysis.analyse(ditto.ide.code.kotlin.KotlinAnalysis.Source("CodeActions.kt", text), context)!!
            actions = ditto.ide.code.kotlin.KotlinIntentions.at(resolved, callAt)
            ditto.ide.code.kotlin.KotlinColours.byLine(text, ditto.ide.code.kotlin.KotlinColours.marks(resolved)) to
                ditto.ide.code.kotlin.KotlinOccurrences.at(resolved, singleAt).orEmpty()
        }
        assertTrue(actions.isNotEmpty(), "actions in the call's arguments")
        assertTrue(under.size >= 3, "the uses of `single`: ${under.size}")
        val isycat = JetBrainsSchemes.load(themes.resolve("isycat.icls"), CodeFont(listOf("Source Code Pro"), 13f, 1.2f))
        val editor = CodeEditor(text, Language.forFile("x.kt"))
        CodeScene(editor, isycat, width = 1400, height = 900).use { scene ->
            editor.selectOne(Place(20, 4))
            editor.scrollY = 18f * 16f
            scene.render()
            editor.mark(marks)
            var image = scene.render()
            repeat(60) { if (!editor.highlighter.caughtUp) image = scene.render() }
            scene.save(image, captures.resolve("theme-isycat-kotlin-analysed.png"))
            editor.selectOne(editor.buffer.placeOf(singleAt))
            editor.markOver(ditto.ide.code.kotlin.KotlinOccurrenceMarks.byLine(text, under))
            image = scene.render()
            scene.save(image, captures.resolve("theme-isycat-kotlin-caret.png"))
        }
        val bulbEditor = CodeEditor(text, Language.forFile("x.kt"))
        val callPlace = bulbEditor.buffer.placeOf(callAt)
        CodeScene(bulbEditor, isycat, width = 1400, height = 900, content = { focus ->
            CodeView(bulbEditor, isycat, bulb = CodeBulb(callPlace.line, BulbKind.INTENTION), focusRequester = focus) { layout ->
                val under = layout.caretRect(callPlace)
                toolkit.ui.EditorPopup(offset = androidx.compose.ui.unit.IntOffset(under.left.toInt(), (under.bottom + 2).toInt())) {
                    ditto.ide.IntentionRows(actions.map { ditto.ide.IntentionRow(it.text, if (it.kind == ditto.ide.code.kotlin.KotlinActionKind.INTENTION) BulbKind.INTENTION else BulbKind.QUICK_FIX) }, 0) {}
                }
            }
        }).use { scene ->
            bulbEditor.selectOne(callPlace)
            bulbEditor.scrollY = 18f * 16f
            scene.render()
            bulbEditor.mark(marks)
            var image = scene.render()
            repeat(60) { if (!bulbEditor.highlighter.caughtUp) image = scene.render() }
            scene.save(image, captures.resolve("theme-isycat-kotlin-intentions.png"))
        }
    }

    private companion object {
        val RUST = """
            //! A crate's own doc.
            use std::collections::HashMap;

            /// A point with a name.
            #[derive(Debug, Clone)]
            pub struct Point<'a> { pub x: f32, pub y: f32, name: &'a str }

            impl<'a> Point<'a> {
                pub fn new(x: f32, y: f32, name: &'a str) -> Self { Self { x, y, name } }
                fn length(&self) -> f32 { (self.x * self.x + self.y * self.y).sqrt() }
            }

            fn main() {
                let mut seen: HashMap<String, i32> = HashMap::new();
                let raw = r#"a "raw" string"#;
                for i in 0..10u8 { seen.insert(format!("{i}"), i as i32 * 2); }
                println!("{:?} {}", Point::new(1.0, 2.5e3, "p"), raw);
                match seen.get("3") { Some(v) if *v > 2 => println!("{v}"), _ => {} }
            }
        """.trimIndent()
    }
}
