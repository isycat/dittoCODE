package ditto.ide.structure.view

import ditto.ide.structure.StructureKind
import ditto.ide.structure.StructureNode
import ditto.ide.structure.StructureProblem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The outline's rows as the panel draws them: opened, filtered, sorted, followed and with their problems. */
class StructureTreeTest {
    private fun node(name: String, kind: StructureKind, start: Int, end: Int, vararg children: StructureNode) =
        StructureNode(name, kind, start, end, children = children.toList())

    // class Box (0..100) { fun make (10..30) { prop inner (12..20) }, val size (40..50), fun make (60..90) }; fun top (110..120)
    private val outline = listOf(
        node("Box", StructureKind.CLASS, 0, 100,
            node("make", StructureKind.FUNCTION, 10, 30, node("inner", StructureKind.PROPERTY, 12, 20)),
            node("size", StructureKind.PROPERTY, 40, 50),
            node("make", StructureKind.FUNCTION, 60, 90),
        ),
        node("top", StructureKind.FUNCTION, 110, 120),
    )

    /** A path as names: `Box/make#2` for the second `make` in `Box`. */
    private fun named(path: String): String = Regex("""\d+:(.*?)#(\d+)/""").findAll(path).joinToString("/") { it.groupValues[1] + if (it.groupValues[2] != "1") "#" + it.groupValues[2] else "" }

    private fun shown(rows: List<StructureRow>) = rows.joinToString(" ") { ">".repeat(it.level) + named(it.path) + if (it.open) "+" else "" }

    @Test
    fun theTopTwoLevelsOpenFirst() {
        assertEquals("Box+ >Box/make >Box/size >Box/make#2 top", shown(StructureTree.rows(outline, Expansion())))
        assertEquals("Box+ >Box/make+ >>Box/make/inner >Box/size >Box/make#2 top", shown(StructureTree.rows(outline, Expansion.ALL)))
        assertEquals("Box top", shown(StructureTree.rows(outline, Expansion.NONE)))
        assertEquals("Box top", shown(StructureTree.rows(outline, Expansion().close("3:Box#1/", 0))))
    }

    @Test
    fun sortingOrdersEachLevelAndKeepsPaths() {
        assertEquals("Box+ >Box/make >Box/make#2 >Box/size top", shown(StructureTree.rows(outline, Expansion(), StructureSort.NAME)))
        // Kind: VS Code's category order, properties after functions.
        assertEquals("Box+ >Box/make >Box/make#2 >Box/size top", shown(StructureTree.rows(outline, Expansion(), StructureSort.KIND)))
        assertEquals("Box+ >Box/make >Box/make#2 >Box/size top", shown(StructureTree.rows(listOf(outline[1], outline[0]), Expansion(), StructureSort.KIND)))
    }

    @Test
    fun aFilterKeepsMatchesAndTheirParentsOpen() {
        val rows = StructureTree.rows(outline, Expansion.NONE, filter = "inn")
        assertEquals("Box+ >Box/make+ >>Box/make/inner", shown(rows))
        assertContentEquals(intArrayOf(0, 1, 2), rows.last().matched)
        assertEquals("", shown(StructureTree.rows(outline, Expansion(), filter = "zz")))
    }

    @Test
    fun camelHumpsMatchWordStarts() {
        assertContentEquals(intArrayOf(0, 3), StructureTree.match("getItem", "gI"))
        assertContentEquals(intArrayOf(0, 1, 4), StructureTree.match("readConfig", "reC"))
        assertContentEquals(intArrayOf(4, 5, 6), StructureTree.match("my_snake_case", "nak"))
        assertContentEquals(intArrayOf(0, 3, 9), StructureTree.match("my_snake_case", "msc"))
        assertNull(StructureTree.match("getItem", "gt"))
        // A long run of one letter costs its length, not every way through it.
        assertNull(StructureTree.match("a".repeat(200), "a".repeat(30) + "b"))
    }

    @Test
    fun theCaretChoosesTheDeepestNodeRoundIt() {
        assertEquals(listOf("Box", "Box/make", "Box/make/inner"), StructureTree.pathAt(outline, 15)?.map(::named))
        assertEquals(listOf("Box", "Box/make#2"), StructureTree.pathAt(outline, 70)?.map(::named))
        assertEquals(listOf("Box"), StructureTree.pathAt(outline, 35)?.map(::named))
        assertNull(StructureTree.pathAt(outline, 105))
    }

    @Test
    fun namesHoldingWhatPathsAreMadeOfStayApart() {
        val nodes = listOf(node("a/b", StructureKind.KEY, 0, 1), node("a", StructureKind.TABLE, 2, 5, node("b", StructureKind.KEY, 3, 4)), node("x#2", StructureKind.KEY, 6, 7), node("x", StructureKind.KEY, 8, 9), node("x", StructureKind.KEY, 10, 11))
        val paths = StructureTree.rows(nodes, Expansion.ALL).map { it.path }
        assertEquals(paths.size, paths.toSet().size, paths.toString())
    }

    @Test
    fun problemsAreCountedOnEveryNodeHoldingThem() {
        val problems = listOf(StructureProblem(14, 15, true), StructureProblem(45, 46, false), StructureProblem(115, 116, true))
        val rows = StructureTree.rows(outline, Expansion(), problems = problems).associateBy { named(it.path) }
        assertEquals(1 to 1, rows.getValue("Box").let { it.errors to it.warnings })
        assertEquals(1 to 0, rows.getValue("Box/make").let { it.errors to it.warnings })
        assertEquals(0 to 0, rows.getValue("Box/make#2").let { it.errors to it.warnings })
        assertEquals(1 to 0, rows.getValue("top").let { it.errors to it.warnings })
    }
}
