package ditto.ide.java

import ditto.ide.code.Place
import ditto.ide.lsp.Change
import ditto.ide.lsp.LanguageServerClient
import ditto.ide.lsp.LanguageServers
import ditto.ide.lsp.Problem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The javac server as the editor reaches it, through the protocol alone. */
class JavaServerTest {
    private val shapes = """
        package demo;

        /** Shapes. */
        public class Shapes {
            /** A side's square. */
            public static int area(int side) {
                return side * side;
            }
        }
    """.trimIndent()

    private val main = """
        package demo;

        public class Main {
            public static void main(String[] args) {
                int total = Shapes.area(2) + Shapes.area(3);
                String wrong = total;
            }
        }
    """.trimIndent()

    private fun project(test: suspend (Path, LanguageServers) -> Unit) {
        val dir = Files.createTempDirectory("java-server")
        val servers = LanguageServers(JavaServer, client = ::JavaServerClient)
        try {
            dir.resolve("demo").createDirectories()
            dir.resolve("demo/Shapes.java").writeText(shapes)
            dir.resolve("demo/Main.java").writeText(main)
            runBlocking { withTimeout(120_000) { test(dir, servers) } }
        } finally {
            servers.closeAll()
            dir.toFile().deleteRecursively()
        }
    }

    private suspend fun LanguageServerClient.problemsOnce(file: FilePath, found: (List<Problem>) -> Boolean): List<Problem> =
        problems(file).first(found)

    @Test
    fun aFileOfNoBuildIsCheckedAndReadByJavac() = project { dir, servers ->
        val file = dir.resolve("demo/Main.java").filePath
        val shapesFile = dir.resolve("demo/Shapes.java").filePath
        val server = assertNotNull(servers.startIn(dir.filePath))
        assertTrue(server.started(), server.failure ?: "started")
        server.opened(file, main)
        val problems = server.problemsOnce(file) { it.isNotEmpty() }
        assertEquals(listOf(5), problems.map { it.start.line }, problems.joinToString { it.message })
        assertTrue("incompatible types" in problems.single().message, problems.single().message)

        val call = Place(4, 30)
        assertEquals(shapesFile, server.definition(file, call)?.file)
        assertEquals(Place(5, 22), server.definition(file, call)?.place)
        val hover = assertNotNull(server.hover(file, call))
        assertTrue("area" in hover && "square" in hover, hover)
        assertEquals(listOf("Main", "main"), server.outline(file).flatMap { type -> listOf(type.name) + type.children.map { it.name } })
        val uses = server.references(file, call)
        assertEquals(listOf(4, 4), uses.map { it.start.line }, "uses: ${uses.map { it.file.name to it.start }}")
        server.opened(shapesFile, shapes)
        // Asked again until it has been told what the file is compiled with.
        var from = server.references(shapesFile, Place(5, 23))
        while (from.isEmpty()) { delay(100); from = server.references(shapesFile, Place(5, 23)) }
        assertEquals(2, from.size, "from the declaration, in another file")

        // Fixed as typed, the problem goes.
        server.changed(file, ditto.ide.code.TextChange(Place(5, 8), "String", "int"))
        server.problemsOnce(file) { it.isEmpty() }
    }

    @Test
    fun aNameOfTheKotlinBesideIsNotCalledWrongAndAnUnreadBuildChecksSyntaxAlone() = project { dir, servers ->
        val file = dir.resolve("demo/Uses.java").filePath
        val text = "package demo;\n\nclass Uses {\n    Object made = new FromKotlin();\n    Object missing = new Missing();\n}\n"
        dir.resolve("demo/Uses.java").writeText(text)
        dir.resolve("demo/FromKotlin.kt").writeText("package demo\n\nclass FromKotlin\n")
        val server = assertNotNull(servers.startIn(dir.filePath))
        assertTrue(server.started(), server.failure ?: "started")
        server.opened(file, text)
        // Its context is read as of a file of no build; told the Kotlin beside it, its name is not Java's mistake.
        server.problemsOnce(file) { found -> found.map { it.start.line } == listOf(3, 4) }
        server.tell(file, full = true, roots = listOf(dir), kotlin = listOf(dir))
        server.problemsOnce(file) { found -> found.map { it.start.line } == listOf(4) }
        // Where the build is not read, names are not known, so none is called wrong.
        server.tell(file, full = false, roots = emptyList(), kotlin = emptyList())
        server.problemsOnce(file) { it.isEmpty() }
    }

    @Test
    fun completionOffersStaticInstanceArrayPackageAndScopeMembers() = project { dir, servers ->
        val file = dir.resolve("demo/Comp.java").filePath
        val server = assertNotNull(servers.startIn(dir.filePath))
        assertTrue(server.started(), server.failure ?: "started")

        suspend fun offersIn(body: String, line: Int, col: Int): List<ditto.ide.lsp.Completion> {
            val text = """
                package demo;

                import java.util.List;

                public class Comp {
                    private int count;

                    public void demo(String text, List<String> names, String[] args) {
                        int localVal = 1;
                        $body
                    }
                }
            """.trimIndent()
            dir.resolve("demo/Comp.java").writeText(text)
            server.closed(file)
            server.opened(file, text)
            server.tell(file, full = true, roots = listOf(dir), kotlin = emptyList())
            return server.completion(file, Place(line, col))
        }

        // Static member completion after `Shapes.`
        val staticOffers = offersIn("Shapes.", 9, 15)
        val area = staticOffers.firstOrNull { it.label == "area" }
        assertNotNull(area, "expected Shapes.area in ${staticOffers.map { it.label }}")
        assertEquals("area()", area.insert)
        assertEquals(5, area.caret, "1-arg method places caret inside parentheses")
        assertTrue("int" in area.detail, "detail has type: ${area.detail}")

        // Instance member completion after `text.`
        val instanceOffers = offersIn("text.", 9, 13)
        val length = instanceOffers.firstOrNull { it.label == "length" }
        assertNotNull(length, "expected String.length in ${instanceOffers.map { it.label }}")
        assertEquals("length()", length.insert)
        assertEquals(8, length.caret, "0-arg method places caret after ()")

        // Generic substitution on `names.` (`List<String>.get(int)` returns `String`)
        val genericOffers = offersIn("names.", 9, 14)
        val get = genericOffers.firstOrNull { it.label == "get" }
        assertNotNull(get, "expected List.get in ${genericOffers.map { it.label }}")
        assertTrue("String" in get.detail, "expected substituted String return type in ${get.detail}")

        // Array `.length`
        val arrayOffers = offersIn("args.", 9, 13)
        assertTrue(arrayOffers.any { it.label == "length" && it.detail == "int" }, "expected array length in ${arrayOffers.map { it.label to it.detail }}")

        // Package completion after `java.util.`
        val pkgOffers = offersIn("java.util.", 9, 18)
        assertTrue(pkgOffers.any { it.label == "ArrayList" }, "expected ArrayList in ${pkgOffers.map { it.label }}")
        assertTrue(pkgOffers.any { it.label == "concurrent" }, "expected concurrent subpackage in ${pkgOffers.map { it.label }}")

        // Scope completion for `loc` -> `localVal`, plus enclosing field `count` / same-package `Shapes`
        val scopeOffers = offersIn("loc", 9, 11)
        assertTrue(scopeOffers.any { it.label == "localVal" }, "expected localVal in ${scopeOffers.map { it.label }}")
        val allScope = offersIn("", 9, 8)
        assertTrue(allScope.any { it.label == "count" }, "expected field count in ${allScope.map { it.label }}")
        assertTrue(allScope.any { it.label == "Shapes" }, "expected same-package Shapes in ${allScope.map { it.label }}")
        assertTrue(allScope.any { it.label == "return" }, "expected keyword return in ${allScope.map { it.label }}")
    }

    @Test
    fun renameUpdatesMethodClassConstructorAndFileAndRejectsJdkOrInvalidNames() = project { dir, servers ->
        val shapesWithCtor = """
            package demo;

            public class Shapes {
                public Shapes() {}

                public static int area(int side) {
                    return side * side;
                }
            }
        """.trimIndent()
        val shapesFile = dir.resolve("demo/Shapes.java").filePath
        val mainFile = dir.resolve("demo/Main.java").filePath
        dir.resolve("demo/Shapes.java").writeText(shapesWithCtor)
        val mainWithCtor = """
            package demo;

            public class Main {
                public static void main(String[] args) {
                    Shapes s = new Shapes();
                    int total = Shapes.area(2) + Shapes.area(3);
                    total = total + 1;
                }
            }
        """.trimIndent()
        dir.resolve("demo/Main.java").writeText(mainWithCtor)

        val server = assertNotNull(servers.startIn(dir.filePath))
        assertTrue(server.started(), server.failure ?: "started")
        server.opened(shapesFile, shapesWithCtor)
        server.opened(mainFile, mainWithCtor)
        server.tell(shapesFile, full = true, roots = listOf(dir), kotlin = emptyList())
        server.tell(mainFile, full = true, roots = listOf(dir), kotlin = emptyList())

        // Document highlights mark reads and writes of local variable `total`.
        val highlights = assertNotNull(server.uses(mainFile, Place(5, 14)))
        assertEquals(3, highlights.size, "declaration + assignment + read of total")
        assertEquals(2, highlights.count { it.write }, "declaration with initializer + assignment are writes")

        // JDK class `String` cannot be renamed; project symbols can.
        assertNotNull(server.cannotRename(mainFile, Place(3, 28)), "JDK String should not be renamable")
        assertNull(server.cannotRename(shapesFile, Place(5, 24)), "project method area is renamable")

        // Invalid Java identifier rejected.
        val invalid = server.rename(shapesFile, Place(5, 24), "class")
        assertNotNull(invalid.why, "keyword 'class' must be rejected")

        // Rename method `area` -> `square` updates both Shapes.java and Main.java.
        val methodRename = server.rename(shapesFile, Place(5, 24), "square")
        assertNull(methodRename.why, methodRename.why ?: "")
        val methodEdits = methodRename.parts.filterIsInstance<Change.Text>().associateBy { it.file }
        assertEquals(1, methodEdits[shapesFile]?.edits?.size)
        assertEquals(2, methodEdits[mainFile]?.edits?.size)

        // Rename class `Shapes` -> `Geometry` updates class, constructor, usages, and moves Shapes.java -> Geometry.java.
        val classRename = server.rename(shapesFile, Place(2, 15), "Geometry")
        assertNull(classRename.why, classRename.why ?: "")
        val classEdits = classRename.parts.filterIsInstance<Change.Text>().associateBy { it.file }
        assertEquals(2, classEdits[shapesFile]?.edits?.size, "class declaration + constructor declaration")
        assertEquals(4, classEdits[mainFile]?.edits?.size, "type + new + 2 static calls")
        val moved = classRename.parts.filterIsInstance<Change.Moved>().single()
        assertEquals(shapesFile, moved.from)
        assertEquals(dir.resolve("demo/Geometry.java").filePath, moved.to)
    }

    @Test
    fun kotlinReferencesAndRenameFollowJavaDeclarations() = project { dir, servers ->
        val shapesWithGetter = """
            package demo;

            public class Shapes {
                private final int size;

                public Shapes(int size) {
                    this.size = size;
                }

                public int getSize() {
                    return size;
                }

                public static int area(int side) {
                    return side * side;
                }
            }
        """.trimIndent()
        val ktSource = """
            package demo

            fun useShapes(): Int {
                val s = Shapes(4)
                return Shapes.area(s.size) + s.getSize()
            }
        """.trimIndent()
        val shapesFile = dir.resolve("demo/Shapes.java").filePath
        val ktFile = dir.resolve("demo/UseShapes.kt").filePath
        dir.resolve("demo/Shapes.java").writeText(shapesWithGetter)
        dir.resolve("demo/UseShapes.kt").writeText(ktSource)

        val server = assertNotNull(servers.startIn(dir.filePath))
        assertTrue(server.started(), server.failure ?: "started")
        server.opened(shapesFile, shapesWithGetter)
        server.tell(shapesFile, full = true, roots = listOf(dir), kotlin = listOf(dir))

        // Method `area`: referenced in Main.java (2) and UseShapes.kt (1).
        val areaRefs = server.references(shapesFile, Place(13, 24))
        assertTrue(areaRefs.any { it.file == ktFile && it.start.line == 4 }, "expected Kotlin ref to area in ${areaRefs.map { it.file.name to it.start }}")

        // Getter `getSize`: referenced in UseShapes.kt via synthetic property `s.size` AND direct `s.getSize()`.
        val getterRefs = server.references(shapesFile, Place(9, 17))
        val ktGetterRefs = getterRefs.filter { it.file == ktFile }
        assertEquals(2, ktGetterRefs.size, "expected synthetic property + direct call in Kotlin: ${ktGetterRefs.map { it.start to it.end }}")

        // Class `Shapes`: referenced in UseShapes.kt (constructor call + static receiver).
        val classRefs = server.references(shapesFile, Place(2, 15))
        val ktClassRefs = classRefs.filter { it.file == ktFile }
        assertEquals(2, ktClassRefs.size, "expected Kotlin constructor + qualifier refs: ${ktClassRefs.map { it.start }}")

        // Rename `area` -> `square` edits UseShapes.kt too.
        val areaRename = server.rename(shapesFile, Place(13, 24), "square")
        assertNull(areaRename.why, areaRename.why ?: "")
        val ktAreaEdits = areaRename.parts.filterIsInstance<Change.Text>().firstOrNull { it.file == ktFile }
        assertNotNull(ktAreaEdits, "expected rename edit in UseShapes.kt")
        assertEquals(1, ktAreaEdits.edits.size)

        // Rename `Shapes` -> `Geometry` edits UseShapes.kt too.
        val classRename = server.rename(shapesFile, Place(2, 15), "Geometry")
        assertNull(classRename.why, classRename.why ?: "")
        val ktClassEdits = classRename.parts.filterIsInstance<Change.Text>().firstOrNull { it.file == ktFile }
        assertNotNull(ktClassEdits, "expected class rename edits in UseShapes.kt")
        assertEquals(2, ktClassEdits.edits.size)
    }

    private fun LanguageServerClient.tell(file: FilePath, full: Boolean, roots: List<Path>, kotlin: List<Path>) {
        fun list(paths: List<Path>) = JsonArray(paths.map { JsonPrimitive(it.toString()) })
        (this as JavaServerClient).told(file, buildJsonObject {
            put("full", full)
            put("sources", list(roots))
            put("search", list(roots))
            put("kotlin", list(kotlin))
        })
    }
}
