package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.skia.Data
import org.jetbrains.skia.svg.SVGDOM
import org.jetbrains.skia.svg.SVGLengthUnit
import toolkit.files.FilePath
import toolkit.files.FileStore
import toolkit.files.Preferences
import toolkit.ui.spell.ProjectWords
import toolkit.ui.spell.SpellChecking
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** In-memory store for bundled fonts/themes/icons pre-fetched in the browser before mounting the code editor. */
object WasmBundled {
    private val entries = HashMap<String, ByteArray>()

    fun put(path: String, bytes: ByteArray) {
        entries[path.trimStart('/')] = bytes
    }

    fun get(path: String): ByteArray? = entries[path.trimStart('/')]

    fun contains(path: String): Boolean = path.trimStart('/') in entries
}

internal actual object Bundled {
    actual fun bytes(path: String): ByteArray? = WasmBundled.get(path)
    actual fun has(path: String): Boolean = WasmBundled.contains(path)
}

internal actual object EditorSettings {
    actual val store: Preferences? get() = IdeSettings.store

    actual val home: FilePath get() = IdeSettings.home
    actual val productId: String = IdeSettings.DITTO_ID
}

internal actual fun awaitFirstPicture() = Unit

// A page keeps the person's choices in the origin's storage, under the directory's name.
internal actual fun preferencesIn(directory: FilePath): Preferences = Preferences(directory.text + "/")

// As on the desktop, `.dittocode` in the person's own directory, which a page's files have their root for.
internal actual fun dittoHomeDirectory(): FilePath = Disk.home.resolve(".${IdeSettings.DITTO_ID}")
internal actual fun runningProduct(): String? = IdeSettings.DITTO_ID
internal actual fun programHome(): FilePath? = dittoHomeDirectory()
internal actual fun installDirectories(): List<FilePath> = emptyList()

actual val interfaceThread: CoroutineDispatcher get() = Dispatchers.Main

internal actual fun foundModules(): List<LanguageModule> = emptyList()

internal actual object LanguageServices {
    actual fun isLibrarySource(file: FilePath): Boolean = false
    actual fun editorConfigSaved(file: FilePath) = Unit
    actual fun dialectName(fileName: String): String? = null
    actual fun learnProjectWords(root: FilePath) {
        if (!learnt.add(root)) return
        CoroutineScope(Dispatchers.Default).launch { SpellChecking.addProjectWords(ProjectWords.of(root, files = Unhurried())) }
    }
    /** The projects whose words were read in this visit. */
    private val learnt = HashSet<FilePath>()

    actual fun symbolsOf(root: FilePath): SymbolSource? = ProjectSymbols.of(root)
    actual fun documentsOpened() = Unit
    actual fun documentsClosed() = Unit
}

/** The page's files for work that reads many: between reads it lets the page, whose one thread it runs on, draw and take keys. */
private class Unhurried : FileStore by PageFiles {
    private var since = TimeSource.Monotonic.markNow()

    override suspend fun read(file: FilePath): ByteArray {
        if (since.elapsedNow() > MOMENT) {
            delay(1)
            since = TimeSource.Monotonic.markNow()
        }
        return PageFiles.read(file)
    }

    private companion object {
        val MOMENT = 4.milliseconds
    }
}

internal actual fun openOutside(link: String): Boolean = openInBrowser(link)

/** Opens [link] in a tab of its own, which can't reach back into this page; a mail address, in the person's mail program. */
@OptIn(kotlin.js.ExperimentalWasmJsInterop::class)
private fun openInBrowser(link: String): Boolean = js(
    """{
        if (/^mailto:/i.test(link)) {
            const mail = document.createElement('a');
            mail.href = link;
            mail.click();
            return true;
        }
        const tab = window.open(link, '_blank');
        if (!tab) return false;
        tab.opener = null;
        return true;
    }""",
)

actual suspend fun <T> interruptible(block: () -> T): T = block()

actual object OpenTrail {
    actual fun step(step: String, name: String) = Unit
}

internal actual fun utf8(text: String): ByteArray = utf8ByHand(text)

actual class WeakKeyMap<K : Any, V : Any> actual constructor() {
    private val entries = ArrayList<Pair<K, V>>()

    actual operator fun get(key: K): V? = entries.firstOrNull { it.first === key }?.second

    actual operator fun set(key: K, value: V) {
        val index = entries.indexOfFirst { it.first === key }
        if (index >= 0) {
            entries[index] = key to value
        } else {
            if (entries.size >= 512) entries.removeAt(0)
            entries += key to value
        }
    }
}

@Composable
internal actual fun rememberThemeFileOpener(): suspend (title: String, patterns: List<String>, description: String) -> FilePath? =
    { _, patterns, _ -> chosenFile(patterns) }

internal actual fun svgPainter(bytes: ByteArray, density: Density): Painter =
    WasmSvgPainter(SVGDOM(Data.makeFromBytes(bytes)), density)

private class WasmSvgPainter(private val dom: SVGDOM, private val density: Density) : Painter() {
    private val defaultSize: Size = run {
        val width = dom.root?.width?.withUnit(SVGLengthUnit.PX)?.value ?: 0f
        val height = dom.root?.height?.withUnit(SVGLengthUnit.PX)?.value ?: 0f
        if (width == 0f && height == 0f) Size.Unspecified else Size(width, height)
    }

    override val intrinsicSize: Size = if (defaultSize.isSpecified) defaultSize * density.density else Size.Unspecified

    private var alpha = 1f
    private var colorFilter: ColorFilter? = null
    private var containerSize = Size.Unspecified

    override fun applyAlpha(alpha: Float): Boolean {
        this.alpha = alpha
        return true
    }

    override fun applyColorFilter(colorFilter: ColorFilter?): Boolean {
        this.colorFilter = colorFilter
        return true
    }

    override fun DrawScope.onDraw() {
        if (alpha < 1f || colorFilter != null) {
            drawIntoCanvas { canvas ->
                val paint = androidx.compose.ui.graphics.Paint().also {
                    it.alpha = alpha
                    it.colorFilter = colorFilter
                }
                canvas.saveLayer(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height), paint)
                drawSvg()
                canvas.restore()
            }
        } else drawSvg()
    }

    private fun DrawScope.drawSvg() {
        drawIntoCanvas { canvas ->
            if (containerSize != size) {
                dom.setContainerSize(size.width, size.height)
                containerSize = size
            }
            dom.render(canvas.nativeCanvas)
        }
    }
}
