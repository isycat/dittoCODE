package ditto.ide.code.kotlin

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** Code of several lines as the same code on one, and the lines given back to a chain typed on one. */
class CodeLinesTest {
    private val glow = "Modifier.align(Alignment.TopEnd).background(GLOW)\n    .size(180.dp)\n    .graphicsLayer {\n        blendMode = BlendMode.Plus\n        alpha = warmth.floatValue\n    },"
        .removeSuffix(",")

    @Test
    fun codeOfSeveralLinesIsTheSameCodeOnOne() {
        assertEquals("Modifier.align(Alignment.TopEnd).background(GLOW).size(180.dp).graphicsLayer { blendMode = BlendMode.Plus; alpha = warmth.floatValue }", CodeLines.flat(glow))
        assertEquals("Modifier.size(4.dp)", CodeLines.flat("Modifier.size(4.dp)"), "on one already")
        assertEquals("Brush.linearGradient(listOf(Color.Red, Color.Blue),)", CodeLines.flat("Brush.linearGradient(\n    listOf(Color.Red, Color.Blue),\n)"))
        assertEquals("{ score.value += 1; shown = true }", CodeLines.flat("{\n    score.value += 1\n    shown = true\n}"))
        assertEquals("{ score.value += 1; shown = true }", CodeLines.flat("{\n    score.value += 1;\n    shown = true\n}"), "a semicolon already there")
        assertEquals("{ index -> Row(index) }", CodeLines.flat("{ index ->\n    Row(index)\n}"))
        assertEquals("when (side) { Side.Left -> 4.dp; else -> 8.dp }", CodeLines.flat("when (side) {\n    Side.Left -> 4.dp\n    else -> 8.dp\n}"))
        assertEquals("if (wide) Modifier.width(4.dp) else Modifier", CodeLines.flat("if (wide) Modifier.width(4.dp)\nelse Modifier"))
        assertEquals("first ?: second", CodeLines.flat("first\n    ?: second"))
        assertEquals("Modifier.size(4.dp).padding(2.dp)", CodeLines.flat("Modifier.\n    size(4.dp)\n    .padding(2.dp)"), "a dot at a line's end")
        // A comment to the end of its line ends where it says it does.
        assertEquals("Modifier.size(4.dp) /* as the icon */.padding(2.dp)", CodeLines.flat("Modifier.size(4.dp) // as the icon\n    .padding(2.dp)"))
        assertEquals("{ /* first */ one(); /* then */ two() }", CodeLines.flat("{\n    // first\n    one()\n    // then\n    two()\n}"))
    }

    @Test
    fun whatCannotStandOnOneLineStaysAsItIs() {
        val text = "label(\"\"\"\n    two\n    lines\n\"\"\")"
        assertEquals(text, CodeLines.flat(text), "a string of several lines")
        val said = "Modifier /* of\n two lines */ .size(4.dp)"
        assertEquals(said, CodeLines.flat(said))
        val closes = "Modifier // ends */ here\n    .size(4.dp)"
        assertEquals(closes, CodeLines.flat(closes))
        val broken = "Modifier.size(\n    4.dp"
        assertEquals(broken, CodeLines.flat(broken), "code that does not read")
        val two = "Modifier\nval next = 1"
        assertEquals(two, CodeLines.flat(two))
    }

    @Test
    fun aChainTypedOnOneLineIsGivenTheLinesItStoodOn() {
        val flat = CodeLines.flat(glow)
        assertEquals(glow, CodeLines.shaped(flat, glow), "typed as it was, it is written as it was")
        assertEquals(glow.replace("180.dp", "200.dp"), CodeLines.shaped(flat.replace("180.dp", "200.dp"), glow))
        // A call typed anew goes where the one at its place stood; one past the last, as the last.
        assertEquals(
            "Modifier.align(Alignment.TopEnd).background(GLOW)\n    .size(180.dp)\n    .graphicsLayer {\n        blendMode = BlendMode.Plus\n        alpha = warmth.floatValue\n    }\n    .padding(4.dp)",
            CodeLines.shaped("$flat.padding(4.dp)", glow),
        )
        assertEquals(
            "Modifier.align(Alignment.TopEnd).padding(4.dp)\n    .background(GLOW)\n    .size(180.dp)",
            CodeLines.shaped("Modifier.align(Alignment.TopEnd).padding(4.dp).background(GLOW).size(180.dp)", glow),
        )
        // The braces changed are written as typed; the other calls keep their lines.
        assertEquals(
            "Modifier.align(Alignment.TopEnd).background(GLOW)\n    .size(180.dp)\n    .graphicsLayer { alpha = 1f }",
            CodeLines.shaped("Modifier.align(Alignment.TopEnd).background(GLOW).size(180.dp).graphicsLayer { alpha = 1f }", glow),
        )
        assertEquals("modifier.size(4.dp)\n    .padding(2.dp)", CodeLines.shaped("modifier.size(4.dp).padding(2.dp)", "Modifier.size(8.dp)\n    .alpha(0.5f)"))
        // No chain, or nothing to keep: as typed.
        assertEquals("Modifier", CodeLines.shaped("Modifier", glow))
        assertEquals("if (wide) Modifier.width(4.dp) else Modifier", CodeLines.shaped("if (wide) Modifier.width(4.dp) else Modifier", glow))
        assertEquals("Modifier.size(4.dp).padding(2.dp)", CodeLines.shaped("Modifier.size(4.dp).padding(2.dp)", "Modifier.size(8.dp).alpha(0.5f)"))
        assertEquals("Modifier.size(4.dp).padding(2.dp)", CodeLines.shaped("Modifier.size(4.dp).padding(2.dp)", "if (wide)\n    Modifier\nelse Modifier.size(1.dp)"))
        assertEquals("Modifier.size(", CodeLines.shaped("Modifier.size(", glow), "code that does not read")
    }
}
