@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.ide.app

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.isycat.editormodule.frame.BrowserEditor
import com.isycat.editormodule.host.BrowserHost
import ditto.ide.PageFiles
import ditto.ide.WasmBundled
import ditto.ide.module.IdeModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.await
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.khronos.webgl.Int8Array
import toolkit.files.BrowserFileStore
import toolkit.files.ComputerDirectories
import toolkit.files.DirectoryHandleStore
import toolkit.files.FilePath
import toolkit.files.FileStore
import toolkit.files.Preferences
import toolkit.files.Product
import toolkit.ui.WebBytes
import toolkit.ui.showWebApp
import kotlin.js.Promise

/** The element of the page (src/web/index.html) the program draws in. */
private const val APP = "app"

/** The files the page packed for the program ([PAGE_FILES]) hold the editor's own under this, as the native program has them beside it. */
private const val EDITOR_FILES = "ditto/ide/"

/** A page's host: the origin's files as the page holds them ([PageFiles]), so the host and the editors read the same. */
private object PageHost : BrowserHost() {
    override val files: FileStore get() = PageFiles

    /** The person's own directories, under the page's files: [PageFiles] writes behind into them. */
    override val computer: ComputerDirectories = ComputerDirectories(BrowserFileStore)

    /** A directory picked is read into the page, where the editors find its files at once. */
    override suspend fun mount(name: String, directory: DirectoryHandleStore): FilePath = super.mount(name, directory).also { PageFiles.take(it) }

    /** After a reload a directory is read once the person lets the page into it again. */
    override suspend fun allow(path: FilePath): Boolean {
        if (!super.allow(path)) return false
        val directory = computer.mounted().firstOrNull { path.startsWith(it) }
        if (directory != null && directory !in PageFiles.taken) PageFiles.take(directory)
        return true
    }

    /** Has the directories of earlier visits listed, and what another program changed in one read as the person comes back to the page. */
    suspend fun start() {
        PageFiles.behind = computer
        for (directory in computer.mounted()) PageFiles.expect(directory)
        whenBack { CoroutineScope(Dispatchers.Main).launch { for (directory in PageFiles.taken.toList()) runCatching { PageFiles.take(directory) } } }
    }
}

private fun whenBack(work: () -> Unit): Unit = js("window.addEventListener('focus', () => work())")

/**
 * dittoCODE as a page on the host's browser frame: the same program, modules and Preferences as the native one. Its
 * files are the origin's own, kept by the browser across visits, held in the page while it runs ([PageFiles]); a first
 * visit finds a small project among them. The page (index.html) fetches the program's files before it starts it.
 */
fun main() {
    Product.start(DittoCodeBrand.ID, DittoCodeBrand.COMPANY)
    installDittoCodeLanguages()
    CoroutineScope(Dispatchers.Main).launch {
        try {
            start()
        } catch (failure: Throwable) {
            // Before the program shows, the page's note is all the person sees: it says what went wrong.
            sayFailed(failure.message ?: failure.toString())
            throw failure
        }
    }
}

private suspend fun start() {
    val shipped = Tar.files(WebBytes.kotlin(checkNotNull(pageFiles()) { "the page fetched no ditto-ide-files.tar before it started the program" }))
    for ((path, bytes) in shipped) if (path.startsWith(EDITOR_FILES)) WasmBundled.put(path.removePrefix(EDITOR_FILES), bytes)
    // The interface's letters, which a table's cells are drawn in: the host's file beside the page, fetched for its own text too.
    fetched("ditto-fonts/roboto-flex.ttf").await<Int8Array?>()?.let { WasmBundled.put("ditto-fonts/roboto-flex.ttf", WebBytes.kotlin(it)) }
    coroutineScope {
        // The grammars' expression engine, which a page starts in its own time: before the first grammar is read.
        shipped[EDITOR_FILES + "textmate/onig.wasm"]?.let { launch { ditto.ide.textmate.Oniguruma.start(it) } }
        // Rust's folding and TOML's formatter: before the first file opens.
        shipped[EDITOR_FILES + "library/ditto_ide.wasm"]?.let { launch { ditto.ide.library.ParserLibrary.start(it) } }
    }
    toolkit.ui.spell.useSpellLists(spellLists(shipped))
    // What the host says as it runs and its work files are nothing the editors read.
    PageFiles.load { it == FilePath.of("/tmp") || it.name == "logs" }
    PageHost.start()
    val firstVisit = Sample.keep(shipped)
    val icon = shipped["icons/dittocode.png"]?.let(::painter)
    val mark = shipped["icons/dittocode-mark.png"]?.let(::painter)
    val program = ideProgram(DittoCodeBrand.NAME, DittoCodeBrand::tagline, (mark ?: icon)?.let { drawn -> { drawn } }, { Wordmark() }, generalPages(offer = null), DittoCodeBrand.updates)
    val settings = ideSettings(program, Preferences.shared())
    showWebApp(APP) {
        BrowserEditor(
            program, listOf(IdeModule(), ditto.ide.images.ImagesModule()), settings, PageHost,
            makeDocuments = { session ->
                ideDocuments(session).also { documents ->
                    reportAs(DittoCodeBrand.ID, DittoCodeBrand.NAME, "web", documents)
                    if (firstVisit) documents.openDirectory(Sample.DIRECTORY)
                }
            },
            titleBarIcon = mark ?: icon,
        )
    }
}

/** The spell checking's word lists by the names it asks for, the packed ones (`.gz`) unpacked by the browser. */
private suspend fun spellLists(shipped: Map<String, ByteArray>): Map<String, List<String>> =
    shipped.filterKeys { it.startsWith("spell/") }.map { (path, bytes) ->
        val text = if (path.endsWith(".gz")) WebBytes.kotlin(unpacked(WebBytes.page(bytes)).await()) else bytes
        path.removePrefix("spell/") to text.decodeToString().lines()
    }.toMap()

private fun painter(png: ByteArray): Painter = BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(png).toComposeImageBitmap())

/** What the page fetched for the program before starting it (index.html): its files, packed. */
private fun pageFiles(): Int8Array? = js("globalThis.dittoFiles ? new Int8Array(globalThis.dittoFiles.buffer, globalThis.dittoFiles.byteOffset, globalThis.dittoFiles.byteLength) : null")

private fun sayFailed(what: String): Unit = js(
    """{
    const note = document.getElementById('note');
    if (note) {
        note.innerHTML = '<div><h1>dittoCODE did not start</h1><p></p></div>';
        note.querySelector('p').textContent = what;
        note.removeAttribute('hidden');
    }
}""",
)

/** The file at [path] beside the page; null where it does not come. */
private fun fetched(path: String): Promise<Int8Array?> = js("fetch(path).then(r => r.ok ? r.arrayBuffer() : null).then(b => b ? new Int8Array(b) : null, () => null)")

private fun unpacked(gzip: Int8Array): Promise<Int8Array> = js(
    "new Response(new Blob([gzip]).stream().pipeThrough(new DecompressionStream('gzip'))).arrayBuffer().then(b => new Int8Array(b))",
)
