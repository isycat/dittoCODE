package ditto.ide.code.kotlin

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The size an element's modifier gives it, changed as the interface editor's handles drag it: what is written, and that the rest of the chain stays as written. */
class ModifierSizesTest {
    private fun sized(modifier: String?, width: Int?, height: Int?, widthNow: Float = 100f, heightNow: Float = 40f, holder: String? = null) =
        ModifierSizes.sized(modifier, width, height, widthNow, heightNow, holder)

    private val layout = "androidx.compose.foundation.layout."
    private val dp = "androidx.compose.ui.unit.dp"

    @Test
    fun anElementGivenNoModifierIsGivenOneThatSizesIt() {
        val wide = sized(null, 120, null)
        assertEquals("Modifier.width(120.dp)", wide.code)
        assertEquals(listOf(layout + "width", "androidx.compose.ui.Modifier", dp), wide.imports)
        assertEquals("Modifier.height(64.dp)", sized(null, null, 64).code)
        assertEquals("Modifier.size(120.dp, 64.dp)", sized(null, 120, 64).code)
        assertEquals("Modifier.size(64.dp)", sized(null, 64, 64).code, "one number where both are the same")
    }

    @Test
    fun aChainThatGivesNoSizeIsGivenOneFirstWhereItDecidesTheBox() {
        val padded = sized("Modifier.padding(8.dp).background(Color.Red)", 120, null)
        assertEquals("Modifier.width(120.dp).padding(8.dp).background(Color.Red)", padded.code)
        assertEquals(listOf(layout + "width", dp), padded.imports)
        // On what the chain is called on, whatever that is: a parameter handed on, or one read of something.
        assertEquals("modifier.size(120.dp, 64.dp)", sized("modifier", 120, 64).code)
        assertEquals("theme.card.height(64.dp).padding(4.dp)", sized("theme.card.padding(4.dp)", null, 64).code)
        // A chain written over several lines keeps its lines.
        assertEquals(
            "Modifier.width(120.dp).align(Alignment.TopEnd)\n    .graphicsLayer { alpha = 0.5f }",
            sized("Modifier.align(Alignment.TopEnd)\n    .graphicsLayer { alpha = 0.5f }", 120, null).code,
        )
    }

    @Test
    fun aSizeWrittenOutIsChangedWhereItStandsByAsMuchAsTheElementChanges() {
        // The element is 100 wide with its padding; made 120, the 84 the chain writes becomes 104.
        assertEquals("Modifier.padding(8.dp).width(104.dp)", sized("Modifier.padding(8.dp).width(84.dp)", 120, null).code)
        assertEquals("Modifier.height(64.dp).alpha(0.5f)", sized("Modifier.height(40.dp).alpha(0.5f)", null, 64).code)
        // One number for both stays one where both come to the same, and else each is written.
        assertEquals("Modifier.align(Alignment.TopEnd).size(200.dp)", sized("Modifier.align(Alignment.TopEnd).size(180.dp)", 200, 200, 180f, 180f).code)
        assertEquals("Modifier.size(200.dp, 180.dp)", sized("Modifier.size(180.dp)", 200, null, 180f, 180f).code)
        assertEquals("Modifier.size(180.dp, 90.dp)", sized("Modifier.size(180.dp)", null, 90, 180f, 180f).code)
        // Two numbers, by place or by name; the one not dragged stays as written.
        assertEquals("Modifier.size(120.dp, HEIGHT)", sized("Modifier.size(100.dp, HEIGHT)", 120, null).code)
        assertEquals("Modifier.size(height = 64.dp, width = 100.dp)", sized("Modifier.size(height = 40.dp, width = 100.dp)", null, 64).code)
        assertEquals("Modifier.requiredSize(120.dp, 64.dp)", sized("Modifier.requiredSize(100.dp, 40.dp)", 120, 64).code)
        // A width and a height written apart: each changed, and the one the chain lacks written first.
        assertEquals("Modifier.width(120.dp).height(64.dp)", sized("Modifier.width(100.dp).height(40.dp)", 120, 64).code)
        assertEquals("Modifier.height(64.dp).width(120.dp)", sized("Modifier.width(100.dp)", 120, 64).code)
        // The first that gives the size decides it: a later one is left alone.
        assertEquals("Modifier.width(120.dp).size(50.dp)", sized("Modifier.width(100.dp).size(50.dp)", 120, null).code)
        // A number written with a fraction keeps it, and none goes below nothing.
        assertEquals("Modifier.width(32.5.dp)", sized("Modifier.width(12.5.dp)", 120, null).code)
        assertEquals("Modifier.width(0.dp)", sized("Modifier.width(10.dp)", 1, null).code)
    }

    @Test
    fun anElementThatFillsWhatHoldsItIsGivenANumber() {
        val wide = sized("Modifier.fillMaxWidth().padding(8.dp)", 120, null)
        assertEquals("Modifier.width(120.dp).padding(8.dp)", wide.code)
        assertEquals(listOf(layout + "width", dp), wide.imports)
        assertEquals("Modifier.height(64.dp)", sized("Modifier.fillMaxHeight(0.5f)", null, 64).code)
        // Filling both ways: the way not dragged still fills, as much as it did.
        val both = sized("Modifier.fillMaxSize(0.5f)", 120, null)
        assertEquals("Modifier.width(120.dp).fillMaxHeight(0.5f)", both.code)
        assertEquals(listOf(layout + "width", layout + "fillMaxHeight", dp), both.imports)
        assertEquals("Modifier.fillMaxWidth().height(64.dp).padding(32.dp)", sized("Modifier.fillMaxSize().padding(32.dp)", null, 64).code)
        assertEquals("Modifier.size(120.dp, 64.dp)", sized("Modifier.fillMaxSize()", 120, 64).code)
        // Dragged the way it does not fill, it keeps filling the other.
        assertEquals("Modifier.height(64.dp).fillMaxWidth()", sized("Modifier.fillMaxWidth()", null, 64).code)
    }

    @Test
    fun aSizeWorkedOutInCodeIsLeftToTheCode() {
        val named = sized("Modifier.size(SIZE)", 120, null)
        assertNull(named.code)
        assertEquals("Its width is worked out in code (`SIZE`): change it there", named.why)
        assertEquals("Its height is worked out in code (`40.dp * scale`): change it there", sized("Modifier.height(40.dp * scale)", null, 64).why)
        // The way that is a number is still dragged.
        assertEquals("Modifier.size(120.dp, HEIGHT)", sized("Modifier.size(100.dp, HEIGHT)", 120, null).code)
        // A modifier that is no chain: one or another, or two joined.
        assertEquals("Its modifier is worked out in code: size it there", sized("if (wide) Modifier.width(200.dp) else Modifier", 120, null).why)
        assertEquals("Its modifier is worked out in code: size it there", sized("modifier then Modifier.padding(4.dp)", 120, null).why)
    }

    @Test
    fun aWeightAlongWhatHoldsItIsItsSizeThatWay() {
        val shared = sized("Modifier.weight(1f).padding(4.dp)", 120, null, holder = "Row")
        assertNull(shared.code)
        assertEquals("Its width is its share of the row (`weight(1f)`): change that in its fields", shared.why)
        assertEquals("Its height is its share of the column (`weight(2f)`): change that in its fields", sized("Modifier.weight(2f)", null, 64, holder = "Column").why)
        // Across it, it is sized as anything is.
        assertEquals("Modifier.height(64.dp).weight(1f).padding(4.dp)", sized("Modifier.weight(1f).padding(4.dp)", null, 64, holder = "Row").code)
        assertEquals("Modifier.width(120.dp).weight(1f)", sized("Modifier.weight(1f)", 120, null, holder = "Column").code)
    }
}
