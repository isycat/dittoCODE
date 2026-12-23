package ditto.ide.csv

import ditto.ide.code.CodeEditor
import ditto.ide.code.FindQuery
import ditto.ide.code.TableSort
import ditto.ide.code.TextBuffer
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Typed compound filters, value lists, and the view's sort and filters applied to the file (IDE-165). */
class TableFiltersTest {
    private fun matches(typed: String, vararg values: String): List<String> {
        val filter = assertNotNull(CellFilter.of(typed), typed)
        return values.filter(filter::matches)
    }

    @Test
    fun typedFiltersReadAsExcelsCustomFiltersAndMore() {
        val cities = arrayOf("Oslo", "Osaka", "Bergen", "Lisbon", "")
        assertEquals(listOf("Oslo", "Osaka"), matches("os", *cities))
        assertEquals(listOf("Bergen", "Lisbon", ""), matches("!os", *cities))
        assertEquals(listOf("Oslo", "Osaka"), matches("^os", *cities))
        assertEquals(listOf("Bergen"), matches("en$", *cities))
        assertEquals(listOf("Oslo"), matches("^oslo$", *cities))
        assertEquals(listOf("Osaka"), matches("o*a", "Oslo", "Osaka"))
        assertEquals(listOf("Osaka"), matches("o?a*", *cities))
        assertEquals(listOf(""), matches("=", *cities))
        assertEquals(listOf("Oslo", "Osaka", "Bergen", "Lisbon"), matches("!=", *cities))
        assertEquals(listOf("Bergen", "Lisbon"), matches("/^[bl]/", *cities))
        assertEquals(listOf("Oslo", "Bergen"), matches("^osl | gen$", *cities))
        assertEquals(listOf("Osaka"), matches("os & !lo", *cities))
        // & binds before |: (os and ka) or lisbon.
        assertEquals(listOf("Osaka", "Lisbon"), matches("os & ka | =lisbon", *cities))
        // Quotes keep & and | as text.
        assertEquals(listOf("R&D"), matches("\"r&d\"", "R&D", "R", "D"))
        assertEquals(listOf("a|b"), matches("=\"a|b\"", "a|b", "a"))
        // A regular expression's | is its own.
        assertEquals(listOf("cat", "dog"), matches("/^(cat|dog)$/", "cat", "dog", "cow"))
    }

    @Test
    fun comparesAndRangesReadNumbersAsNumbers() {
        val numbers = arrayOf("5", "10", "15", "20", "abc")
        assertEquals(listOf("10", "15"), matches(">5 & <20", *numbers))
        assertEquals(listOf("10", "15", "20"), matches("10..20", *numbers))
        assertEquals(listOf("5", "20"), matches("<=5 | >=20", *numbers))
        assertEquals(listOf("b", "c"), matches("b..c", "a", "b", "c", "d"))
        // Dots in text are not a range.
        assertEquals(listOf("e.g."), matches("e.g.", "e.g.", "eg"))
    }

    @Test
    fun aFilterThatDoesNotReadSaysWhyAndFiltersNothing() {
        assertNotNull(CellFilter.read("/(/").error)
        assertNull(CellFilter.of("/(/"))
        assertNotNull(CellFilter.read("\"open").error)
        assertNotNull(CellFilter.read("a & ").error)
        assertNotNull(CellFilter.read(">").error)
        assertNull(CellFilter.read("a & b").error)
        assertNull(CellFilter.read("  ").filter)
    }

    private fun records(text: String) = RecordIndex(TextBuffer(text), DelimitedFormat.CSV)

    @Test
    fun valueListsFilterAndCountInTheRowsTheOtherColumnsShow() {
        val index = records("city,kind\nOslo,a\nOsaka,b\nOslo,b\nBergen,a\n,a\n")
        fun shown(values: Map<Int, ValueFilter>, typed: Map<Int, String> = emptyMap()) =
            TableRows.compute(index.snapshot(), 1, typed, FindQuery(""), false, emptyList(), values)!!.order.toList()
        assertEquals(listOf(1, 3), shown(mapOf(0 to ValueFilter.only("Oslo"))))
        assertEquals(listOf(2, 4, 5), shown(mapOf(0 to ValueFilter.not("Oslo"))))
        assertEquals(listOf(3), shown(mapOf(0 to ValueFilter.only("Oslo")), mapOf(1 to "=b")))
        // Counted over the rows the other columns show, its own filter left out; numbers in order, the empty value last.
        val counts = TableRows.distinct(index.snapshot(), 1, 0, mapOf(1 to "=a"), mapOf(0 to ValueFilter.only("Oslo")))!!
        assertEquals(listOf("Bergen", "Oslo", ""), counts.values.toList())
        assertEquals(listOf(1, 1, 1), counts.counts.toList())
        val all = TableRows.distinct(index.snapshot(), 1, 0, emptyMap(), emptyMap())!!
        assertEquals(listOf("Bergen", "Osaka", "Oslo", ""), all.values.toList())
        assertEquals(listOf(1, 1, 2, 1), all.counts.toList())
        val numbers = TableRows.distinct(records("n\n10\n9\n10\n").snapshot(), 1, 0, emptyMap(), emptyMap())!!
        assertEquals(listOf("9", "10"), numbers.values.toList())
        // Ticking and unticking as Excel's list does.
        var filter = ValueFilter.ALL.with("Oslo", shown = false)
        assertFalse(filter.matches("Oslo"))
        filter = filter.with("Oslo", shown = true)
        assertTrue(filter.all)
        filter = ValueFilter.ALL.withAll(listOf("Oslo", "Osaka", "Bergen", ""), shown = false).with("Osaka", shown = true)
        assertTrue(filter.matches("Osaka") && !filter.matches("Oslo"))
    }

    private fun table(text: String) = TableState(CodeEditor(text, ditto.ide.code.Language.PLAIN), "t.csv")

    @Test
    fun theSortAppliedWritesEveryRecordInItsOrderAndUndoesWithTheView() {
        val state = table("n,name\n3,c\n1,a\n2,b\n")
        state.sort = listOf(TableSort(0, descending = false))
        state.filters[1] = "!b"
        assertTrue(runBlocking { state.writeView(order = true, keep = false) })
        // Every record, the filtered one too.
        assertEquals("n,name\n1,a\n2,b\n3,c\n", state.editor.text)
        assertEquals(emptyList(), state.sort)
        assertEquals(mapOf(1 to "!b"), state.filters.toMap())
        state.editor.undo.undo()
        assertEquals("n,name\n3,c\n1,a\n2,b\n", state.editor.text)
        assertEquals(listOf(TableSort(0, descending = false)), state.sort)
        state.editor.undo.redo()
        assertEquals("n,name\n1,a\n2,b\n3,c\n", state.editor.text)
        assertEquals(emptyList(), state.sort)
    }

    @Test
    fun theFiltersAppliedDeleteTheRowsFilteredOutKeepingTheFilesOrder() {
        val state = table("n,name\n3,\"c\nc\"\n1,a\n2,b\n")
        state.sort = listOf(TableSort(0, descending = false))
        state.valueFilters[1] = ValueFilter.not("a")
        assertTrue(runBlocking { state.writeView(order = false, keep = true) })
        assertEquals("n,name\n3,\"c\nc\"\n2,b\n", state.editor.text)
        assertEquals(emptyMap(), state.valueFilters.toMap())
        assertEquals(listOf(TableSort(0, descending = false)), state.sort)
        state.editor.undo.undo()
        assertEquals("n,name\n3,\"c\nc\"\n1,a\n2,b\n", state.editor.text)
        assertEquals(mapOf(1 to ValueFilter.not("a")), state.valueFilters.toMap())
    }

    @Test
    fun bothAppliedWriteTheFileAsTheTableShowsIt() {
        val state = table("n\n3\n1\n2\n4")
        state.sort = listOf(TableSort(0, descending = true))
        state.filters[0] = "<4"
        assertTrue(runBlocking { state.writeView(order = true, keep = true) })
        assertEquals("n\n3\n2\n1", state.editor.text)
        // Already as the file is: nothing written, the view put back to show the file.
        state.sort = listOf(TableSort(0, descending = true))
        assertFalse(runBlocking { state.writeView(order = true, keep = false) })
        assertEquals(emptyList(), state.sort)
        // A last record whose quote is left open stays last.
        val open = table("n\n2\n\"1\n3")
        open.sort = listOf(TableSort(0, descending = false))
        runBlocking { open.writeView(order = true, keep = false) }
        assertEquals("n\n2\n\"1\n3", open.editor.text)
    }

    @Test
    fun aValueLongerThanItsColumnPastTheSampleWidensTheColumnAsItShows() {
        val text = "id\n" + (1..300).joinToString("\n") { if (it == 300) "123456789012" else "$it" }
        val state = table(text)
        val before = state.fittedChars(0)
        assertTrue(before < 12)
        state.seen(290, 299)
        assertEquals(12, state.fittedChars(0))
    }
}
