package ditto.ide.module

import androidx.compose.runtime.snapshots.Snapshot
import com.isycat.editormodule.Log
import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.EditorDocument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import javax.swing.SwingUtilities
import kotlin.reflect.KClass
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertSame

/**
 * A host reads a file it opens off the interface's thread; a composition drawing the IDE's code (the files panel's Find
 * in Files) may run meanwhile. What it reads must not be made on that other thread then: it would be newer than the
 * composition's snapshot, and reading it there fails (IDE-124, the smoke run of 8f5ebf7).
 */
class IdeCodeThreadsTest {
    private val scratch: Path = Files.createTempDirectory("ide-code-threads")
    private val opener = ThreadPoolExecutor(1, 1, 0, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue())

    private val context = object : DocumentContext {
        private val kept = ConcurrentHashMap<KClass<*>, Any>()
        override val workspace = scratch.filePath
        override val log = Log()
        override val scope = CoroutineScope(Dispatchers.Unconfined)
        @Suppress("UNCHECKED_CAST")
        override fun <T : Any> shared(type: KClass<T>, make: () -> T): T = kept.computeIfAbsent(type) { make() } as T
        override fun show(document: EditorDocument) = Unit
        override fun close(document: EditorDocument) = Unit
    }

    @AfterTest
    fun cleanUp() {
        opener.shutdownNow()
        scratch.toFile().deleteRecursively()
    }

    @Test
    fun aFileOpenedOffTheInterfaceThreadWhileACompositionRunsLeavesItsFindInFilesReadable() {
        val file = scratch.resolve("Bag.kt").also { Files.writeString(it, "class Bag\n") }
        val type = IdeModule.CodeFiles
        var opening: kotlinx.coroutines.Deferred<EditorDocument?>? = null
        SwingUtilities.invokeAndWait {
            // A composition on the interface's thread: its snapshot taken, a file opened on the host's other thread, then its reads.
            val composing = Snapshot.takeMutableSnapshot()
            opening = CoroutineScope(opener.asCoroutineDispatcher()).async { type.open(context, file.filePath) }
            // As far as the opening goes while the interface's thread is busy: done, or waiting for that thread.
            while (!opening!!.isCompleted && (opener.activeCount > 0 || opener.queue.isNotEmpty())) Thread.onSpinWait()
            try {
                composing.enter { IdeCode.of(context).projectFind.visible }
                composing.apply().check()
            } finally {
                composing.dispose()
            }
        }
        val opened = assertNotNull(runBlocking { opening!!.await() })
        assertSame(IdeCode.of(context).tabs.single(), opened)
        IdeCode.of(context).close()
    }
}
