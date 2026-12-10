package ditto.ide.code.rust

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Snippets as rust-analyzer writes them, read as text and the caret's place. */
class SnippetTest {
    @Test
    fun theFinalStopIsTheCaret() {
        assertEquals(Triple("add_one()", 8, 8), RustAnalyzer.snippet("add_one($0)"))
        assertEquals(Triple("len()", 5, 5), RustAnalyzer.snippet("len()$0"))
    }

    @Test
    fun theFirstStopComesBeforeTheFinalOneWithItsTextSelected() {
        assertEquals(Triple("if x {\n    \n}", 3, 4), RustAnalyzer.snippet("if \${1:x} {\n    $0\n}"))
        assertEquals(Triple("Ok(ba)", 4, 5), RustAnalyzer.snippet("Ok(\${2:b}\${1|a,c|})"))
    }

    @Test
    fun escapesAreKept() {
        assertEquals(Triple("a\$b}", 4, 4), RustAnalyzer.snippet("a\\\$b\\}"))
    }

    @Test
    fun plainTextHasTheCaretAtItsEnd() {
        assertEquals(Triple("value", 5, 5), RustAnalyzer.snippet("value"))
    }
}
