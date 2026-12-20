package ditto.ide.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TitleBarPreferencesTest {
    @AfterTest
    fun reset() {
        IdeTitleBar.load(null)
    }

    @Test
    fun defaultsToProjectPipeDittoCodeWithCanonicalLavenderCode() {
        IdeTitleBar.load(null)
        assertTrue(IdeTitleBar.showProductName)
        assertEquals(0xBCB1F1, DittoCodeBrand.ACCENT)
        val separator = Color(0xFF777777)
        val accent = Color(0xFF000000 or DittoCodeBrand.ACCENT.toLong())
        val text = IdeTitleBar.titleBarText("witchy-showcase", separatorColor = separator)
        assertEquals("witchy-showcase | dittoCODE", text.text)
        val dittoStart = text.text.indexOf("ditto")
        val dittoSpan = text.spanStyles.first { it.start == dittoStart && it.end == dittoStart + 5 }
        assertEquals(FontWeight.Bold, dittoSpan.item.fontWeight)
        val codeStart = text.text.indexOf("CODE")
        val codeSpan = text.spanStyles.first { it.start == codeStart && it.end == codeStart + 4 }
        assertEquals(accent, codeSpan.item.color)
        assertEquals(FontWeight.Bold, codeSpan.item.fontWeight)
    }

    @Test
    fun disablingSettingShowsProjectNameAlone() {
        IdeTitleBar.load(null)
        IdeTitleBar.chooseShowProductName(false)
        assertFalse(IdeTitleBar.showProductName)
        val text = IdeTitleBar.titleBarText("witchy-showcase", separatorColor = Color.Gray)
        assertEquals("witchy-showcase", text.text)
        assertTrue(text.spanStyles.isEmpty())
    }

    @Test
    fun startPageShowsDittoCodeWithCanonicalLavenderCode() {
        val accent = Color(0xFF000000 or DittoCodeBrand.ACCENT.toLong())
        val text = IdeTitleBar.titleBarText(null, showProduct = false, separatorColor = Color.Gray)
        assertEquals("dittoCODE", text.text)
        val dittoSpan = text.spanStyles.first { it.start == 0 && it.end == 5 }
        assertEquals(FontWeight.Bold, dittoSpan.item.fontWeight)
        val codeSpan = text.spanStyles.first { it.start == 5 && it.end == 9 }
        assertEquals(accent, codeSpan.item.color)
        assertEquals(FontWeight.Bold, codeSpan.item.fontWeight)
    }
}
