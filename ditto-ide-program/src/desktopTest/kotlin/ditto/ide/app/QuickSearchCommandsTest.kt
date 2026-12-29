package ditto.ide.app

import com.isycat.editormodule.Log
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import com.isycat.editormodule.host.hostSearchables
import ditto.ide.Disk
import ditto.ide.module.IdeModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import toolkit.files.FilePath
import toolkit.files.Product
import toolkit.files.systemFiles
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** What quick search lists of the program's commands with a file in front. */
class QuickSearchCommandsTest {
    init {
        Product.start(DittoCodeBrand.ID, DittoCodeBrand.COMPANY)
        installDittoCodeLanguages()
    }

    private val dir = runBlocking { systemFiles.temporaryDirectory("ditto-quick-search") }
    private val dialogs = object : HostDialogs {
        override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? = null
        override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = null
    }
    private val program = ideProgram(DittoCodeBrand.NAME, { "A code editor" })
    private val host = onInterface {
        HostDocuments(
            DittoCodeBrand.NAME, HostExtensions.of(listOf(IdeModule())), Log(), dialogs, CoroutineScope(Dispatchers.Unconfined), platform = picturePlatform(),
        )
    }

    @AfterTest
    fun cleanUp() {
        onInterface { host.documentContext.close() }
        Disk.deleteTree(dir)
    }

    @Test
    fun findInFilesIsThereOnce() {
        Disk.write(dir.resolve("notes.txt"), "Some text\n")
        onInterface { host.openDirectory(dir) }
        onInterface { host.preview(dir.resolve("notes.txt")) }
        val since = TimeSource.Monotonic.markNow()
        while (onInterface { host.front?.title } != "notes.txt") {
            check(since.elapsedNow() < 60.seconds) { "the file opened: not after 60 s" }
            runBlocking { delay(5.milliseconds) }
        }
        val listed = onInterface { hostSearchables(host, program) {} }.map { it.title }
        for (command in listOf("Find in files", "Find", "Replace")) assertEquals(1, listed.count { it == command }, "$command among $listed")
    }
}
