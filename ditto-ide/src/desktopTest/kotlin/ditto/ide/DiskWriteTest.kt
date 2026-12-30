package ditto.ide

import ditto.ide.code.Programs
import toolkit.files.FilePath
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A file written whole on each system, on the JVM and natively alike: a read-only one is left as it is, any other keeps its permissions. */
class DiskWriteTest {
    private val directory = FilePath.of(requireNotNull(Disk.environment("TEMP") ?: Disk.environment("TMPDIR") ?: "/tmp")).resolve("ditto-write-é-${Random.nextInt().toUInt()}")
    private val file = directory.resolve("run é.sh").also {
        Disk.createDirectories(directory)
        Disk.write(it, "one\n")
    }

    @AfterTest
    fun cleanUp() {
        readOnly(false)
        Disk.deleteTree(directory)
    }

    private fun run(vararg command: String): String = Programs.ran(command.toList(), directory).let { ran ->
        assertEquals(0, ran.exit, ran.err)
        ran.out
    }

    private fun readOnly(on: Boolean) {
        if (Disk.windows) run("attrib", if (on) "+R" else "-R", Programs.systemPath(file)) else run("chmod", if (on) "555" else "755", file.text)
    }

    private fun permissions(): String = if (Disk.windows) "" else run("ls", "-l", file.text).take(10)

    @Test
    fun aReadOnlyFileIsLeftAsItIs() {
        readOnly(true)
        val failure = assertFailsWith<DiskFailure> { Disk.writeWhole(file) { it("two\n".encodeToByteArray()) } }
        assertTrue("read-only" in failure.message.orEmpty(), failure.message)
        assertEquals("one\n", Disk.text(file))
        if (!Disk.windows) assertEquals("-r-xr-xr-x", permissions())
        assertEquals(listOf(file), Disk.list(directory), "nothing left beside it")
        readOnly(false)
        Disk.writeWhole(file) { it("two\n".encodeToByteArray()) }
        assertEquals("two\n", Disk.text(file))
    }

    @Test
    fun aScriptStillRunsOnceWritten() {
        if (Disk.windows) return
        run("chmod", "751", file.text)
        Disk.writeWhole(file) { it("two\n".encodeToByteArray()) }
        assertEquals("-rwxr-x--x", permissions())
    }

    @Test
    fun readChunksStreamsFilesAndStopsEarly() {
        val payload = ("héllo € 😀\r\n").repeat(300).encodeToByteArray()
        Disk.writeWhole(file) { it(payload) }
        val collected = ArrayList<Byte>(payload.size)
        var chunks = 0
        assertTrue(Disk.readChunks(file, chunkSize = 17) { buf, n ->
            chunks++
            for (i in 0 until n) collected += buf[i]
            true
        })
        assertTrue(chunks > 10, "expected multiple chunks, got $chunks")
        assertContentEquals(payload, collected.toByteArray())

        // Returning false stops reading immediately after the first chunk.
        var stoppedChunks = 0
        assertTrue(Disk.readChunks(file, chunkSize = 17) { _, _ ->
            stoppedChunks++
            false
        })
        assertEquals(1, stoppedChunks)

        // Empty file succeeds with 0 chunks; missing file and directory return false.
        val empty = directory.resolve("empty.txt")
        Disk.createFile(empty)
        var emptyChunks = 0
        assertTrue(Disk.readChunks(empty, chunkSize = 16) { _, _ -> emptyChunks++; true })
        assertEquals(0, emptyChunks)
        assertFalse(Disk.readChunks(directory.resolve("missing.txt")) { _, _ -> true })
        assertFalse(Disk.readChunks(directory) { _, _ -> true })
    }

    @Test
    fun holdsStreamsExactComparisonAcrossMultipleBuffers() {
        val lines = List(5000) { "line-$it-café-€-😀" }
        val encoding = TextEncoding(TextCharset.UTF_8, bom = true)
        Disk.writeWhole(file) { out -> encoding.write(out, lines, "\r\n") }
        assertTrue(Disk.holds(file, lines, "\r\n", encoding))
        assertFalse(Disk.holds(file, lines, "\n", encoding))
        assertFalse(Disk.holds(file, lines + "extra", "\r\n", encoding))
        assertFalse(Disk.holds(file, lines.dropLast(1), "\r\n", encoding))
        val modified = lines.toMutableList().also { it[2500] = "changed" }
        assertFalse(Disk.holds(file, modified, "\r\n", encoding))
        assertFalse(Disk.holds(directory.resolve("missing.txt"), lines, "\r\n", encoding))
    }

    @Test
    fun moveSupportsCaseOnlyRenameOfFileAndDirectory() {
        val lower = directory.resolve("notes.txt")
        val upper = directory.resolve("Notes.txt")
        Disk.write(lower, "hello")
        Disk.move(lower, upper)
        assertTrue(Disk.list(directory).any { it.name == "Notes.txt" }, "file rename kept exact case: ${Disk.list(directory)}")
        assertEquals("hello", Disk.text(upper))

        val lowerDir = directory.resolve("sub")
        val upperDir = directory.resolve("Sub")
        Disk.createDirectories(lowerDir)
        Disk.write(lowerDir.resolve("inside.txt"), "ok")
        Disk.move(lowerDir, upperDir)
        assertTrue(Disk.list(directory).any { it.name == "Sub" }, "directory rename kept exact case: ${Disk.list(directory)}")
        assertEquals("ok", Disk.text(upperDir.resolve("inside.txt")))

        // Moving over a distinct existing file still fails.
        val other = directory.resolve("other.txt")
        Disk.write(other, "keep")
        assertFailsWith<DiskFailure> { Disk.move(upper, other) }
        assertEquals("keep", Disk.text(other))
    }
}
