package ditto.ide.app

import toolkit.files.filePath
import toolkit.files.path
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Opening a directory never holds the interface: each frame comes while its files, README and pictures are read, and
 * nothing fails (a failed frame leaves the window as it was, never drawn again).
 */
class IdeOpeningTest {
    private val directory = Files.createTempDirectory("ditto-ide-opening")

    @AfterTest
    fun cleanUp() {
        directory.toFile().deleteRecursively()
    }

    /** What the interface's thread did in the slowest frame ([keep]), looked at every 10 ms, and how busy the machine was. */
    private class FrameWatch {
        private val threads = java.lang.management.ManagementFactory.getThreadMXBean()
        private val machine = java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
        private val drawing = ditto.ide.code.onUi { Thread.currentThread() }
        private val seen = java.util.concurrent.ConcurrentLinkedQueue<String>()
        private var worked = 0L
        private var kept = ""
        private val looking = kotlin.concurrent.thread(isDaemon = true) {
            try {
                while (true) {
                    Thread.sleep(10)
                    val stack = drawing.stackTrace
                    val ours = stack.firstOrNull { it.className.startsWith("ditto.ide") && "CodeScene" !in it.className && "UiThread" !in it.className }
                    // Where it waits, if it does; the calls below ours differ at each look while it works.
                    val state = drawing.state
                    seen += if (state == Thread.State.RUNNABLE) "working in $ours" else "$state at ${stack.firstOrNull()} in $ours"
                }
            } catch (_: InterruptedException) {
            }
        }

        // The load is told since it was last asked for: here, since the opening began.
        init { machine.cpuLoad }

        fun begin() {
            seen.clear()
            worked = threads.getThreadCpuTime(drawing.threadId())
        }

        fun keep() {
            val cpu = (threads.getThreadCpuTime(drawing.threadId()) - worked) / 1_000_000
            val most = seen.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(5)
            kept = "of which $cpu ms at work; seen most: " + most.joinToString("; ") { "${it.value}x ${it.key}" }
        }

        fun end(): String {
            looking.interrupt()
            return "$kept; the machine ${(machine.cpuLoad * 100).toInt()} % busy meanwhile"
        }
    }

    private fun picture(name: String, width: Int, height: Int) {
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(width, height)
        val paint = org.jetbrains.skia.Paint()
        // Noise, so the file is as large as a photograph's and as slow to decode.
        val random = java.util.Random(name.hashCode().toLong())
        for (y in 0 until height step 8) for (x in 0 until width step 8) {
            paint.color = random.nextInt() or 0xFF000000.toInt()
            surface.canvas.drawRect(org.jetbrains.skia.Rect.makeXYWH(x.toFloat(), y.toFloat(), 8f, 8f), paint)
        }
        directory.resolve(name).writeBytes(surface.makeImageSnapshot().encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
    }

    @Test
    fun aRecentDirectoryWithPicturesInItsReadmeOpensWithoutHoldingTheInterface() {
        val names = (1..6).map { "plan_$it.png" }
        for (name in names) picture(name, 2400, 1600)
        directory.resolve("README.md").writeText("# Planning\n\n" + names.joinToString("\n\n") { "![$it]($it)\n\nText under it." } + "\n")
        for (i in 0 until 400) directory.resolve("notes/part${i / 50}/note$i.md").also { it.parent.createDirectories() }.writeText("# Note $i\n")
        // A small directory opened first, so the frames timed are not the first the Markdown view's classes load in.
        val small = Files.createTempDirectory("ditto-ide-opening-small")
        small.resolve("README.md").writeText("# Small\n\nText.\n")
        val copies = Files.createTempDirectory("ditto-ide-opening-copies")
        val failures = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val handler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, failure -> failures += failure }
        val window = IdeTestWindow()
        try { CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { window.Content() }).use { scene ->
            scene.frames(5)
            // What holds the interface holds it every time; a machine busy elsewhere does so once. Each time a copy of its own,
            // of which nothing is known yet.
            val slowest = ArrayList<Long>()
            // Of each time, what tells a frame that held the interface from one a busy machine gave no turn.
            val told = ArrayList<String>()
            while (slowest.size < 3 && slowest.none { it < 1_000 }) {
                window.documents.openDirectory(small.filePath)
                scene.frames(20)
                val copy = copies.resolve("opening${slowest.size}")
                directory.toFile().copyRecursively(copy.toFile())
                window.documents.openDirectory(copy.toAbsolutePath().normalize().filePath)
                var longest = 0L
                val watch = FrameWatch()
                val started = System.nanoTime()
                while (System.nanoTime() - started < 3_000_000_000L) {
                    val at = System.nanoTime()
                    watch.begin()
                    scene.render().close()
                    val took = System.nanoTime() - at
                    if (took > longest) watch.keep()
                    longest = maxOf(longest, took)
                }
                slowest += longest / 1_000_000
                told += "${longest / 1_000_000} ms, ${watch.end()}"
            }
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("ide-app-opened-pictures.png")) }
            assertEquals(emptyList(), failures.map { it.toString() }, "nothing failed while it opened")
            assertEquals("README.md", window.front?.file?.name, "its README shows")
            assertTrue(slowest.any { it < 1_000 }, "the slowest frame each time the directory opened took\n" + told.joinToString("\n"))
        } } finally {
            Thread.setDefaultUncaughtExceptionHandler(handler)
            small.toFile().deleteRecursively()
            copies.toFile().deleteRecursively()
        }
        window.close()
    }

    @Test
    fun aFileOpenedWithNoDirectoryOpenWorksInItsDirectory() {
        val file = directory.resolve("src/Main.kt").also { it.parent.createDirectories() }
        file.writeText("fun main() {}\n")
        val window = IdeTestWindow()
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { window.Content() }).use { scene ->
            scene.frames(5)
            ditto.ide.code.onUi { window.open(file) }
            scene.renderUntil("the file in front") { window.front?.file == file.filePath }
            assertEquals(file.parent.toAbsolutePath().normalize().filePath, window.documents.workspace, "it works in the file's directory")
            // Another file opened now opens beside it, the directory kept.
            val other = directory.resolve("other.txt").also { it.writeText("x\n") }
            ditto.ide.code.onUi { window.open(other) }
            scene.renderUntil("the other file in front") { window.front?.file == other.filePath }
            assertEquals(file.parent.toAbsolutePath().normalize().filePath, window.documents.workspace)
        }
        window.close()
    }

    @Test
    fun aPictureOpensInTheImageViewerNotAsText() {
        picture("photo.png", 320, 200)
        val file = directory.resolve("photo.png")
        val window = IdeTestWindow(directory)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { window.Content() }).use { scene ->
            scene.frames(5)
            ditto.ide.code.onUi { window.open(file) }
            scene.renderUntil("the picture in front") { window.documents.front?.file == file.filePath }
            assertTrue(window.documents.front is ditto.ide.images.ImageDocument, "shown as a picture: ${window.documents.front}")
            scene.frames(3)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("image-viewer.png")) }
        }
        window.close()
    }

    @Test
    fun anSvgOpensAsTextWithItsPictureBeside() {
        val file = directory.resolve("logo.svg")
        file.writeText(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <svg xmlns="http://www.w3.org/2000/svg" width="240" height="160" viewBox="0 0 240 160">
              <!-- A badge -->
              <style>.label { font-family: sans-serif; font-size: 28px; fill: #ffffff }</style>
              <rect width="240" height="160" rx="16" fill="#3d8bd6"/>
              <circle cx="60" cy="80" r="36" fill="#e5b567"/>
              <text x="112" y="90" class="label">ditto</text>
            </svg>
            """.trimIndent() + "\n",
        )
        val window = IdeTestWindow(directory)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { window.Content() }).use { scene ->
            scene.frames(5)
            ditto.ide.code.onUi { window.open(file) }
            scene.renderUntil("the SVG in front") { window.front?.file == file.filePath }
            assertEquals("svg", window.front?.editor?.language?.id, "edited as text")
            // Its picture, the badge's blue, in the right half.
            scene.renderUntil("its picture", limitSeconds = 20) {
                val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(scene.render())
                (bitmap.width / 2 until bitmap.width).any { x -> bitmap.getColor(x, bitmap.height / 2) == 0xff3d8bd6.toInt() }
            }
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("svg-split.png")) }
        }
        window.close()
    }

    @Test
    fun aMakefileOpensAsAMakefileByItsName() {
        val file = directory.resolve("Makefile")
        file.writeText("# Build the tool.\nCC := gcc\n\n.PHONY: all\nall: tool\n\ntool: main.o\n\t$(CC) -o $@ $^\n")
        val window = IdeTestWindow(directory)
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { window.Content() }).use { scene ->
            scene.frames(5)
            ditto.ide.code.onUi { window.open(file) }
            scene.renderUntil("the Makefile in front") { window.front?.file == file.filePath }
            assertEquals("makefile", window.front?.editor?.language?.id, "read as a Makefile")
            scene.frames(10)
            CodeScene.captures?.let { scene.save(scene.render(), it.resolve("makefile.png")) }
        }
        window.close()
    }
}
