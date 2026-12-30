package ditto.ide

import kotlin.test.Test
import kotlin.test.assertEquals

class KeyedStatusTextTest {
    @Test
    fun bracketedShortcutsBecomeKeysAndWhatTouchesThemStaysInTheirWord() {
        assertEquals(
            listOf(
                listOf(KeyedPart.Keys(listOf("Shift", "Tab")), KeyedPart.Words(",")),
                listOf(KeyedPart.Words("then")),
                listOf(KeyedPart.Keys(listOf("Esc"))),
            ),
            keyedWords("[Shift+Tab], then [Esc]"),
        )
    }
}
