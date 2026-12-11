package ditto.ide.yaml

import ditto.ide.yaml.format.formatYaml
import ditto.ide.yaml.format.stringWidth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** YAML's string widths and deep nesting on Kotlin/Native's own Regex and stack, which the JVM's tests check there. */
class YamlNativeTest {
    @Test
    fun widthsCountEmojiAndWideCharacters() {
        assertEquals(4, stringWidth("a😀b"))
        assertEquals(1, stringWidth("©"))
        assertEquals(4, stringWidth("日本"))
        assertEquals(2, stringWidth("🇯🇵"))
        assertEquals(2, stringWidth("1️⃣"))
    }

    @Test
    fun nestingDeeperThanTheStackHoldsIsAProblemNotACrash() {
        val deep = "[".repeat(DEEP) + "]".repeat(DEEP)
        assertEquals(listOf("Maximum call stack size exceeded"), YamlChecks.problems(deep).map { it.message }.distinct())
        assertFailsWith<Exception> { formatYaml(deep, 2) }
        assertEquals("[[[1]]]\n", formatYaml("[[[ 1 ]]]", 2))
    }

    private companion object {
        const val DEEP = 100_000
    }
}
