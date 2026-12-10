package ditto.ide.textmate

import kotlin.test.Test
import kotlin.test.assertNull

class NativeOnigurumaTest {
    // Oniguruma's own error for it, as VS Code's scanner reports one: the grammar's other expressions still work.
    @Test
    fun anUnreadableExpressionIsNull() = assertNull(Oniguruma.compile("(unclosed"))
}
