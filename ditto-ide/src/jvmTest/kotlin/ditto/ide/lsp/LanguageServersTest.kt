package ditto.ide.lsp

import ditto.ide.code.Place
import ditto.ide.code.ProgramFormatter
import ditto.ide.code.Programs
import ditto.ide.code.rust.RustAnalyzer
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A language server reached as any language's would be, with nothing of its language's own ([LanguageServers] over a
 * plain [ServerKind]): rust-analyzer here, as the server the build has. Its problems, hover, definition, completion and
 * outline come through the protocol alone. And a formatter that is a program ([ProgramFormatter]).
 */
class LanguageServersTest {
    private val kind = object : ServerKind {
        override val name = "rust-analyzer"
        override fun languageId(file: FilePath) = "rust"
        override fun command(root: FilePath) = RustAnalyzer.command(root)?.let { listOf(it) }
    }

    /** A project's server runs while a window that started it is open: one left running kept Windows from deleting the directory. */
    @Test
    fun aProjectsServerEndsWithTheLastWindowThatHasIt() = runBlocking {
        Assumptions.assumeTrue(RustAnalyzer.command(java.nio.file.Path.of(".").filePath) != null, "a rust-analyzer")
        val dir = Files.createTempDirectory("lsp-windows")
        val servers = LanguageServers(kind)
        fun window() = ditto.ide.CodeDocuments(object : ditto.ide.CodeHost {
            override val root = dir.filePath
            override val sourceDirectory = null
            override val log = object : ditto.ide.CodeLog {
                override fun info(message: String) = Unit
                override fun warning(message: String) = Unit
                override fun error(message: String, failure: Throwable?) = Unit
            }
            override fun show(document: ditto.ide.CodeDocument) = Unit
            override val projectFind = ditto.ide.ProjectFindState({ dir.filePath }, { emptyMap() }, { null })
        })
        try {
            val file = Files.createFile(dir.resolve("main.rs")).filePath
            val first = window()
            val second = window()
            val server = assertNotNull(servers.start(file, first))
            assertEquals(server, servers.start(file, second))
            first.close()
            assertEquals(server, servers.runningIn(dir.filePath), "the other window has it")
            second.close()
            assertEquals(null, servers.runningIn(dir.filePath))
            assertTrue(!server.alive, "ended")
            val third = window()
            assertTrue(assertNotNull(servers.start(file, third)).alive, "opened again, it is started again at once")
            third.close()
        } finally {
            servers.closeAll()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun aServerNamedByItsKindAloneAnswersEveryFeature() = runBlocking {
        Assumptions.assumeTrue(RustAnalyzer.command(java.nio.file.Path.of(".").filePath) != null, "a rust-analyzer")
        val dir = Files.createTempDirectory("lsp-fixture")
        val servers = LanguageServers(kind)
        try {
            Files.writeString(dir.resolve("Cargo.toml"), "[package]\nname = \"fixture\"\nversion = \"0.1.0\"\nedition = \"2021\"\n")
            Files.createDirectories(dir.resolve("src"))
            val main = dir.resolve("src/main.rs")
            val source = "/// Adds one.\nfn add_one(x: i32) -> i32 {\n    x + 1\n}\n\nfn main() {\n    let total = add_one(2);\n    let wrong: i32 = \"text\";\n}\n"
            Files.writeString(main, source)
            val file = main.filePath
            val server = assertNotNull(servers.startIn(dir.filePath))
            assertTrue(server.started(), server.failure ?: "started")
            assertEquals(server, servers.runningIn(dir.filePath))
            server.opened(file, source)
            // Its problems as it publishes them or as they are asked of it, once it has read the package: waited on, not slept.
            val problems = withTimeout(120_000) { server.problems(file).first { found -> found.any { it.error } } }
            assertEquals(7, problems.first { it.error }.start.line, problems.joinToString { "${it.start}: ${it.message}" })
            // It answers nothing while it reads the standard library, which it does not report to a plain client: asked again until it does.
            suspend fun <T : Any> answered(ask: suspend () -> T?): T = withTimeout(120_000) {
                var said = ask()
                while (said == null) { delay(100); said = ask() }
                said
            }
            val hover = answered { server.hover(file, Place(6, 18)) }
            assertTrue("fn add_one(x: i32) -> i32" in hover, hover)
            assertEquals(Place(1, 3), answered { server.definition(file, Place(6, 18)) }.place)
            assertTrue(server.completion(file, Place(6, 18)).any { it.label.startsWith("add_one") })
            assertEquals(listOf("add_one", "main"), server.outline(file).map { it.name })
            assertEquals(2, server.references(file, Place(1, 3), declaration = true).size)
        } finally {
            servers.closeAll()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun whatNobodyWaitsForIsAskedOnceACompletionIsAnswered() = runBlocking {
        val dir = Files.createTempDirectory("lsp-standin")
        val servers = LanguageServers(object : ServerKind {
            override val name = "stand-in"
            override fun languageId(file: FilePath) = "text"
            override fun command(root: FilePath) =
                listOf(java.nio.file.Path.of(System.getProperty("java.home"), "bin", "java").toString(), Files.writeString(dir.resolve("StandIn.java"), STAND_IN).toString())
        })
        try {
            val file = dir.resolve("a.txt").filePath
            val server = assertNotNull(servers.startIn(dir.filePath))
            assertTrue(server.started(), server.failure ?: "started")
            withTimeout(60_000) {
                val offers = async(start = CoroutineStart.UNDISPATCHED) { server.completion(file, Place(0, 0)) }
                // Asked while the completion is being answered: the stand-in's answers say, by their line, how many completions it was then at work on.
                val uses = async { server.uses(file, Place(0, 0)) }
                val hints = async { server.hints(file, Place(0, 0), Place(1, 0)) }
                assertEquals(listOf("offered"), offers.await().map { it.label })
                assertEquals(listOf(0), uses.await()?.map { it.start.line })
                assertEquals(listOf(0), hints.await()?.map { it.place.line })
            }
        } finally {
            servers.closeAll()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun followDeduplicatesOpenChangeSaveAndCloseAcrossSplitViews() {
        val dir = Files.createTempDirectory("lsp-follow")
        val events = ArrayList<String>()
        val client = object : LanguageServerClient(
            dir.filePath,
            object : ServerKind {
                override val name = "none"
                override fun languageId(file: FilePath) = "rust"
                override fun command(root: FilePath): List<String>? = null
            },
        ) {
            override fun opened(file: FilePath, text: String) {
                events += "open:${file.name}:$text"
            }

            override fun changed(file: FilePath, change: ditto.ide.code.TextChange) {
                events += "change:${file.name}:${change.inserted}"
            }

            override fun saved(file: FilePath) {
                events += "save:${file.name}"
            }

            override fun closed(file: FilePath) {
                events += "close:${file.name}"
            }
        }
        try {
            val file = dir.resolve("lib.rs").filePath
            val buffer = ditto.ide.code.TextBuffer("fn a() {}\n")
            val first = client.follow(file, buffer)
            val second = client.follow(file, buffer)
            assertEquals(listOf("open:lib.rs:fn a() {}\n"), events, "second split view must not send duplicate didOpen")

            buffer.replace(Place(0, 0), Place(0, 0), "// ")
            assertEquals(
                listOf("open:lib.rs:fn a() {}\n", "change:lib.rs:// "),
                events,
                "shared buffer edit must send didChange once across split views",
            )

            val saveToken = Any()
            first.saved(saveToken)
            second.saved(saveToken)
            assertEquals(3, events.size, "shared save must send didSave once across split views")
            assertEquals("save:lib.rs", events.last())

            assertEquals(false, first.release(), "closing first view while second stays open must not close on server")
            assertEquals(false, first.release(), "releasing an already released handle is a no-op")
            assertEquals(3, events.size)

            buffer.replace(Place(0, 0), Place(0, 0), "!")
            assertEquals("change:lib.rs:!", events.last(), "surviving view still delivers edits")

            assertTrue(second.release(), "closing last view closes document on server")
            assertEquals("close:lib.rs", events.last())

            buffer.replace(Place(0, 0), Place(0, 0), "?")
            assertEquals("close:lib.rs", events.last(), "edits after last view closes no longer notify server")
        } finally {
            client.close()
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun aProgramFormatsTheTextOnItsInput() {
        Assumptions.assumeTrue(Programs.run(listOf(Programs.tool("gofmt")), null, input = ByteArray(0)) != null, "gofmt")
        val gofmt = ProgramFormatter("gofmt") { _, _ -> listOf("gofmt") }
        assertEquals("package main\n\nfunc main() {\n}\n", gofmt.format("package main\nfunc  main(){\n}\n", null, "\t").getOrThrow())
        val broken = gofmt.format("package main\nfunc main( {\n", null, "\t")
        assertTrue(broken.isFailure)
        assertTrue("expected" in gofmt.reason(broken.exceptionOrNull()!!), gofmt.reason(broken.exceptionOrNull()!!))
    }

    private companion object {
        /** A language server that takes 300 ms over a completion, and answers all else at once with the completions it is at work on as its line. */
        val STAND_IN = """
            import java.io.*;
            import java.util.concurrent.*;
            import java.util.concurrent.atomic.*;
            import java.util.regex.*;

            class StandIn {
                static final OutputStream out = System.out;

                static synchronized void answer(String id, String result) throws IOException {
                    byte[] body = ("{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":" + result + "}").getBytes("UTF-8");
                    out.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes("UTF-8"));
                    out.write(body);
                    out.flush();
                }

                public static void main(String[] arguments) throws Exception {
                    ScheduledExecutorService later = Executors.newSingleThreadScheduledExecutor(task -> { Thread t = new Thread(task); t.setDaemon(true); return t; });
                    AtomicInteger completing = new AtomicInteger();
                    DataInputStream in = new DataInputStream(new BufferedInputStream(System.in));
                    while (true) {
                        int length = 0;
                        for (String line = in.readLine(); line == null || !line.isEmpty(); line = in.readLine()) {
                            if (line == null) return;
                            if (line.toLowerCase().startsWith("content-length:")) length = Integer.parseInt(line.substring(15).trim());
                        }
                        String message = new String(in.readNBytes(length), "UTF-8");
                        Matcher id = Pattern.compile("\"id\":(\\d+)").matcher(message);
                        Matcher method = Pattern.compile("\"method\":\"([^\"]+)\"").matcher(message);
                        if (!id.find() || !method.find()) continue;
                        String at = "{\"line\":" + completing.get() + ",\"character\":0}";
                        switch (method.group(1)) {
                            case "initialize" -> answer(id.group(1), "{\"capabilities\":{}}");
                            case "textDocument/completion" -> {
                                completing.incrementAndGet();
                                later.schedule(() -> { completing.decrementAndGet(); answer(id.group(1), "[{\"label\":\"offered\"}]"); return null; }, 300, TimeUnit.MILLISECONDS);
                            }
                            case "textDocument/documentHighlight" -> answer(id.group(1), "[{\"range\":{\"start\":" + at + ",\"end\":" + at + "}}]");
                            case "textDocument/inlayHint" -> answer(id.group(1), "[{\"position\":" + at + ",\"label\":\"x\",\"kind\":2}]");
                            default -> answer(id.group(1), "null");
                        }
                    }
                }
            }
        """.trimIndent()
    }
}
