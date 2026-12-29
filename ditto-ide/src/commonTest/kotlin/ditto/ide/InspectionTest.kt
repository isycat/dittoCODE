package ditto.ide

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InspectionTest {
    @Test
    fun aServersMarkdownIsReadIntoItsParts() {
        assertEquals(
            Inspection(declaration = "fn area(width: u32) -> u32", place = "game::shapes", documentation = "Its area.\n\nIn pixels."),
            Inspection.ofMarkdown("\n```rust\ngame::shapes\n```\n\n```rust\nfn area(width: u32) -> u32\n```\n\n---\n\nIts area.\n\nIn pixels."),
        )
        assertEquals(Inspection(declaration = "func Area(w int) int", documentation = "Its area."), Inspection.ofMarkdown("```go\nfunc Area(w int) int\n```\n\nIts area."))
        assertEquals(Inspection(documentation = "echo: writes its arguments"), Inspection.ofMarkdown("echo: writes its arguments"))
        assertEquals(Inspection(declaration = "let x"), Inspection.ofMarkdown("```ts\nlet x"))
        assertNull(Inspection.ofMarkdown("\n---\n"))
    }
}
