package ditto.ide

import androidx.compose.runtime.Composable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import toolkit.files.FilePath
import toolkit.files.FileStore
import toolkit.files.Preferences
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
    actual fun dialectName(fileName: String): String? = null
    actual fun libraries(): List<FilePath> = emptyList()
    actual val kotlinDialectExtensions: List<String> get() = emptyList()
    actual fun documentsOpened() = Unit
    actual fun documentsClosed() = Unit
}

/** The page's files for work that reads many: between reads it lets the page, whose one thread it runs on, draw and take keys. */
internal class Unhurried : FileStore by PageFiles {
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
