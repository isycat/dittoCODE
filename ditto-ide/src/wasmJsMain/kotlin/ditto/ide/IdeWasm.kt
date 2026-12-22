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
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.Data
import org.jetbrains.skia.svg.SVGDOM
import org.jetbrains.skia.svg.SVGLengthUnit
import toolkit.files.FilePath
import toolkit.files.Preferences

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

actual object Disk {
    actual fun text(file: FilePath): String? = null
    actual fun exists(path: FilePath): Boolean = false
    actual fun isDirectory(path: FilePath): Boolean = false
    actual fun list(directory: FilePath): List<FilePath> = emptyList()
    actual fun modified(path: FilePath): Long = 0L
    actual fun makeDirectories(directory: FilePath) = Unit
    actual fun write(file: FilePath, text: String) = Unit
    actual fun copy(from: FilePath, to: FilePath) = Unit
    actual val home: FilePath = FilePath.of("/")
    actual fun environment(name: String): String? = null
    actual val pathSeparator: Char = ':'
    actual fun property(name: String): String? = null
    actual val mac: Boolean = false
    actual val windows: Boolean = false
    actual fun bytes(file: FilePath): ByteArray? = null
    actual fun isFile(path: FilePath): Boolean = false
    actual fun size(file: FilePath): Long = 0L
    actual fun holds(file: FilePath, lines: List<String>, separator: String, encoding: TextEncoding): Boolean = false
    actual fun writeWhole(file: FilePath, write: (out: (ByteArray) -> Unit) -> Unit) = Unit
    actual fun realPath(path: FilePath): FilePath = path
    actual fun createFile(file: FilePath) = Unit
    actual fun createDirectories(directory: FilePath) = Unit
    actual fun move(from: FilePath, to: FilePath) = Unit
    actual fun copyTree(from: FilePath, to: FilePath) = Unit
    actual fun deleteTree(path: FilePath) = Unit
}

internal actual object EditorSettings {
    actual val store: Preferences? = null
    actual val home: FilePath = FilePath.of("/dittocode")
    actual val productId: String = IdeSettings.DITTO_ID
}

internal actual fun awaitFirstPicture() = Unit

internal actual fun preferencesIn(directory: FilePath): Preferences = Preferences(directory.text)
internal actual fun dittoHomeDirectory(): FilePath = FilePath.of("/dittocode")
internal actual fun runningProduct(): String? = IdeSettings.DITTO_ID
internal actual fun programHome(): FilePath? = FilePath.of("/dittocode")
internal actual fun installDirectories(): List<FilePath> = emptyList()

internal actual val interfaceThread: CoroutineDispatcher get() = Dispatchers.Main

internal actual fun foundModules(): List<LanguageModule> = emptyList()

internal actual object LanguageServices {
    actual fun isLibrarySource(file: FilePath): Boolean = false
    actual fun editorConfigSaved(file: FilePath) = Unit
    actual fun dialectName(fileName: String): String? = null
    actual fun learnProjectWords(root: FilePath) = Unit
    actual fun symbolsOf(root: FilePath): SymbolSource? = null
}

internal actual fun openOutside(link: String): Boolean = false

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
    { _, _, _ -> null }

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
