package ditto.ide.app

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Tone
import com.isycat.editormodule.Log
import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.PanelPlace
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import com.isycat.editormodule.host.HostPlatform
import ditto.ide.CompletionItem
import ditto.ide.CompletionList
import ditto.ide.Disk
import ditto.ide.DiskFailure
import ditto.ide.DocumentStatus
import ditto.ide.LocalStatusPill
import ditto.ide.ProjectFindContent
import ditto.ide.FileStructureContent
import ditto.ide.FileStructureState
import ditto.ide.ProjectFindState
import ditto.ide.StructureNode
import ditto.ide.code.CodeClipboard
import ditto.ide.code.CodeThemes
import ditto.ide.code.Language
import ditto.ide.code.Place
import ditto.ide.code.TableSort
import ditto.ide.code.Themes
import ditto.ide.csv.CsvModule
import ditto.ide.module.FilesPanel
import ditto.ide.module.IdeCode
import ditto.ide.module.IdeModule
import ditto.ide.module.IdeTab
import ditto.ide.tell
import ditto.ide.tellAt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import toolkit.files.FilePath
import toolkit.files.Product
import toolkit.files.systemFiles
import toolkit.ui.EditorTheme
import toolkit.ui.NoticePlace
import toolkit.ui.NoticeShown
import toolkit.ui.Theme
import kotlin.coroutines.ContinuationInterceptor
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * dittoCODE's views drawn on the CPU at a set size, by the JVM program's code and by the native program's: the start page,
 * the files, a file of each kind, pictures, each view of a Markdown file, what floats over them, and the Preferences pages. The pictures go to the build's
 * `pictures/<target>/`, and `:ditto-ide-program:nativePictures` checks that the two are the same pixels. Kotlin's and Rust's
 * colours that come from their analysis are not in them: it runs beside the program, on both (KotlinAnalysesBridgeTest).
 */
class ViewPicturesTest {
    init {
        // As the program's main does, before anything reads the person's directory.
        Product.start(DittoCodeBrand.ID, DittoCodeBrand.COMPANY)
        installDittoCodeLanguages()
    }

    private val dir = runBlocking { systemFiles.temporaryDirectory("ditto-view-pictures") }
    private val pictures = pictureDirectory()

    private val dialogs = object : HostDialogs {
        override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? = null
        override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = null
    }

    private val program = ideProgram(DittoCodeBrand.NAME, { "A code editor" })
    private val host = onInterface {
        HostDocuments(
            DittoCodeBrand.NAME, HostExtensions.of(listOf(IdeModule(), ditto.ide.images.ImagesModule())), Log(), dialogs,
            CoroutineScope(Dispatchers.Unconfined), platform = picturePlatform(),
        )
    }

    @AfterTest
    fun cleanUp() {
        onInterface { host.documentContext.close() }
        // Windows holds a directory while a program started in it still ends: a language's server is given a second to.
        val since = TimeSource.Monotonic.markNow()
        while (true) try {
            return Disk.deleteTree(dir)
        } catch (held: DiskFailure) {
            if (since.elapsedNow() > 20.seconds) throw held
            runBlocking { delay(50.milliseconds) }
        }
    }

    @Test
    fun everyViewIsDrawn() {
        if (Disk.exists(pictures)) Disk.deleteTree(pictures)
        Disk.createDirectories(pictures)
        onInterface { CodeThemes.ensureLoaded() }
        until("the code theme") { CodeThemes.current.name != Themes.DITTO_DARK.name }
        // Colours still being made ready off the interface's thread come later than a view stands still on a busy machine.
        val names = FILES.keys.map { it.substringAfterLast('/') }
        for (language in Language.all.filter { language -> names.any { it in language.fileNames || it.substringAfterLast('.') in language.extensions } }) {
            until("${language.displayName}'s colours") {
                val colouring = CodeThemes.current.textMate
                colouring == null || !colouring.colours(language) || colouring.readyLexer(language) != null
            }
        }
        picture("start") { checkNotNull(program.start)(host) }
        val pages = host.extensions.preferencesPages
        for (page in pages.flatMap { it.withPages }) picture("preferences-${page.id}") { toolkit.appshell.PreferencesContent(pages, page, Modifier.fillMaxSize()) {} }

        for ((name, text) in FILES) {
            Disk.createDirectories(dir.resolve(name).parent!!)
            Disk.write(dir.resolve(name), text)
        }
        Disk.createDirectories(dir.resolve("pictures"))
        for ((name, bytes) in PICTURES) runBlocking { systemFiles.write(dir.resolve(name), bytes) }
        onInterface { host.openDirectory(dir) }
        for (name in FILES.keys) {
            val tab = opened(name)
            val modes = tab.document.modes
            if (modes == null) picture(tab.title) { tab.Content(Modifier.fillMaxSize()) }
            else modes.order.forEachIndexed { index, mode ->
                onInterface { modes.choose(mode) }
                picture("${tab.title}-${index + 1}") { tab.Content(Modifier.fillMaxSize()) }
            }
        }
        for (name in PICTURES.keys) {
            onInterface { host.preview(dir.resolve(name)) }
            until("$name opened") { host.front?.title == name.substringAfterLast('/') }
            val tab = host.front!!
            picture(tab.title) { tab.Content(Modifier.fillMaxSize()) }
        }
        // What floats over them: find in a file, find in every file, and a table's filters and its find.
        val code = opened("src/Tree.java")
        onInterface { code.document.editor.selectOne(Place(4, 16), Place(4, 21)) }
        picture("find") {
            code.Content(Modifier.fillMaxSize())
            LaunchedEffect(Unit) { code.document.commands.find!!(true) }
        }
        onInterface {
            code.document.editor.selectOne(Place(4, 16), Place(4, 16))
            // The machine's own clipboard holds what other programs last copied, and Paste is grey while it is empty.
            code.document.editor.clipboard = object : CodeClipboard { override var text: String? = "oak" }
        }
        picture("menu", rightPress = Offset(400f, 60f)) { code.Content(Modifier.fillMaxSize()) }
        // As a program that embeds the editors has them: what the pill says in its own status line instead.
        picture("status-line") {
            Column(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalStatusPill provides false) { code.Content(Modifier.weight(1f)) }
                Row(Modifier.fillMaxWidth().height(24.dp).background(Theme.colors.header), Arrangement.End, Alignment.CenterVertically) { DocumentStatus(code.document) }
            }
        }
        // What is told of a document, over it as the window shows it.
        val documents = onInterface { IdeCode.of(host.documentContext).documents }
        val told = listOf<Pair<String, () -> Unit>>(
            "failed" to { documents.follow(code.document, "old/Tree.java") },
            "warning" to { documents.tell("src/Tree.java now holds characters Windows-1252 cannot, so it is saved as UTF-8", Tone.Warning, code.document) },
            "good" to { documents.tell("Renamed count to number in 3 files", Tone.Good, code.document) },
            "quiet" to { documents.tellAt(code.document.editor, "No usages of count found in the project", Tone.Quiet) },
        )
        for ((name, tell) in told) {
            val notice = onInterface { tell(); checkNotNull(host.told(null)) { "$name is not told" } }
            picture("notice-$name") {
                code.Content(Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize()) { NoticePlace { NoticeShown(notice) {} } }
            }
        }
        val offers = List(20) { CompletionItem("height$it", if (it % 3 == 0) "p" else "f", if (it % 3 == 0) Color(0xFFE5C07B) else Color(0xFF61AFEF), if (it % 3 == 0) "Int" else "(of: Tree, at: Int): Double") }
        picture("suggestions", width = 480) { CompletionList(offers, 1, "he") {} }
        val everywhere = ProjectFindState({ dir }, { emptyMap() }, { null })
        onInterface { everywhere.open("oak") }
        runBlocking { everywhere.search() }
        // Out of its popup, which would keep the keyboard, whose caret blinks.
        picture("find-in-files", width = 480) { ProjectFindContent(everywhere) }
        val structure = FileStructureState()
        onInterface { structure.open(code.document.editor) { listOf(StructureNode("Tree", null, "C", Color(0xFF7FD1B9), Place(0, 0), Place(0, 0), Place(9, 0), listOf(StructureNode("grow", "(by: Int): Tree", "f", Color(0xFF61AFEF), Place(4, 0), Place(4, 0), Place(5, 0))))) } }
        runBlocking { structure.load() }
        picture("file-structure") { FileStructureContent(structure) }
        val sheet = opened("data/trees.csv")
        val table = CsvModule.table(sheet.document)!!
        onInterface {
            sheet.document.modes!!.run { choose(order.first()) }
            table.sort = listOf(TableSort(1, descending = true))
            table.filters[1] = ">=5"
            table.filtering = true
        }
        picture("table-filter") { sheet.Content(Modifier.fillMaxSize()) }
        onInterface {
            table.showFind(true, replace = true)
            table.find = table.find.copy(text = "oak")
        }
        picture("table-find") { sheet.Content(Modifier.fillMaxSize()) }
        val place = object : PanelPlace {
            override val documents: DocumentContext get() = host.documentContext
        }
        picture("files", width = 480) { FilesPanel.Content(place, Modifier.fillMaxSize()) }
    }

    /** The tab of the file [name], brought to the front. */
    private fun opened(name: String): IdeTab {
        onInterface { host.preview(dir.resolve(name)) }
        until("$name opened") { host.front?.title == name.substringAfterLast('/') }
        return host.front as IdeTab
    }

    private fun until(what: String, done: () -> Boolean) {
        val since = TimeSource.Monotonic.markNow()
        while (!onInterface(done)) {
            check(since.elapsedNow() < 60.seconds) { "$what: not after 60 s" }
            runBlocking { delay(5.milliseconds) }
        }
    }

    /**
     * Draws [content] until it stays as it is with nothing of it still at work off the interface's thread ([workElsewhere]),
     * for up to a minute, a menu open where a [rightPress] was made, and keeps the picture.
     */
    private fun picture(name: String, width: Int = 1200, rightPress: Offset? = null, content: @Composable () -> Unit) {
        // Has the keyboard, which a view of code takes as it opens: its caret would blink, in one picture shown and in another not.
        val elsewhere = FocusRequester()
        var effects: CoroutineScope? = null
        val scene = onInterface {
            ImageComposeScene(width, 900, Density(1f), sceneDispatcher) {
                effects = rememberCoroutineScope()
                EditorTheme {
                    Box(Modifier.fillMaxSize().background(Theme.colors.panel)) {
                        Box(Modifier.focusRequester(elsewhere).focusable())
                        content()
                    }
                }
            }
        }
        try {
            var time = 0L
            fun frame(): Image = onInterface { time += 16_000_000; scene.render(time).also { elsewhere.requestFocus() } }
            fun pixels(image: Image): ByteArray = Bitmap.makeFromImage(image).let { bitmap ->
                try {
                    bitmap.readPixels()!!
                } finally {
                    bitmap.close()
                }
            }
            var image = frame()
            if (rightPress != null) onInterface {
                scene.sendPointerEvent(PointerEventType.Move, rightPress)
                for (type in listOf(PointerEventType.Press, PointerEventType.Release)) {
                    scene.sendPointerEvent(type, rightPress, buttons = PointerButtons(isSecondaryPressed = type == PointerEventType.Press), button = PointerButton.Secondary)
                }
            }
            var shown = pixels(image)
            var same = 0
            var drawn = 0
            val since = TimeSource.Monotonic.markNow()
            while (same < STILL) {
                runBlocking { delay(5.milliseconds) }
                val next = frame()
                val nextPixels = pixels(next)
                val working = onInterface { checkNotNull(effects).workElsewhere() }
                same = if (!working && nextPixels.contentEquals(shown)) same + 1 else 0
                drawn++
                if (since.elapsedNow() > 60.seconds && same < STILL) {
                    save(image, "$name-before")
                    save(next, "$name-after")
                    error("$name still ${if (working) "works off the interface's thread" else "changes"} after 60 s, $drawn frames, the last $same the same (its last two are in $pictures)")
                }
                image.close()
                image = next
                shown = nextPixels
            }
            check(shown.asList().chunked(4).distinct().size > 1) { "$name is empty" }
            save(image, name)
            image.close()
        } finally {
            onInterface { scene.close() }
        }
    }

    /** Whether an effect of this scope's scene is at work off the interface's thread: a text being read, its folds being found. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun CoroutineScope.workElsewhere(): Boolean {
        val here = coroutineContext[ContinuationInterceptor]
        fun Job.elsewhere(): Boolean = children.any { child ->
            val there = (child as? CoroutineScope)?.coroutineContext?.get(ContinuationInterceptor)
            child.isActive && there != null && there != here || child.elsewhere()
        }
        return checkNotNull(coroutineContext.job.parent) { "the scene's effects run under no job" }.elsewhere()
    }

    private fun save(image: Image, name: String) = runBlocking { systemFiles.write(pictures.resolve("$name.png"), image.encodeToData(EncodedImageFormat.PNG)!!.bytes) }

    private companion object {
        /** How many frames in a row, 5 ms and more apart, show the same with no work under way before a view is taken as drawn whole. */
        const val STILL = 12

        /** A picture with nothing drawn around a full and a half see-through bar, and a file that is named as one and is none. */
        val PICTURES = linkedMapOf(
            "pictures/oak.png" to Base64.decode(
                "iVBORw0KGgoAAAANSUhEUgAAADAAAAAwCAYAAABXAvmHAAAASElEQVR42u3PQQkAIBAAQbtaxAZm8W8pE5wV/BwcMgMbYFsDAODZ7BGZGTBgwIABAwYMVB7Y64zMDBgwYMCAAQMGKg8AAHzkAhZGiButGMwTAAAAAElFTkSuQmCC",
            ),
            "pictures/torn.png" to "no picture".encodeToByteArray(),
        )

        val FILES = linkedMapOf(
            "README.md" to """
                # A game

                Some **bold**, *slanted* and `code` text, with a [link](https://example.com) and ~~struck~~ words.

                > [!NOTE]
                > A note, as GitHub shows it.

                1. One
                2. Two
                   - [x] done
                   - [ ] to do

                | Name | Count |
                |:-----|------:|
                | Oak  |    12 |
                | Fir  |     3 |

                ```json
                { "name": "oak", "count": 12 }
                ```

                ---

                The end.
            """.trimIndent() + "\n",
            "data/trees.csv" to "name,count,height\noak,12,20.5\nfir,3,31\n\"birch, silver\",7,15\n",
            "data/trees.json" to "{\n  \"name\": \"oak\",\n  \"tall\": true,\n  \"sizes\": [1, 2.5, null]\n}\n",
            "data/trees.yaml" to "# Trees\noak:\n  count: 12\n  tall: true\nkinds: [fir, \"birch\"]\n",
            "data/trees.toml" to "# Trees\n[oak]\ncount = 12\ntall = true\nkinds = [\"fir\", 'birch']\n",
            "src/Tree.java" to "package trees;\n\n/** A tree. */\npublic final class Tree {\n    private int count = 12; // how many\n\n    String name() {\n        return \"oak\";\n    }\n}\n",
            "src/tree.css" to ".tree > a:hover {\n  color: #ff8800;\n  margin: 0 4px;\n}\n",
            "src/tree.slang" to "// A tree.\nstruct Tree\n{\n    float3 position;\n    float height;\n};\n\nfloat top(Tree tree)\n{\n    return tree.position.y + tree.height * 1.5;\n}\n",
            "Makefile" to "all: trees\n\ntrees: src/tree.c\n\tcc -o \$@ \$<\n",
            "build.sh" to "#!/bin/sh\nfor tree in oak fir; do\n  echo \"\$tree\" # its name\ndone\n",
            "notes.txt" to "Plain text, é ü 漢字 and 😀.\n\n\tA tab.\n",
            // Longer and wider than the view: their scroll bars.
            "long.txt" to (1..200).joinToString("\n", postfix = "\n") { "Line $it" },
            "long.csv" to (0..90).joinToString("\n", postfix = "\n") { row -> (1..30).joinToString(",") { if (row == 0) "column $it" else "${row * it}" } },
            "long.md" to "```json\n{ \"wide\": \"${"wide ".repeat(60)}\" }\n```\n\n" + (1..60).joinToString("\n\n", postfix = "\n") { "Paragraph $it" },
        )
    }
}

/** Where this target's pictures go: a directory of its own in the build's. */
internal expect fun pictureDirectory(): FilePath

/** The host's own platform for this target, its work done on the calling thread; natively with Toolkit Symbols read. */
internal expect fun picturePlatform(): HostPlatform

/** Where the scene's coroutines run: the interface's thread, as a window's do. */
internal expect val sceneDispatcher: CoroutineDispatcher

/** Runs [work] on the interface's thread, what waits to run there first. */
internal expect fun <T> onInterface(work: () -> T): T
