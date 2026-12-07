package ditto.ide.code.kotlin

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A modifier as the chain of calls it is written as: each found where it stands, one taken out, one written at its end. */
class ModifierLinksTest {
    private val lines = "Modifier.align(Alignment.TopEnd).size(180.dp)\n    .graphicsLayer {\n        alpha = warmth.floatValue\n    }\n    .background(GLOW)"

    private fun links(modifier: String) = ModifierLinks.links(modifier)?.map { modifier.substring(it.offset, it.offset + it.length).also { written -> assertEquals(it.name, written.substringBefore('(').substringBefore(' ')) } }

    @Test
    fun eachCallOfTheChainIsFoundWhereItStands() {
        assertEquals(listOf("align(Alignment.TopEnd)", "size(180.dp, 180.dp)"), links("Modifier.align(Alignment.TopEnd).size(180.dp, 180.dp)"))
        assertEquals(
            listOf("align(Alignment.TopEnd)", "size(180.dp)", "graphicsLayer {\n        alpha = warmth.floatValue\n    }", "background(GLOW)"), links(lines),
            "calls on lines of their own, one given braces alone",
        )
        assertEquals(listOf("padding(horizontal = 28.dp, vertical = 8.dp)"), links("modifier.padding(horizontal = 28.dp, vertical = 8.dp)"), "chained on a name")
        assertEquals(listOf("then(other)", "padding(2.dp)"), links("Modifier.then(other).padding(2.dp)"))
        assertEquals(emptyList(), links("Modifier"))
        assertEquals(emptyList(), links("modifier"))
        // Worked out in code: no chain to show link by link.
        assertNull(links("if (wide) Modifier.width(4.dp) else Modifier"))
        assertNull(links("base().padding(4.dp)"))
        assertNull(links("Modifier.padding(4.dp) then other"))
        assertNull(links("Tokens.modifier.padding(4.dp)"))
        assertNull(links("Modifier.padding(4.dp)\nval next = 1"), "more than one thing is no modifier's code")
        assertNull(links("Modifier.padding("))
    }

    @Test
    fun theCallAValueIsWrittenAsIsFoundWhereItStands() {
        fun called(value: String) = ModifierLinks.called(value)?.let { value.substring(it.offset, it.offset + it.length).also { written -> assertEquals(it.name, written.substringBefore('(')) } }
        assertEquals("RoundedCornerShape(8.dp)", called("RoundedCornerShape(8.dp)"))
        assertEquals("Shadow(radius = 28.dp, color = Color(0xA6000000))", called("Shadow(radius = 28.dp, color = Color(0xA6000000))"))
        assertEquals("spacedBy(4.dp)", called("Arrangement.spacedBy(4.dp)"), "of a name")
        assertEquals("linearGradient(\n    listOf(Color.Red, Color.Blue),\n)", called("Brush.linearGradient(\n    listOf(Color.Red, Color.Blue),\n)"))
        assertEquals("rounded(4.dp)", called("Tokens.shapes.rounded(4.dp)"), "of names")
        assertEquals("copy(fontSize = 20.sp)", called("style.copy(fontSize = 20.sp)"))
        // Anything else is edited as the code it is.
        assertNull(called("CircleShape"))
        assertNull(called("Color.Red"))
        assertNull(called("12.dp"))
        assertNull(called("RoundedCornerShape(8.dp).copy(topStart = ZeroCornerSize)"), "a chain of several")
        assertNull(called("if (round) CircleShape else RoundedCornerShape(8.dp)"))
        assertNull(called("shapes().small(4.dp)"))
        assertNull(called("RoundedCornerShape(8.dp)\nval next = 1"))
        assertNull(called("RoundedCornerShape("))
    }

    @Test
    fun aCallIsTakenOutWithItsDotAndALineOfItsOwn() {
        assertEquals("Modifier.size(180.dp, 180.dp)", ModifierLinks.unlinked("Modifier.align(Alignment.TopEnd).size(180.dp, 180.dp)", 0))
        assertEquals("Modifier.align(Alignment.TopEnd)", ModifierLinks.unlinked("Modifier.align(Alignment.TopEnd).size(180.dp, 180.dp)", 1))
        assertEquals("Modifier", ModifierLinks.unlinked("Modifier.padding(4.dp)", 0), "the last of them leaves what they were called on")
        assertEquals("Modifier.align(Alignment.TopEnd).size(180.dp)\n    .background(GLOW)", ModifierLinks.unlinked(lines, 2))
        assertEquals(lines.removeSuffix("\n    .background(GLOW)"), ModifierLinks.unlinked(lines, 3))
        assertEquals(lines.replace(".size(180.dp)", ""), ModifierLinks.unlinked(lines, 1))
        assertNull(ModifierLinks.unlinked("Modifier.padding(4.dp)", 1))
        assertNull(ModifierLinks.unlinked("if (wide) Modifier.width(4.dp) else Modifier", 0))
    }

    @Test
    fun aCallIsMovedAmongTheOthersAndTheChainKeepsItsLines() {
        val chain = "Modifier.align(Alignment.TopEnd).size(180.dp).padding(8.dp)"
        assertEquals("Modifier.size(180.dp).align(Alignment.TopEnd).padding(8.dp)", ModifierLinks.moved(chain, 0, 2), "to stand before the third")
        assertEquals("Modifier.size(180.dp).padding(8.dp).align(Alignment.TopEnd)", ModifierLinks.moved(chain, 0, 3), "after the last")
        assertEquals("Modifier.padding(8.dp).align(Alignment.TopEnd).size(180.dp)", ModifierLinks.moved(chain, 2, 0))
        assertEquals("Modifier.align(Alignment.TopEnd).padding(8.dp).size(180.dp)", ModifierLinks.moved(chain, 2, 1))
        // Where it stands already: before itself, or before the one after it.
        assertEquals(chain, ModifierLinks.moved(chain, 1, 1))
        assertEquals(chain, ModifierLinks.moved(chain, 1, 2))
        // The lines stay as they are written: the calls change places among them, braces and all.
        assertEquals(
            "Modifier.background(GLOW).align(Alignment.TopEnd)\n    .size(180.dp)\n    .graphicsLayer {\n        alpha = warmth.floatValue\n    }",
            ModifierLinks.moved(lines, 3, 0),
        )
        assertEquals(
            "Modifier.align(Alignment.TopEnd).graphicsLayer {\n        alpha = warmth.floatValue\n    }\n    .size(180.dp)\n    .background(GLOW)",
            ModifierLinks.moved(lines, 2, 1),
        )
        // What it writes is a chain of the same calls.
        assertEquals(listOf("background(GLOW)", "align(Alignment.TopEnd)", "size(180.dp)"), links(ModifierLinks.moved(lines, 3, 0)!!)?.take(3))
        assertNull(ModifierLinks.moved(chain, 3, 0), "no such call")
        assertNull(ModifierLinks.moved(chain, 0, 4), "no such place")
        assertNull(ModifierLinks.moved("if (wide) Modifier.width(4.dp) else Modifier", 0, 1))
    }

    @Test
    fun aCallIsWrittenAtTheEndOfTheChainAsTheChainIsWritten() {
        assertEquals("Modifier.padding(8.dp)", ModifierLinks.linked("Modifier", "padding(8.dp)"))
        assertEquals("modifier.size(4.dp).padding(8.dp)", ModifierLinks.linked("modifier.size(4.dp)", "padding(8.dp)"))
        assertEquals("$lines\n    .padding(8.dp)", ModifierLinks.linked(lines, "padding(8.dp)"), "on a line of its own, as the last one is")
        assertEquals("Modifier\n    .size(4.dp)\n    .alpha(0.5f)", ModifierLinks.linked("Modifier\n    .size(4.dp)", "alpha(0.5f)"))
        assertNull(ModifierLinks.linked("if (wide) Modifier.width(4.dp) else Modifier", "padding(8.dp)"))
        // What it writes is a chain of one call more, the others as they were.
        assertEquals(listOf("size(4.dp)", "padding(8.dp)"), links(ModifierLinks.linked("Modifier.size(4.dp)", "padding(8.dp)")!!))
    }
}
