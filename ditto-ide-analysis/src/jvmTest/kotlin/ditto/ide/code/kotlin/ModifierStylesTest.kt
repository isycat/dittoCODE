package ditto.ide.code.kotlin

import ditto.ide.code.kotlin.ModifierStyles.Property
import ditto.ide.code.kotlin.ModifierStyles.Sizing
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What an element's modifier says of its box and its look, as the inspector's fields show it, and each changed as briefly as the code allows. */
class ModifierStylesTest {
    private fun restyle(modifier: String?, property: Property, value: String?, holder: String? = null) = ModifierStyles.restyle(modifier, property, value, holder).code

    @Test
    fun sizesAreReadAsHuggingFixedOrFilling() {
        val style = ModifierStyles.style("Modifier.align(Alignment.TopEnd).size(180.dp, 120.dp)")!!
        assertEquals(Sizing.FIXED, style.width.sizing)
        assertEquals("180.dp", style.width.value)
        assertEquals("120.dp", style.height.value)
        assertEquals(setOf(1), style.links, "the align is the place's own field")
        val square = ModifierStyles.style("Modifier.size(64.dp)")!!
        assertEquals("64.dp", square.width.value)
        assertEquals("64.dp", square.height.value)
        val filled = ModifierStyles.style("Modifier.fillMaxWidth().padding(8.dp)")!!
        assertEquals(Sizing.FILL, filled.width.sizing)
        assertEquals(Sizing.HUG, filled.height.sizing)
        assertEquals(listOf("8.dp", "8.dp", "8.dp", "8.dp"), filled.padding)
        assertEquals(Sizing.FILL, ModifierStyles.style("Modifier.weight(1f)", "Row")!!.width.sizing)
        assertEquals(Sizing.HUG, ModifierStyles.style("Modifier.weight(1f)", "Row")!!.height.sizing)
        assertEquals(Sizing.HUG, ModifierStyles.style(null)!!.width.sizing)
        assertNull(ModifierStyles.style("if (big) Modifier.size(8.dp) else Modifier"), "a modifier code chooses is edited as code")
    }

    @Test
    fun aSizeIsChangedWhereItIsWrittenAndTheOtherWayKept() {
        assertEquals("Modifier.align(Alignment.TopEnd).size(200.dp, 180.dp)", restyle("Modifier.align(Alignment.TopEnd).size(180.dp, 180.dp)", Property.WIDTH, "200.dp"))
        assertEquals("Modifier.size(180.dp)", restyle("Modifier.size(180.dp, 120.dp)", Property.HEIGHT, "180.dp"), "one number where both are the same")
        assertEquals("Modifier.fillMaxWidth().height(120.dp)", restyle("Modifier.size(180.dp, 120.dp)", Property.WIDTH, ModifierStyles.FILL))
        assertEquals("Modifier.height(120.dp)", restyle("Modifier.size(180.dp, 120.dp)", Property.WIDTH, ModifierStyles.HUG))
        assertEquals("Modifier.fillMaxHeight()", restyle("Modifier.fillMaxSize()", Property.WIDTH, ModifierStyles.HUG))
        assertEquals("Modifier.width(96.dp).fillMaxHeight()", restyle("Modifier.fillMaxSize()", Property.WIDTH, "96.dp"))
        assertEquals("Modifier.padding(8.dp)", restyle("Modifier.width(96.dp).padding(8.dp)", Property.WIDTH, ModifierStyles.HUG))
        assertEquals("Modifier.weight(1f)", restyle("Modifier", Property.WIDTH, ModifierStyles.FILL, "Row"), "along a row, filling is a weight")
        assertEquals("Modifier.fillMaxHeight()", restyle("Modifier", Property.HEIGHT, ModifierStyles.FILL, "Row"))
        assertEquals("Modifier.weight(2f)", restyle("Modifier.weight(2f)", Property.WIDTH, ModifierStyles.FILL, "Row"), "a fill stays as it is")
    }

    @Test
    fun aCallAddedGoesWhereComposesOrderGivesItItsMeaning() {
        assertEquals("Modifier.width(120.dp).padding(8.dp)", restyle("Modifier.padding(8.dp)", Property.WIDTH, "120.dp"))
        assertEquals("Modifier.size(64.dp).background(Color.Red).padding(start = 4.dp)", restyle("Modifier.size(64.dp).background(Color.Red)", Property.PADDING_START, "4.dp"))
        assertEquals("Modifier.size(64.dp).background(Color.Red).padding(8.dp)", restyle("Modifier.size(64.dp).padding(8.dp)", Property.FILL, "Color.Red"), "a fill goes outside the padding")
        assertEquals(
            "Modifier\n    .size(64.dp)\n    .background(Color.Red)\n    .padding(8.dp)",
            restyle("Modifier\n    .size(64.dp)\n    .padding(8.dp)", Property.FILL, "Color.Red"), "a chain over several lines keeps them",
        )
        assertEquals("Modifier.offset(x = 4.dp).size(8.dp)", restyle("Modifier.size(8.dp)", Property.OFFSET_X, "4.dp"))
        assertEquals("Modifier.size(8.dp).alpha(0.5f).background(Color.Red)", restyle("Modifier.size(8.dp).background(Color.Red)", Property.ALPHA, "0.5f"))
        assertEquals("Modifier.clickable { }.padding(top = 8.dp)", restyle("Modifier.clickable { }", Property.PADDING_TOP, "8.dp"), "after a call of no place in the order")
    }

    @Test
    fun paddingIsWrittenAsBrieflyAsComposeWritesIt() {
        assertEquals("Modifier.padding(horizontal = 8.dp, vertical = 4.dp)", restyle("Modifier.padding(horizontal = 8.dp, vertical = 8.dp)", Property.PADDING_TOP, "4.dp").let {
            restyle(it, Property.PADDING_BOTTOM, "4.dp")
        })
        assertEquals("Modifier.padding(8.dp)", restyle("Modifier.padding(8.dp, 4.dp)", Property.PADDING_TOP, "8.dp").let { restyle(it, Property.PADDING_BOTTOM, "8.dp") })
        assertEquals("Modifier.padding(start = 8.dp, top = 2.dp, end = 8.dp, bottom = 4.dp)", restyle("Modifier.padding(horizontal = 8.dp, vertical = 4.dp)", Property.PADDING_TOP, "2.dp"))
        assertEquals("Modifier", restyle("Modifier.padding(8.dp)", Property.PADDING_START, "0.dp").let { o -> listOf(Property.PADDING_TOP, Property.PADDING_END, Property.PADDING_BOTTOM).fold(o) { m, p -> restyle(m, p, "0.dp") } })
        val read = ModifierStyles.style("Modifier.padding(8.dp, 4.dp)")!!
        assertEquals(listOf("8.dp", "4.dp", "8.dp", "4.dp"), read.padding)
        assertEquals(listOf("1.dp", "2.dp", "3.dp", "0.dp"), ModifierStyles.style("Modifier.padding(1.dp, 2.dp, 3.dp)")!!.padding)
        assertNull(ModifierStyles.style("Modifier.padding(PaddingValues(4.dp))")!!.padding, "a padding of another kind is edited in its own fields")
    }

    @Test
    fun aBrushWrittenOutIsTheFillAndKeepsTheFieldsOfItsCall() {
        val gradient = "Brush.radialGradient(listOf(Color(1f, 0.7f, 0.25f), Color.Transparent))"
        val style = ModifierStyles.style("Modifier.size(180.dp).background($gradient)")!!
        assertEquals(gradient, style.fill)
        assertEquals(setOf(0), style.links, "its colours are fields under the call, as they are nowhere else")
        assertEquals(setOf(0, 1), ModifierStyles.style("Modifier.size(180.dp).background(Color.Red)")!!.links, "a colour the fill says whole")
    }

    @Test
    fun aPaddingBeforeTheFillIsAMarginAndNotThePadding() {
        val style = ModifierStyles.style("Modifier.padding(8.dp).background(Color.Red)")!!
        assertEquals(listOf("0.dp", "0.dp", "0.dp", "0.dp"), style.padding)
        assertEquals("Color.Red", style.fill)
        assertEquals(setOf(1), style.links, "the margin is shown as it is written")
        assertEquals("Modifier.padding(8.dp).background(Color.Red).padding(4.dp)", restyle("Modifier.padding(8.dp).background(Color.Red)", Property.PADDING_START, "4.dp").let { m ->
            listOf(Property.PADDING_TOP, Property.PADDING_END, Property.PADDING_BOTTOM).fold(m) { now, p -> restyle(now, p, "4.dp") }
        })
    }

    @Test
    fun cornersRoundTheFillTheBorderAndTheClipTogether() {
        val rounded = restyle("Modifier.size(64.dp).background(Color.Red).border(1.dp, Color.White)", Property.CORNERS, "8.dp")
        assertEquals("Modifier.size(64.dp).background(Color.Red, RoundedCornerShape(8.dp)).border(1.dp, Color.White, RoundedCornerShape(8.dp))", rounded)
        assertEquals("8.dp", ModifierStyles.style(rounded)!!.corners)
        assertEquals("Modifier.size(64.dp).background(Color.Red).border(1.dp, Color.White)", restyle(rounded, Property.CORNERS, "0.dp"), "square is no shape")
        assertEquals("Modifier.clip(RoundedCornerShape(12.dp))", restyle(null, Property.CORNERS, "12.dp"), "with nothing to round, what it holds is cut")
        assertEquals("Modifier.background(color = Color.Red, shape = RoundedCornerShape(4.dp))", restyle("Modifier.background(color = Color.Red)", Property.CORNERS, "4.dp"))
        val circle = ModifierStyles.style("Modifier.background(Color.Red, CircleShape)")!!
        assertNull(circle.corners)
        assertTrue(circle.links.isEmpty(), "a circle is seen in the fill's own fields")
        // A fill added to rounded corners is rounded with them.
        assertEquals("Modifier.clip(RoundedCornerShape(8.dp)).background(Color.Blue, RoundedCornerShape(8.dp))", restyle("Modifier.clip(RoundedCornerShape(8.dp))", Property.FILL, "Color.Blue"))
    }

    @Test
    fun aFillABorderAnAlphaAndAClipAreAddedChangedAndTakenAway() {
        assertEquals("Modifier.background(Color(0xFF3D5AFE))", restyle(null, Property.FILL, "Color(0xFF3D5AFE)"))
        assertEquals(listOf("androidx.compose.ui.Modifier", "androidx.compose.foundation.background", "androidx.compose.ui.graphics.Color"), ModifierStyles.restyle(null, Property.FILL, "Color.Red").imports)
        assertEquals("Modifier.background(Color.Blue, RectangleShape)", restyle("Modifier.background(Color.Red, RectangleShape)", Property.FILL, "Color.Blue"))
        assertEquals("Modifier.size(8.dp)", restyle("Modifier.size(8.dp).background(Color.Red)", Property.FILL, null))
        assertEquals("Modifier.border(2.dp, Color(0xFFFFFFFF))", restyle(null, Property.BORDER_WIDTH, "2.dp"))
        assertEquals("Modifier.border(1.dp, Color.Black)", restyle("Modifier.border(1.dp, Color.White)", Property.BORDER_COLOUR, "Color.Black"))
        assertEquals("Modifier", restyle("Modifier.border(1.dp, Color.White)", Property.BORDER_WIDTH, null))
        assertEquals("Modifier", restyle("Modifier.alpha(0.5f)", Property.ALPHA, "1f"), "wholly seen is no alpha")
        assertEquals("Modifier.alpha(0.25f)", restyle("Modifier.alpha(0.5f)", Property.ALPHA, "0.25f"))
        assertEquals("Modifier.clip(RectangleShape)", restyle(null, Property.CLIP, "true"))
        assertEquals("Modifier", restyle("Modifier.clipToBounds()", Property.CLIP, null))
        assertFalse(ModifierStyles.style("Modifier.size(8.dp)")!!.clipped)
        assertTrue(ModifierStyles.style("Modifier.clipToBounds()")!!.clipped)
        val border = ModifierStyles.style("Modifier.border(2.dp, Color.White)")!!
        assertEquals("2.dp", border.borderWidth)
        assertEquals("Color.White", border.borderColour)
    }

    @Test
    fun anOffsetIsWrittenByTheWaysItMoves() {
        assertEquals("Modifier.offset(4.dp, 8.dp)", restyle("Modifier.offset(x = 4.dp)", Property.OFFSET_Y, "8.dp"))
        assertEquals("Modifier.offset(y = 8.dp)", restyle("Modifier.offset(4.dp, 8.dp)", Property.OFFSET_X, "0.dp"))
        assertEquals("Modifier", restyle("Modifier.offset(y = 8.dp)", Property.OFFSET_Y, "0.dp"))
        assertEquals(listOf("0.dp", "8.dp"), ModifierStyles.style("Modifier.offset(y = 8.dp)")!!.offset)
        assertNull(ModifierStyles.restyle("Modifier.offset { IntOffset(4, 0) }", Property.OFFSET_X, "2.dp").code, "moved in code is changed in code")
    }

    @Test
    fun aSizeWorkedOutInCodeIsLeftToTheCode() {
        val written = ModifierStyles.restyle("Modifier.width(wide)", Property.WIDTH, ModifierStyles.FILL)
        assertEquals("Modifier.fillMaxWidth()", written.code, "a name is a size, which a fill takes the place of")
        assertEquals(Sizing.FIXED, ModifierStyles.style("Modifier.width(wide)")!!.width.sizing)
        assertEquals(Sizing.CODE, ModifierStyles.style("Modifier.width(wide, 4.dp)")!!.width.sizing, "a call these do not read")
        assertNull(ModifierStyles.restyle("Modifier.width(wide, 4.dp)", Property.WIDTH, "8.dp").code)
    }
}
