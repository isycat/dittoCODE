package ditto.ide

import kotlinx.coroutines.test.runTest
import toolkit.files.BrowserFileStore
import toolkit.files.FileEntry
import toolkit.files.FileKind
import toolkit.files.FilePath
import toolkit.files.FileProblem
import toolkit.files.FileStore
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A directory of the person's computer as a page reads it ([PageFiles.take]): as it is there, but for what the page wrote since. */
class PageFilesTest {
    private val project = FilePath.of("/computer/project")

    /** The directory on the computer: its files by name, each with when it was changed and how large it says it is. */
    private inner class Computer : FileStore by BrowserFileStore {
        val files = LinkedHashMap<String, Triple<String, Long, Long>>()
        var clock = 0L
        var reading: (String) -> Unit = {}

        fun put(name: String, text: String, size: Long = text.length.toLong()) {
            files[name] = Triple(text, ++clock, size)
        }

        override suspend fun entries(directory: FilePath): List<FileEntry> {
            val under = if (directory == project) "" else directory.relativeTo(project) + "/"
            return files.keys.filter { it.startsWith(under) }.map { it.removePrefix(under).substringBefore('/') }.distinct().map { name ->
                val file = files[under + name]
                if (file == null) FileEntry(directory.resolve(name), FileKind.DIRECTORY, 0, 0) else FileEntry(directory.resolve(name), FileKind.FILE, file.third, file.second)
            }
        }

        override suspend fun read(file: FilePath): ByteArray {
            val name = file.relativeTo(project)
            val text = files[name]?.first ?: throw FileProblem("no $file")
            reading(name)
            return text.encodeToByteArray()
        }

        override suspend fun write(file: FilePath, bytes: ByteArray) = put(file.relativeTo(project), bytes.decodeToString())
    }

    private val computer = Computer()

    private fun text(name: String): String? = Disk.text(project.resolve(name))

    @BeforeTest
    fun onTheComputer() {
        PageFiles.behind = computer
    }

    @AfterTest
    fun onThePageAgain() {
        PageFiles.taken.clear()
        PageFiles.behind = BrowserFileStore
    }

    @Test
    fun whatAnotherProgramChangesIsSeenOnTheNextReading() = runTest {
        computer.put("a.txt", "one")
        computer.put("sub/b.txt", "two")
        computer.put(".git/HEAD", "ref")
        computer.put("c.txt.crswap", "half")
        PageFiles.take(project)
        assertEquals("one", text("a.txt"))
        assertEquals("two", text("sub/b.txt"))
        assertEquals(listOf("a.txt", "sub", ".git"), Disk.list(project).map { it.name })

        computer.put("a.txt", "ONE")
        computer.put("new.txt", "three")
        computer.files.remove("sub/b.txt")
        val read = ArrayList<String>()
        computer.reading = read::add
        PageFiles.take(project)
        assertEquals("ONE", text("a.txt"))
        assertEquals("three", text("new.txt"))
        assertNull(text("sub/b.txt"))

        read.clear()
        PageFiles.take(project)
        assertEquals(emptyList(), read, "what did not change is not read again")
    }

    @Test
    fun ofItsGitOnlyWhatSaysWhichFilesAreIgnoredIsRead() = runTest {
        for (name in listOf(".git/HEAD", ".git/config", ".git/info/exclude", ".git/info/refs", ".git/objects/ab/cd", "sub/config")) computer.put(name, name)
        val read = ArrayList<String>()
        computer.reading = read::add
        PageFiles.take(project)
        assertEquals(listOf(".git/config", ".git/info/exclude", "sub/config"), read)
        assertEquals(listOf("config", "info"), Disk.list(project.resolve(".git")).map { it.name })
    }

    @Test
    fun aFileLentToThePageIsWrittenNowhere() = runTest {
        PageFiles.lend(project.resolve("theme.json"), "{}".encodeToByteArray())
        PageFiles.written()
        assertEquals("{}", text("theme.json"))
        assertNull(computer.files["theme.json"])
    }

    @Test
    fun whatThePageWritesWhileItReadsIsKept() = runTest {
        computer.put("a.txt", "old")
        computer.put("b.txt", "b")
        PageFiles.take(project)
        computer.put("b.txt", "B")
        var written = false
        // a.txt was looked at already as b.txt is read.
        computer.reading = { name ->
            if (name == "b.txt" && !written) {
                written = true
                PageFiles.writeNow(project.resolve("a.txt"), "typed in the page".encodeToByteArray())
            }
        }
        PageFiles.take(project)
        PageFiles.written()
        assertEquals("typed in the page", text("a.txt"))
        assertEquals("typed in the page", computer.files["a.txt"]?.first)
        assertEquals("B", text("b.txt"))
    }

    @Test
    fun aFileTooLargeForThePageIsListedAndNotRead() = runTest {
        computer.put("huge.bin", "x", size = 1L shl 30)
        computer.reading = { throw FileProblem("$it was read") }
        PageFiles.take(project)
        assertEquals(1L shl 30, PageFiles.entriesNow(project).single().size)
        assertNull(text("huge.bin"))
    }
}
