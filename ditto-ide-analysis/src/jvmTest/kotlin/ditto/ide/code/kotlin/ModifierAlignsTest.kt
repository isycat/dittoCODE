package ditto.ide.code.kotlin

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Where an element stands in the layout that holds it: read from the code, and written as the interface editor's fields choose a place. */
class ModifierAlignsTest {
    private val code = """
        package game

        import androidx.compose.foundation.layout.Box
        import androidx.compose.foundation.layout.Column
        import androidx.compose.foundation.layout.Row
        import androidx.compose.ui.Alignment
        import androidx.compose.ui.Modifier

        @Composable
        fun Hud(shown: Boolean) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("plain")
                if (shown) {
                    Text("own", Modifier.padding(4.dp).align(Alignment.BottomEnd))
                }
                Row(Modifier, Arrangement.Start, Alignment.CenterVertically) {
                    Text("in row")
                    Text("row own", modifier = Modifier.align(Alignment.Bottom))
                }
                Column {
                    Text("in column")
                    Text("worked out", Modifier.align(side))
                    items.forEach { Text("each") }
                }
                Panel { Text("in panel") }
            }
        }
    """.trimIndent()

    /** The call that begins with [written], as the picture names it: where it starts and how long it is. */
    private fun at(written: String): Pair<Int, Int> {
        val start = code.indexOf(written)
        check(start >= 0) { written }
        return KotlinParsing.parse("Hud.kt", code) { file -> start to InterfaceEdits.callAt(file, start, 0)!!.textLength }
    }

    private fun aligned(element: String, holder: String, index: Int): ModifierAligns.Aligned? {
        val (start, length) = at(element)
        val (holderStart, holderLength) = at(holder)
        return ModifierAligns.aligned("Hud.kt", code, start, length, index, holderStart, holderLength)
    }

    private fun place(aligned: ModifierAligns.Aligned?) = aligned?.let { "${it.layout} ${it.x} ${it.y}" + if (it.own) " own" else "" }

    @Test
    fun anElementStandsWhereItsOwnAlignSaysAndElseWhereItsLayoutPutsAllItHolds() {
        assertEquals("BOX 0 0", place(aligned("Text(\"plain\")", "Box(", -1)), "the box's contentAlignment")
        assertEquals("BOX 1 1 own", place(aligned("Text(\"own\"", "Box(", 1)), "inside an if of the box's braces")
        assertEquals("ROW 0 0", place(aligned("Text(\"in row\")", "Row(", -1)), "the row's verticalAlignment, given by its place")
        assertEquals("ROW 0 1 own", place(aligned("Text(\"row own\"", "Row(", 1)))
        assertEquals("COLUMN -1 0", place(aligned("Text(\"in column\")", "Column {", -1)), "a column given nothing starts what it holds at its start")
        assertEquals("COLUMN null null own", place(aligned("Text(\"worked out\"", "Column {", 1)), "a place code works out is its own, and not known")
    }

    @Test
    fun onlyALayoutOfComposesOwnWithTheElementStraightInItsBracesAlignsIt() {
        assertNull(aligned("Text(\"each\")", "Column {", -1), "written in another call's braces: the column's scope may not be its layout")
        assertNull(aligned("Text(\"in panel\")", "Panel {", -1), "a component of the game's is no layout that aligns")
        assertNull(aligned("Text(\"in row\")", "Box(", -1), "the box does not hold it: the row does")
        val (start, length) = at("Text(\"plain\")")
        val (holderStart, holderLength) = at("Box(")
        val own = code.replace("import androidx.compose.foundation.layout.Box\n", "")
        assertNull(
            ModifierAligns.layout("Hud.kt", own, start - (code.length - own.length), length, holderStart - (code.length - own.length), holderLength),
            "a Box that is not Compose's own, by the file's imports",
        )
        val all = code.replace("import androidx.compose.foundation.layout.Box\n", "import androidx.compose.foundation.layout.*\n")
        val moved = all.length - code.length
        assertEquals(ModifierAligns.Layout.BOX, ModifierAligns.layout("Hud.kt", all, start + moved, length, holderStart + moved, holderLength), "the whole package imported")
    }

    @Test
    fun aPlaceChosenIsWrittenIntoTheModifier() {
        val box = ModifierAligns.Layout.BOX
        val none = ModifierAligns.align(null, box, 1, -1)
        assertEquals("Modifier.align(Alignment.TopEnd)", none.code)
        assertEquals(listOf("androidx.compose.ui.Modifier", "androidx.compose.ui.Alignment"), none.imports)
        assertEquals("Modifier.align(Alignment.Center).size(180.dp)", ModifierAligns.align("Modifier.size(180.dp)", box, 0, 0).code, "first in the chain")
        assertEquals("modifier.align(Alignment.BottomStart)", ModifierAligns.align("modifier", box, -1, 1).code, "on what the chain is called on")
        assertEquals(
            "Modifier.padding(4.dp).align(Alignment.CenterStart)\n    .background(GLOW)",
            ModifierAligns.align("Modifier.padding(4.dp).align(Alignment.BottomEnd)\n    .background(GLOW)", box, -1, 0).code,
            "the align it has is changed where it stands",
        )
        assertEquals("Modifier.align(Alignment.CenterVertically)", ModifierAligns.align("Modifier.align(side)", ModifierAligns.Layout.ROW, 0, 0).code, "a row aligns up and down")
        assertEquals("Modifier.align(Alignment.End)", ModifierAligns.align("Modifier", ModifierAligns.Layout.COLUMN, 1, 0).code, "a column from side to side")
        val computed = ModifierAligns.align("if (wide) Modifier else small", box, 0, 0)
        assertNull(computed.code)
        assertNotNull(computed.why)
    }

    @Test
    fun aPlaceTakenAwayLeavesTheRestOfTheChain() {
        val box = ModifierAligns.Layout.BOX
        assertEquals("Modifier.size(180.dp)", ModifierAligns.align("Modifier.align(Alignment.TopEnd).size(180.dp)", box, null, null).code)
        assertEquals(
            "Modifier.padding(4.dp)\n    .background(GLOW)",
            ModifierAligns.align("Modifier.padding(4.dp)\n    .align(Alignment.BottomEnd)\n    .background(GLOW)", box, null, null).code,
            "a line of its own goes with it",
        )
        assertEquals("Modifier", ModifierAligns.align("Modifier.align(Alignment.TopEnd)", box, null, null).code)
        assertEquals("Modifier.size(4.dp)", ModifierAligns.align("Modifier.size(4.dp)", box, null, null).code, "nothing to take away")
        assertNull(ModifierAligns.align(null, box, null, null).code)
    }

    @Test
    fun everyPlaceIsWrittenAsItIsRead() {
        for (layout in ModifierAligns.Layout.entries) {
            for (y in -1..1) for (x in -1..1) {
                if (!layout.across && x != 0 || !layout.down && y != 0) continue
                assertEquals(x to y, layout.place(layout.code(x, y)), "$layout $x $y")
            }
        }
        assertEquals("Alignment.TopEnd", ModifierAligns.Layout.BOX.code(1, -1))
        assertNull(ModifierAligns.Layout.ROW.place("Alignment.TopEnd"), "a box's place is none of a row's")
        assertEquals(1 to 1, ModifierAligns.Layout.BOX.place("BottomEnd"), "imported by its own name")
        assertNull(ModifierAligns.Layout.BOX.place("theme.BottomEnd"))
    }
}
