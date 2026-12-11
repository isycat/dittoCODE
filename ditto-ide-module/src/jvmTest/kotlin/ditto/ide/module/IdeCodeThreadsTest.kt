package ditto.ide.module

import androidx.compose.ui.ImageComposeScene
import com.isycat.editormodule.Log
import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.PanelPlace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.reflect.KClass
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull

/**
 * A host reads a file it opens off the interface's thread, and the IDE's code may be made there while a composition
 * drawing it (Find in Files, over the host's window) runs: it is newer than that composition's snapshot, and reading its
 * state there failed (IDE-124, the smoke run of 8f5ebf7).
 */
class IdeCodeThreadsTest {
    private val opener = Executors.newSingleThreadExecutor()
    private var drawing: Thread? = null

    /** A context whose code, asked for while a frame draws, is made on the host's opening thread meanwhile. */
    private val context = object : DocumentContext {
        private val kept = ConcurrentHashMap<KClass<*>, Any>()
        override val workspace: toolkit.files.FilePath? = null
        override val log = Log()
        override val scope = CoroutineScope(Dispatchers.Unconfined)

        @Suppress("UNCHECKED_CAST")
        override fun <T : Any> shared(type: KClass<T>, make: () -> T): T {
            kept[type]?.let { return it as T }
            if (type == IdeCode::class && Thread.currentThread() === drawing) return opener.submit<T> { shared(type, make) }.get()
            return kept.computeIfAbsent(type) { make() } as T
        }

        override fun show(document: EditorDocument) = Unit
        override fun close(document: EditorDocument) = Unit
    }

    @AfterTest
    fun cleanUp() {
        opener.shutdownNow()
    }

    @Test
    fun itsCodeMadeOnAnotherThreadWhileAFrameDrawsLeavesFindInFilesReadable() {
        val place = object : PanelPlace {
            override val documents: DocumentContext = context
        }
        drawing = Thread.currentThread()
        val scene = ImageComposeScene(400, 300) { IdeLayer(place) }
        try {
            repeat(3) { scene.render(it * 16_000_000L) }
        } finally {
            scene.close()
        }
        assertNotNull(context.shared(IdeCode::class) { error("never made") }).close()
    }
}
