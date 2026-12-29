package ditto.ide.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ditto.ide.DocumentStatus
import ditto.ide.LocalStatusPill
import toolkit.files.path
import toolkit.files.filePath
import toolkit.crash.Crashes
import ditto.ide.code.CodeActions
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import ditto.ide.code.Place
import ditto.ide.code.waitFor
import ditto.ide.module.IdeTab
import ditto.ide.textmate.TextMateWarmup
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.assertFalse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The standalone IDE's window, off the screen: a directory's files, tabs, the file in front, the save prompt. */
class IdeWindowTest {
    private val directory = Files.createTempDirectory("ditto-ide-app")

    @AfterTest
    fun cleanUp() {
        directory.toFile().deleteRecursively()
    }

    private fun write(path: String, text: String): Path = directory.resolve(path).also { it.parent.createDirectories() }.also { it.writeText(text) }

    @Test
    fun theFirstStartAsksWhichKeysAndTheAnswerBindsThem() {
        val workspace = IdeTestWindow(directory, firstStart = true)
        val keymap = workspace.documents.settings.keymap
        assertEquals(listOf("Standard", "IntelliJ IDEA", "VS Code"), keymap.schemes)
        assertTrue(keymap.asking, "no keymap file: the first start asks")
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            scene.frames(5)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-first-start-keys.png")) }
            keymap.startWith("IntelliJ IDEA")
            scene.frames(5)
            assertFalse(keymap.asking)
            assertEquals(ditto.ide.code.keysHere("Alt+F7"), keymap.label(ditto.ide.IdeKeys.of(ditto.ide.CODE_KEYS, "find-usages")))
            assertEquals(ditto.ide.code.keysHere("Double Shift"), keymap.label(com.isycat.editormodule.Command.QUICK_SEARCH))
        }
    }

    @Test
    fun theMousesBackAndForwardStepOpenFilesAloneAndNeverOpenAClosedOne() {
        val text = (1..60).joinToString("\n") { "line $it" }
        val files = listOf("A.txt", "B.txt", "C.txt").map { write(it, text) }
        val workspace = IdeTestWindow(directory)
        val (a, b, c) = files.map { file ->
            workspace.open(file)
            assertNotNull(workspace.front)
        }
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            fun step(back: Boolean) {
                scene.sideButton(900f, 400f, back)
                scene.frames(5)
            }
            scene.frames(5)
            workspace.front = b
            scene.frames(5)
            workspace.code.documents.navigation.jump { b.editor.selectOne(Place(40, 0)) }
            workspace.documents.close(workspace.code.tabOf(b))
            scene.frames(5)
            for (back in listOf(true, true, true, false, false, false)) {
                step(back)
                assertEquals(listOf(a, c), workspace.tabs, "nothing opened")
            }
        }
        workspace.close()
    }

    @Test
    fun theMousesBackAndForwardRetraceADefinitionGoneToInAnotherFile() {
        val text = (1..60).joinToString("\n") { "line $it" }
        val workspace = IdeTestWindow(directory)
        val a = write("A.txt", text)
        val b = write("B.txt", text)
        workspace.open(a)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            fun step(back: Boolean): String {
                scene.sideButton(900f, 400f, back)
                scene.frames(5)
                return "${workspace.front?.name}:${workspace.front?.editor?.primary?.caret?.line}"
            }
            scene.frames(5)
            workspace.front!!.editor.selectOne(Place(10, 0))
            // Go to a definition in another file, then in that file.
            workspace.code.documents.navigation.jump { workspace.code.documents.openFile(b.filePath)!!.editor.selectOne(Place(30, 0)) }
            scene.frames(5)
            workspace.code.documents.navigation.jump { workspace.front!!.editor.selectOne(Place(50, 0)) }
            assertEquals(listOf("B.txt:30", "A.txt:10"), List(2) { step(back = true) })
            assertEquals(listOf("B.txt:30", "B.txt:50"), List(2) { step(back = false) })
        }
        workspace.close()
    }

    @Test
    fun findInFilesOpensOnceAndTakesWhatIsTyped() {
        val game = write("src/Game.kt", "val count = 1\nval total = count + 1\n")
        val workspace = IdeTestWindow(directory)
        workspace.open(game)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            scene.frames(5)
            // Opened as the menu opens it, with the code in front, which draws it too.
            val find = workspace.code.projectFind
            find.open(null)
            scene.frames(5)
            assertTrue(find.visible, "Find in Files opens")
            // Every key typed reaches its field, one after another.
            scene.type("count")
            scene.frames(5)
            assertEquals("count", find.query.text)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-find.png")) }
        }
        workspace.close()
    }

    @Test
    fun theStatusPillsLanguageSetsTheFilesLanguageWhichItOpensInAgain() {
        val config = write("deploy/settings.conf", "name: dittocode\nversion: 3\nplatforms:\n  - windows\n  - linux\n  - macos\n")
        val workspace = IdeTestWindow(directory)
        workspace.open(config)
        val document = assertNotNull(workspace.front)
        assertEquals(Language.PLAIN, document.editor.language, "read by its name at first")
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            scene.frames(5)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-language-status.png")) }
            // The status pill's last entry, the language, at the window's bottom right.
            scene.click(STATUS_LANGUAGE_X, STATUS_Y)
            scene.frames(5)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-language-open.png")) }
            scene.type("yml")
            scene.frames(5)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-language-picker.png")) }
            scene.key(java.awt.event.KeyEvent.VK_ENTER, char = '\n')
            scene.frames(5)
            scene.renderUntil("YAML colours") { !document.editor.standingIn }
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-language-yaml.png")) }
        }
        assertEquals(ditto.ide.code.languages.YamlLanguage, document.editor.language, "set by hand")
        assertTrue(document.languageChosen)
        workspace.close()
        // Opened again, as after a restart: in the language it was set to.
        val reopened = IdeTestWindow(directory)
        reopened.open(config)
        assertEquals(ditto.ide.code.languages.YamlLanguage, reopened.front?.editor?.language, "opens as it was set")
        // Renamed in the files, its directory too, it keeps the language it was set to.
        val renamed = assertNotNull(reopened.files.rename(directory.resolve("deploy").filePath, "release")?.path)
        assertEquals(ditto.ide.code.languages.YamlLanguage, reopened.front?.editor?.language, "follows its directory's rename")
        assertEquals(renamed.resolve("settings.conf").filePath, reopened.front?.file)
        // Auto detect sets it back to what its name says, and it opens so again.
        reopened.front!!.chooseLanguage(null)
        assertEquals(Language.PLAIN, reopened.front?.editor?.language)
        reopened.close()
        val third = IdeTestWindow(directory)
        third.open(directory.resolve("release/settings.conf"))
        assertEquals(Language.PLAIN, third.front?.editor?.language)
        third.close()
    }

    @Test
    fun typingGoesOnInTheFileOnceThePillsLanguagePickerIsClosed() {
        val workspace = IdeTestWindow(directory)
        workspace.open(write("settings.conf", "name: dittocode\n"))
        val document = assertNotNull(workspace.front)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            scene.frames(5)
            scene.click(STATUS_LANGUAGE_X, STATUS_Y)
            scene.frames(5)
            scene.type("ab")
            assertEquals("name: dittocode\n", document.text, "the picker is open and has the keys")
            // The first empties its field, the second closes it.
            repeat(2) {
                scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
                scene.frames(5)
            }
            scene.type("x")
            assertEquals("xname: dittocode\n", document.text)
        }
        workspace.close()
    }

    @Test
    fun thePickersEveryFileSetsTheLanguageOfEachFileWithTheExtension() {
        val first = write("deploy/first.conf", "name: first\n")
        val second = write("deploy/second.conf", "name: second\nlist:\n  - a\n")
        val workspace = IdeTestWindow(directory)
        workspace.open(first)
        val behind = assertNotNull(workspace.front)
        workspace.open(second)
        val front = assertNotNull(workspace.front)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            scene.frames(5)
            scene.click(STATUS_LANGUAGE_X, STATUS_Y)
            scene.frames(5)
            scene.key(java.awt.event.KeyEvent.VK_E, java.awt.event.InputEvent.ALT_DOWN_MASK)
            scene.type("yml")
            scene.frames(5)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-language-every-file.png")) }
            scene.key(java.awt.event.KeyEvent.VK_ENTER, char = '\n')
            scene.frames(5)
        }
        assertEquals(ditto.ide.code.languages.YamlLanguage, front.editor.language)
        assertEquals(ditto.ide.code.languages.YamlLanguage, behind.editor.language, "the file open behind it too")
        assertTrue(!front.languageChosen, "set for the extension, not the file alone")
        workspace.close()
        val made = write("deploy/third.conf", "a: 1\n")
        val again = IdeTestWindow(directory)
        again.open(made)
        assertEquals(ditto.ide.code.languages.YamlLanguage, again.front?.editor?.language, "a new file with it opens so")
        again.front!!.chooseLanguage(null, everyFile = true)
        assertEquals(Language.PLAIN, again.front?.editor?.language, "and auto detect for every file sets them back")
        again.close()
    }

    @Test
    fun aRightClickInTheFilesMakesANewFileThatOpens() {
        write("src/Game.kt", "val count = 1\n")
        val workspace = IdeTestWindow(directory)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            scene.frames(5)
            // Beside the rows, low in the file pane: the top directory's menu, opening where the click was.
            scene.rightClick(60f, 600f)
            scene.frames(5)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-tree-menu.png")) }
            // Its first entry, New file.
            scene.click(110f, 614f)
            scene.frames(5)
            scene.type("notes/Plan.md")
            scene.key(java.awt.event.KeyEvent.VK_ENTER, char = '\n')
            scene.frames(5)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-new-file.png")) }
            val made = directory.resolve("notes/Plan.md")
            assertTrue(Files.exists(made), "the file is made")
            assertEquals(made.filePath, workspace.front?.file, "and opens in front")
            assertNull(workspace.said, "made once, nothing said")
        }
        workspace.close()
    }

    @Test
    fun aClickOnAFileOpensAPreviewTabTheNextClickReplacesUntilItIsClickedInOrTypedIn() {
        val a = write("a.txt", "a\n")
        val b = write("b.txt", "b\n")
        val c = write("c.txt", "c\n")
        val d = write("d.txt", "d\n")
        val workspace = IdeTestWindow(directory)
        fun names() = workspace.tabs.map { it.name }
        workspace.files.preview(a.filePath)
        assertEquals(listOf("a.txt"), names())
        assertTrue(workspace.previews(workspace.tabs.single()), "the first click opens a preview")
        workspace.files.preview(b.filePath)
        assertEquals(listOf("b.txt"), names(), "the next click replaces it")
        // Scrolling in it keeps it a preview.
        val front = assertNotNull(workspace.front)
        front.editor.scrollY = 40f
        assertTrue(workspace.previews(front), "scrolled, it is still a preview")
        // A click in its code (which takes the keyboard) keeps it.
        workspace.code.documents.focused(front)
        assertTrue(!workspace.previews(front))
        workspace.files.preview(c.filePath)
        assertEquals(listOf("b.txt", "c.txt"), names(), "a kept tab stays, the new file beside it")
        // Typing in a preview keeps it.
        val typed = assertNotNull(workspace.front)
        CodeActions.type(typed.editor, "x")
        workspace.files.preview(d.filePath)
        assertEquals(listOf("b.txt", "c.txt", "d.txt"), names(), "an edited preview is never replaced")
        // A second click soon on the same file keeps it; a file already open is not re-previewed.
        workspace.files.keep(d.filePath)
        assertTrue(!workspace.previews(workspace.tabs.last()))
        workspace.files.preview(b.filePath)
        assertEquals(3, workspace.tabs.size)
        workspace.close()
    }

    @Test
    fun aMarkdownFileWithALongTrademarkedLineOpensAsAPreviewFromTheFileTreeAndLeavesItsOpenTrail() {
        // The shape of the file that crashed on open: a 994-character line with three ™, and bold and italic markers.
        val long = "Dittocode™ " + "a long line of prose that keeps going, with a second mark™ and a third™ ".repeat(13)
        val tenets = write("project-tenets.md", "# Tenets\n\n**Bold** and *italic* words.\n\n$long\n\n- one\n- two\n")
        val other = write("other.txt", "other\n")
        val workspace = IdeTestWindow(directory)
        workspace.files.preview(other.filePath)
        workspace.files.preview(tenets.filePath)
        assertEquals(listOf("project-tenets.md"), workspace.tabs.map { it.name }, "the preview replaced the first")
        assertTrue(workspace.previews(workspace.tabs.single()))
        assertEquals(tenets.filePath, workspace.front?.file)
        val steps = Crashes.context.snapshot().first { it.first == "opening a file" }.second
        assertTrue(steps.any { it.startsWith("open requested: project-tenets.md") }, "the open is on the trail: $steps")
        assertTrue(steps.any { it.startsWith("document made: project-tenets.md") }, "and the document made: $steps")
        workspace.close()
    }

    /**
     * Regression test for `project-tenets.md`: opens from the directory and draws in each of its views, moving the
     * caret through it, each view completing within seconds.
     */
    @Test
    fun theMarkdownFileThatEndedTheIdeOnOpenOpensAndDrawsInEveryView() {
        // Its animated picture is on the web, which a check never reads (what it reads would differ by machine): it stands
        // as a picture not found. On the web it animates as a browser shows it, a frame each 100 ms, by design.
        val text = assertNotNull(IdeWindowTest::class.java.getResource("/markdown/project-tenets.md")).readText()
            .replace(Regex("""(!\[[^\]]*\])\(https?://[^)]*\)"""), "$1(not-here.gif)")
        val tenets = write("project-tenets.md", text)
        val workspace = IdeTestWindow(directory)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            workspace.open(tenets)
            val document = assertNotNull(workspace.front)
            val modes = assertNotNull(document.modes)
            val each = listOf(com.isycat.editormodule.ui.DocumentMode.Source, com.isycat.editormodule.ui.DocumentMode.Split) + modes.views.map { com.isycat.editormodule.ui.DocumentMode.View(it) }
            for (mode in each) {
                val started = System.nanoTime()
                modes.choose(mode)
                scene.frames(5)
                for (at in listOf(0, text.indexOf("Pefagevu"), text.indexOf("![epor"), text.length)) {
                    document.editor.selectOne(document.editor.buffer.placeOf(at))
                    scene.frames(1)
                }
                val seconds = (System.nanoTime() - started) / 1e9
                assertTrue(seconds < 20, "$mode drawn in $seconds s")
                // At rest it asks for no frames other than caret blinks (regression guard against idle redraw loops).
                // Settled first: what it started (colouring, pictures loading) ends, on a slow machine too; never
                // settling is the freeze.
                var quiet = 0
                var waited = 0
                while (quiet < 30) {
                    Thread.sleep(16)
                    scene.frames(1)
                    quiet = if (scene.wantsFrame) 0 else quiet + 1
                    assertTrue(++waited < 1200, "$mode never came to rest: it asked for frames for 20 s")
                }
                var asked = 0
                val resting = System.nanoTime()
                // What changes at rest, named, so a frame asked for says what asked.
                val changed = java.util.concurrent.ConcurrentHashMap<String, Int>()
                val watching = androidx.compose.runtime.snapshots.Snapshot.registerApplyObserver { objects, _ ->
                    for (o in objects) changed.merge(o.toString().replace(Regex("@[0-9a-f]+"), "").take(120), 1, Int::plus)
                }
                repeat(120) {
                    // A refresh's time apart, as a screen shows them: what runs on the clock gets its time.
                    Thread.sleep(16)
                    scene.frames(1)
                    if (scene.wantsFrame) asked++
                }
                watching.dispose()
                if (asked > 1) println("rest $mode changed: " + changed.entries.sortedByDescending { it.value }.take(12).joinToString { "${it.key} x${it.value}" })
                // The caret blinks on the clock, every 530 ms however fast the frames ran: a frame each, and two more.
                val blinks = ((System.nanoTime() - resting) / 530_000_000L).toInt()
                println("rest $mode: settled after $waited frames; then $asked of 120 frames asked for in $blinks blinks' time")
                assertTrue(asked <= blinks + 2, "$mode at rest asked for $asked of 120 frames in $blinks blinks' time")
            }
        }
        workspace.close()
    }

    @Test
    fun ctrlSpaceInTheTextOpensQuickSearchAndCtrlShiftSpaceSuggests() {
        val settings = write("settings.yaml", "a: &first 1\nb: *\n")
        val workspace = IdeTestWindow(directory)
        workspace.open(settings)
        val front = assertNotNull(workspace.front)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            scene.frames(5)
            scene.click(900f, 400f)
            front.editor.selectOne(Place(1, 4))
            scene.frames(5)
            val control = java.awt.event.InputEvent.CTRL_DOWN_MASK
            scene.key(java.awt.event.KeyEvent.VK_SPACE, control or java.awt.event.InputEvent.SHIFT_DOWN_MASK, ' ')
            scene.renderUntil("the anchor offered") { front.commands.offered() == listOf("first") }
            assertFalse(workspace.searching, "asking for suggestions opened quick search")
            scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
            scene.frames(5)
            // On macOS the Control key with Space is the host's to bind; Cmd+K is quick search there.
            if (!ditto.ide.code.onMac) {
                scene.key(java.awt.event.KeyEvent.VK_SPACE, control, ' ')
                scene.frames(5)
                assertTrue(workspace.searching, "Ctrl+Space in the text did not open quick search")
                assertEquals("a: &first 1\nb: *\n", front.editor.text, "Ctrl+Space typed into the text")
            }
        }
        workspace.close()
    }

    @Test
    fun findInFilesOpensByItsKeyWithNoFileInFrontAndInPreferences() {
        val workspace = IdeTestWindow(directory)
        val keys = com.isycat.editormodule.host.InputRouter(workspace.documents, toolkit.ui.TextFocus()) {}
        val chord = ditto.ide.IdeKeys.of(ditto.ide.CODE_KEYS, CodeEditor.FIND_IN_FILES).defaults.first()
        val find = workspace.code.projectFind
        assertEquals(null, workspace.front)
        assertTrue(keys.only(chord) && find.visible, "with no file in front")
        find.close()
        workspace.documents.openPreferences()
        assertTrue(keys.only(chord) && find.visible, "in Preferences")
        workspace.close()
    }

    @Test
    fun theFilesShowBesideADirectoryAloneAndQuickSearchShowsAFileAsTheyDo() {
        val place = object : com.isycat.editormodule.extension.PanelPlace {
            lateinit var window: IdeTestWindow
            override val documents get() = window.documents.documentContext
        }
        place.window = IdeTestWindow()
        assertFalse(ditto.ide.module.FilesPanel.showsAlone(place), "beside the start page")
        place.window.close()
        place.window = IdeTestWindow(directory)
        assertTrue(ditto.ide.module.FilesPanel.showsAlone(place), "with a directory open")
        for (name in listOf("Main.kt", "data.csv", "picture.png", "plain")) {
            val file = directory.resolve(name).filePath
            val mark = ditto.ide.FileMark.of(file)
            val shown = assertNotNull(toolkit.ui.FileIcons.of(file), name)
            assertEquals(mark, ditto.ide.FileMark(shown.icon, shown.color), name)
        }
        place.window.close()
    }

    @Test
    fun altSpaceOpensQuickSearchWhichOpensAFileAndCtrlKRunsACodeCommand() {
        val game = write("src/Game.kt", "val a = 1\n")
        write("src/Other.kt", "val b = 2\n")
        val workspace = IdeTestWindow(directory)
        workspace.open(game)
        val front = assertNotNull(workspace.front)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            scene.frames(5)
            scene.renderUntil("the directory's files read") { workspace.documents.directoryFiles.size == 2 }
            // The keyboard in the code, as a click there puts it.
            scene.click(700f, 300f)
            scene.frames(5)
            // Alt+Space, and the space it types after it, which the code does not get; macOS types one of its own with it, and has Cmd+K.
            if (ditto.ide.code.onMac) scene.key(java.awt.event.KeyEvent.VK_K, ditto.ide.code.COMMAND_MASK)
            else scene.key(java.awt.event.KeyEvent.VK_SPACE, java.awt.event.InputEvent.ALT_DOWN_MASK, ' ')
            scene.frames(5)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-quick-search.png")) }
            scene.type("Other.kt")
            scene.frames(5)
            scene.key(java.awt.event.KeyEvent.VK_ENTER, char = '\n')
            scene.frames(5)
            assertEquals("Other.kt", workspace.front?.name, "quick search found the file and opened it")
            assertEquals("val a = 1\n", front.editor.text, "Alt+Space typed nothing into the code")
            workspace.front = front
            scene.frames(5)
            scene.click(700f, 300f)
            front.editor.selectOne(Place(0, 0))
            scene.frames(5)
            scene.key(java.awt.event.KeyEvent.VK_K, ditto.ide.code.COMMAND_MASK)
            scene.frames(5)
            scene.type("Duplicate")
            scene.frames(5)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-quick-search-command.png")) }
            scene.key(java.awt.event.KeyEvent.VK_ENTER, char = '\n')
            scene.frames(5)
            assertEquals("val a = 1\nval a = 1\n", front.editor.text, "the tab's own command ran from it")
        }
        workspace.close()
    }

    @Test
    fun theFilePanesEyeShowsDotfilesOnlyOnceAskedTo() {
        write(".editorconfig", "root = true\n")
        write("README.md", "# A game\n")
        val visibility = toolkit.ui.FileVisibility.shared
        val workspace = IdeTestWindow(directory)
        try {
            CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
                scene.frames(5)
                assertTrue(!visibility.dotfiles, "hidden by default")
                // The eye at the file pane's top right, and its menu's first entry.
                scene.click(EYE_X, EYE_Y)
                scene.frames(5)
                CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-file-visibility.png")) }
                scene.click(EYE_X, EYE_Y + 32f)
                scene.frames(5)
                assertTrue(visibility.dotfiles, "Dotfiles ticked from the eye's menu")
                CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-dotfiles-shown.png")) }
            }
        } finally {
            visibility.showDotfiles(false)
            workspace.close()
        }
    }

    @Test
    fun aTabBroughtForwardOrLeftByAClosedOneTakesTheKeyboard() {
        val first = write("src/First.kt", "val a = 1\n")
        val second = write("src/Second.kt", "val b = 2\n")
        write("src/Third.kt", "val c = 3\n")
        val workspace = IdeTestWindow(directory)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            workspace.open(first)
            scene.frames(5)
            // Opened: its code has the keyboard, with no click.
            scene.type("x")
            scene.frames(3)
            assertEquals("xval a = 1\n", workspace.front?.editor?.text, "a file opened takes the keyboard")
            workspace.open(second)
            scene.frames(5)
            // Ctrl+Tab brings the first forward again, which takes the keys.
            scene.key(java.awt.event.KeyEvent.VK_TAB, java.awt.event.InputEvent.CTRL_DOWN_MASK)
            scene.frames(5)
            assertEquals("First.kt", workspace.front?.name)
            scene.type("y")
            scene.frames(3)
            // Its caret is where it was left, after the x.
            assertEquals("xyval a = 1\n", workspace.front?.editor?.text, "Ctrl+Tab's tab takes the keyboard")
            // Closed, the tab after it comes forward with the keys.
            workspace.open(directory.resolve("src/Third.kt"))
            scene.frames(5)
            scene.key(java.awt.event.KeyEvent.VK_W, ditto.ide.code.COMMAND_MASK)
            scene.frames(5)
            val left = assertNotNull(workspace.front)
            val before = left.editor.text
            scene.type("z")
            scene.frames(3)
            assertEquals(before.length + 1, left.editor.text.length, "the tab left by a closed one takes the keyboard")
            assertEquals(1, left.editor.text.count { it == 'z' }, left.editor.text)
        }
        workspace.close()
    }

    @Test
    fun keysReboundInTheKeymapRunTheCodesAndTheWindowsCommandsAndTheDefaultsHoldWithTheCodeFocused() {
        val game = write("src/Game.kt", "val a = 1\n")
        write("src/Other.kt", "val b = 2\n")
        // The person's keymap, kept in memory alone, as the editor's tests keep theirs.
        val workspace = IdeTestWindow(directory)
        workspace.open(game)
        workspace.open(directory.resolve("src/Other.kt"))
        val front = assertNotNull(workspace.front)
        val keymap = workspace.documents.settings.keymap
        val ctrl = ditto.ide.code.COMMAND_MASK
        val ctrlShift = ctrl or java.awt.event.InputEvent.SHIFT_DOWN_MASK
        // Duplicate on Ctrl+Shift+D in place of Ctrl+D, Close tab on Ctrl+Shift+Q in place of Ctrl+W and Ctrl+F4.
        val duplicate = ditto.ide.IdeKeys.of(ditto.ide.CODE_KEYS, "duplicate-lines")
        keymap.assign(duplicate, toolkit.appshell.keys.KeyChord(java.awt.event.KeyEvent.VK_D, control = true, shift = true), ditto.ide.IdeKeys.all)
        keymap.clear(toolkit.appshell.keys.WindowCommands.CLOSE_TAB)
        keymap.assign(toolkit.appshell.keys.WindowCommands.CLOSE_TAB, toolkit.appshell.keys.KeyChord(java.awt.event.KeyEvent.VK_Q, control = true, shift = true))
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            scene.frames(5)
            scene.click(700f, 300f)
            front.editor.selectOne(Place(0, 0))
            scene.frames(5)
            scene.key(java.awt.event.KeyEvent.VK_D, ctrl)
            scene.frames(3)
            assertEquals("val b = 2\n", front.editor.text, "Ctrl+D no longer duplicates")
            scene.key(java.awt.event.KeyEvent.VK_D, ctrlShift)
            scene.frames(3)
            assertEquals("val b = 2\nval b = 2\n", front.editor.text, "Ctrl+Shift+D duplicates, as the keymap says")
            // Ctrl+Tab still goes to the other tab with the code focused, and Alt+1 hides the files.
            scene.key(java.awt.event.KeyEvent.VK_TAB, java.awt.event.InputEvent.CTRL_DOWN_MASK)
            scene.frames(3)
            assertEquals("Game.kt", workspace.front?.name, "Ctrl+Tab brings the next tab to the front")
            // The tab brought forward, clicked in as the person would.
            scene.click(700f, 300f)
            scene.frames(3)
            val docks = workspace.documents.docks
            val shown = docks.paneShown(com.isycat.editormodule.host.Pane.LEFT)
            scene.key(java.awt.event.KeyEvent.VK_1, java.awt.event.InputEvent.ALT_DOWN_MASK)
            scene.frames(3)
            assertEquals(!shown, docks.paneShown(com.isycat.editormodule.host.Pane.LEFT), "Alt+1 shows or hides the files")
            docks.showPane(com.isycat.editormodule.host.Pane.LEFT, shown)
            // Ctrl+W, no longer Close tab's, leaves the tab; Ctrl+Shift+Q closes it.
            scene.click(700f, 300f)
            scene.frames(3)
            scene.key(java.awt.event.KeyEvent.VK_W, ctrl)
            scene.frames(3)
            assertEquals(2, workspace.tabs.size, "Ctrl+W closes nothing once Close tab is on another key")
            scene.key(java.awt.event.KeyEvent.VK_Q, ctrlShift)
            scene.frames(3)
            assertEquals(listOf("Other.kt"), workspace.tabs.map { it.name }, "Ctrl+Shift+Q closes the tab in front")
            // Ctrl+= draws the interface larger where the code has no fold to expand on it, as in the editor.
            scene.click(700f, 300f)
            scene.frames(3)
            scene.key(java.awt.event.KeyEvent.VK_EQUALS, ctrl)
            scene.frames(3)
            assertEquals(1.1, workspace.documents.settings.interfaceSettings.interfaceSize, "Ctrl+= draws the interface larger")
        }
        workspace.close()
    }

    @Test
    fun theLeftPaneIsTheFilesAloneWithNoTitleOrTabBar() {
        // No "Files" title or tab bar over the files pane. The host draws a dock's tab strip
        // only for two panels or more, so the left pane holds the files alone, each of its docks one panel at most;
        // theFilePanesEyeShowsDotfilesOnlyOnceAskedTo clicks the eye at its place right under the window's bar.
        val workspace = IdeTestWindow(directory)
        val docks = workspace.documents.docks
        for (dock in com.isycat.editormodule.host.Dock.of(com.isycat.editormodule.host.Pane.LEFT)) {
            assertTrue(docks.tabs.getValue(dock).size <= 1, "a tab strip over the left pane: ${docks.tabs.getValue(dock).map { it.name }}")
        }
        assertEquals(listOf("FILES"), com.isycat.editormodule.host.Dock.of(com.isycat.editormodule.host.Pane.LEFT).flatMap { docks.tabs.getValue(it) }.map { it.name })
        workspace.close()
    }

    @Test
    fun altOneHidesAndShowsTheFilesWithTheKeyboardInTheFilesOrInTheCode() {
        write("Plan.md", "# A game\n")
        val workspace = IdeTestWindow(directory)
        val docks = workspace.documents.docks
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            scene.frames(5)
            // Alt, then 1 with Alt held, as the keyboard sends them, twice: hidden, then shown again.
            fun altOneTwice(where: String) {
                assertTrue(docks.paneShown(com.isycat.editormodule.host.Pane.LEFT), "the files shown before ($where)")
                for (shown in listOf(false, true)) {
                    scene.press(java.awt.event.KeyEvent.VK_ALT, java.awt.event.InputEvent.ALT_DOWN_MASK)
                    scene.key(java.awt.event.KeyEvent.VK_1, java.awt.event.InputEvent.ALT_DOWN_MASK)
                    scene.release(java.awt.event.KeyEvent.VK_ALT)
                    scene.frames(3)
                    assertEquals(shown, docks.paneShown(com.isycat.editormodule.host.Pane.LEFT), "Alt+1 with the keyboard $where")
                }
            }
            // In the files: a file clicked there. (With the keyboard nowhere, the window's own hook hears the key,
            // after the scene: this scene has none.)
            pickPlan(scene, workspace)
            altOneTwice("in the files")
            // In the code: clicked in.
            scene.click(700f, 300f)
            scene.frames(3)
            altOneTwice("in the code")
        }
        workspace.close()
    }

    @Test
    fun f2RenamesTheFileClickedInTheFilePane() {
        val plan = write("Plan.md", "# A game\n")
        val workspace = IdeTestWindow(directory)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            scene.frames(5)
            pickPlan(scene, workspace)
            scene.key(java.awt.event.KeyEvent.VK_F2, char = java.awt.event.KeyEvent.CHAR_UNDEFINED)
            scene.frames(5)
            // The name before its extension is picked, so typing replaces it.
            scene.type("Notes")
            scene.key(java.awt.event.KeyEvent.VK_ENTER, char = '\n')
            scene.frames(5)
            java.awt.EventQueue.invokeAndWait {}
            assertTrue(Files.exists(directory.resolve("Notes.md")), "F2 renamed the file clicked")
            assertTrue(!Files.exists(plan), "and it is no longer named as it was")
        }
        workspace.close()
    }

    @Test
    fun theFilePanesKeysAreTheKeymapsAndRenameReboundToShiftF6Renames() {
        val plan = write("Plan.md", "# A game\n")
        val workspace = IdeTestWindow(directory)
        // Rename on Shift+F6, as IntelliJ has it, in place of F2.
        workspace.documents.settings.keymap.assign(com.isycat.editormodule.Command.RENAME, toolkit.appshell.keys.KeyChord(java.awt.event.KeyEvent.VK_F6, shift = true))
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            scene.frames(5)
            pickPlan(scene, workspace)
            scene.key(java.awt.event.KeyEvent.VK_F2)
            scene.frames(5)
            scene.type("Wrong")
            scene.frames(3)
            scene.key(java.awt.event.KeyEvent.VK_ESCAPE)
            scene.frames(3)
            pickPlan(scene, workspace)
            scene.key(java.awt.event.KeyEvent.VK_F6, java.awt.event.InputEvent.SHIFT_DOWN_MASK)
            scene.frames(5)
            scene.type("Notes")
            scene.key(java.awt.event.KeyEvent.VK_ENTER, char = '\n')
            scene.frames(5)
            java.awt.EventQueue.invokeAndWait {}
            assertTrue(Files.exists(directory.resolve("Notes.md")), "Shift+F6 renamed the file chosen")
            assertTrue(!Files.exists(plan))
            assertTrue(!Files.exists(directory.resolve("Wrong.md")), "F2, no longer Rename's, renamed nothing")
        }
        workspace.close()
    }

    /**
     * Clicks down the file pane's left edge till its one file is picked (it opens in front), and again where it is not there
     * yet: the pane reads its files beside the interface, in their own time on a busy machine.
     */
    private fun pickPlan(scene: CodeScene, workspace: IdeTestWindow) {
        val picked = { workspace.front?.name == "Plan.md" }
        waitFor("Plan.md clicked in the file pane", step = {
            var y = 40f
            while (!picked() && y < 400f) {
                scene.click(60f, y)
                scene.frames(3)
                y += 11f
            }
        }, done = picked)
    }

    @Test
    fun ctrlCAndCtrlVCopyTheFileChosenInTheFilePane() {
        write("Plan.md", "# A game\n")
        val workspace = IdeTestWindow(directory)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            scene.frames(5)
            pickPlan(scene, workspace)
            scene.key(java.awt.event.KeyEvent.VK_C, ditto.ide.code.COMMAND_MASK)
            scene.key(java.awt.event.KeyEvent.VK_V, ditto.ide.code.COMMAND_MASK)
            scene.frames(5)
            java.awt.EventQueue.invokeAndWait {}
            assertTrue(Files.exists(directory.resolve("Plan copy.md")), "Ctrl+V pasted the copy beside it")
        }
        workspace.close()
    }

    @Test
    fun enterKeepsTheFileChosenInTheFilePaneAndDeleteAsksToDeleteIt() {
        write("Plan.md", "# A game\n")
        val workspace = IdeTestWindow(directory)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            scene.frames(5)
            pickPlan(scene, workspace)
            assertTrue(workspace.previews(workspace.tabs.single()), "a click opens it as a preview")
            scene.key(java.awt.event.KeyEvent.VK_ENTER, char = '\n')
            scene.frames(5)
            assertTrue(!workspace.previews(workspace.tabs.single()), "Enter keeps its tab")
            scene.key(java.awt.event.KeyEvent.VK_DELETE, char = java.awt.event.KeyEvent.CHAR_UNDEFINED)
            scene.frames(5)
            assertEquals(listOf(directory.resolve("Plan.md").filePath), workspace.files.deleting, "Delete asks about the file chosen")
        }
        workspace.close()
    }

    @Test
    fun aDirectoryOpensWithItsFilesAndAFileOpensInATab() {
        val source = Path.of(System.getProperty("user.dir")).resolve("../ditto-ide/src/jvmTest/resources/conformance/CodeActions.kt").normalize()
        val game = write("src/CodeActions.kt", source.toFile().readText().replace("\r\n", "\n"))
        write("README.md", "# A game\n\nIts notes.\n")
        write("data/levels.json", "{\n  \"levels\": [1, 2, 3]\n}\n")
        write("build/out.txt", "made by a tool\n")
        val workspace = IdeTestWindow(directory)
        // The tree: directories first, then files, by name.
        val names = ditto.ide.module.rows(directory.filePath, androidx.compose.runtime.mutableStateListOf(directory.filePath)).map { it.path.name }
        assertEquals(listOf("build", "data", "src", "README.md"), names)
        workspace.open(game)
        assertEquals(1, workspace.tabs.size)
        val front = assertNotNull(workspace.front)
        assertEquals("src/CodeActions.kt", front.path)
        workspace.open(directory.resolve("README.md"))
        assertEquals(2, workspace.tabs.size)
        assertEquals("README.md", workspace.front?.name)
        workspace.front = front
        front.editor.selectOne(Place(20, 4))
        front.editor.scrollY = 14f * 16f
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            var image = scene.render()
            TextMateWarmup.settle()
            repeat(30) { image = scene.render() }
            CodeScene.captures?.let { scene.save(image, it.resolve("ide-app.png")) }
        }
        // Closing a tab with unsaved text asks first; closing one without does not.
        CodeActions.type(front.editor, "// changed\n")
        val tabOf = workspace.code::tabOf
        workspace.documents.close(tabOf(front))
        assertEquals(listOf<com.isycat.editormodule.extension.EditorDocument>(tabOf(front)), workspace.documents.asking?.documents, "unsaved text: it asks about that file alone")
        workspace.documents.cancelAsked()
        workspace.documents.close(tabOf(assertNotNull(workspace.tabs.firstOrNull { it.name == "README.md" })))
        assertNull(workspace.documents.asking, "nothing unsaved: it closes at once")
        assertTrue(workspace.tabs.size == 1 && workspace.front === front)
        workspace.close()
    }

    /** As README's "in your own status line" has it. */
    @Test
    fun aProgramThatEmbedsItSaysThePillsWordsInItsOwnStatusLine() {
        val program = com.isycat.editormodule.host.EditorProgram(
            id = "embedding", name = "Embedding", directories = true,
            body = { content -> CompositionLocalProvider(LocalStatusPill provides false) { content() } },
            statusBar = { documents ->
                Row(Modifier.fillMaxWidth().height(24.dp).padding(horizontal = 7.dp), Arrangement.End, Alignment.CenterVertically) {
                    (documents.front as? IdeTab)?.let { tab -> DocumentStatus(tab.document) { documents.keysToFront = true } }
                }
            },
        ) {}
        val config = write("settings.conf", "name: dittocode\n")
        val workspace = IdeTestWindow(directory, program = program)
        workspace.open(config)
        val document = assertNotNull(workspace.front)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { workspace.Content() }).use { scene ->
            scene.frames(5)
            scene.click(1375f, 808f)
            assertTrue(workspace.documents.frontTakesKeys, "the document keeps its keys")
            scene.frames(5)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-own-status-line.png")) }
            scene.type("yml")
            scene.frames(5)
            scene.key(java.awt.event.KeyEvent.VK_ENTER, char = '\n')
            scene.frames(5)
            assertEquals(ditto.ide.code.languages.YamlLanguage, document.editor.language)
            scene.type("x")
            assertEquals("xname: dittocode\n", document.text, "typing goes on in it")
        }
        workspace.close()
    }

    private companion object {
        const val EYE_X = 301f
        const val EYE_Y = 54f
        // Where the status pill's language lies in the 1400 by 820 window.
        const val STATUS_LANGUAGE_X = 1350f
        const val STATUS_Y = 793f
    }
}
