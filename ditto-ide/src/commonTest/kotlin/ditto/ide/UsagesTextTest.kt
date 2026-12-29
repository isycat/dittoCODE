package ditto.ide

import toolkit.text.English
import toolkit.text.Languages
import toolkit.text.Pseudo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class UsagesTextTest {
    @Test
    fun usageCountLabelsGoThroughSharedStrings() {
        val before = Languages.current
        try {
            Languages.current = English
            assertEquals("no usages", usagesText(0))
            assertEquals("1 usage", usagesText(1))
            assertEquals("4 usages", usagesText(4))

            Languages.current = Pseudo
            assertNotEquals("no usages", usagesText(0))
            assertNotEquals("1 usage", usagesText(1))
            assertNotEquals("4 usages", usagesText(4))
        } finally {
            Languages.current = before
        }
    }
}
