package ditto.ide.table

import ditto.ide.code.CodeEditor
import ditto.ide.code.FindQuery
import ditto.ide.code.Language
import ditto.ide.code.Place
import ditto.ide.code.TextBuffer
import org.junit.jupiter.api.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Reading and writing delimiter-separated values, the records' index as the text is edited, and the rows a table shows. */
class TableModelTest {
    private fun index(text: String, format: DelimitedFormat = DelimitedFormat.CSV) = RecordIndex(TextBuffer(text), format)

    private fun RecordIndex.all(): List<List<String>> = (0 until size).map { values(it).toList() }

    @Test
    fun readsQuotedValuesWithSeparatorsQuotesAndLineBreaks() {
        val records = index("name,note\n\"Smith, J\",\"said \"\"hi\"\"\"\nb,\"two\nlines\"\n,\n")
        assertEquals(listOf(listOf("name", "note"), listOf("Smith, J", "said \"hi\""), listOf("b", "two\nlines"), listOf("", "")), records.all())
        assertEquals(2, records.firstLine(2))
        assertEquals(3, records.lastLine(2))
    }

    @Test
    fun aQuoteInsideAnUnquotedValueIsACharacter() {
        val records = index("a,5\" pipe,c\nd,e,f")
        assertEquals(listOf(listOf("a", "5\" pipe", "c"), listOf("d", "e", "f")), records.all())
    }

    @Test
    fun theClosingLineBreakAndAnEmptyFileHoldNoRecord() {
        assertEquals(2, index("a\nb\n").size)
        assertEquals(2, index("a\nb").size)
        assertEquals(0, index("").size)
    }

    @Test
    fun fieldSpansGiveWhereEachValueLies() {
        val (values, spans) = index("x,\"y,z\",\n").spans(0)
        assertContentEquals(arrayOf("x", "y,z", ""), values)
        assertEquals(Place(0, 0), spans[0].start)
        assertEquals(Place(0, 1), spans[0].end)
        assertTrue(spans[1].quoted)
        assertEquals(Place(0, 2), spans[1].start)
        assertEquals(Place(0, 3), spans[1].valueStart)
        assertEquals(Place(0, 7), spans[1].end)
        assertEquals(Place(0, 8), spans[2].start)
        assertEquals(Place(0, 8), spans[2].end)
    }

    @Test
    fun encodingQuotesOnlyWhereItMust() {
        val csv = DelimitedFormat.CSV
        assertEquals("plain", csv.encode("plain"))
        assertEquals("\"a,b\"", csv.encode("a,b"))
        assertEquals("\"say \"\"x\"\"\"", csv.encode("say \"x\""))
        assertEquals("\"two\nlines\"", csv.encode("two\nlines"))
        assertEquals("\" padded\"", csv.encode(" padded"))
        assertEquals("\"kept\"", csv.encode("kept", quoted = true))
        assertEquals("a,b", DelimitedFormat.TSV.encode("a,b"))
    }

    @Test
    fun semicolonsAreFoundInCsv() {
        assertEquals(';', DelimitedFormat.of("x.csv", TextBuffer("a;b;c\n1,5;2;3"))!!.separator)
        assertEquals(',', DelimitedFormat.of("x.csv", TextBuffer("a,b;c\n1,2,3"))!!.separator)
        assertEquals('\t', DelimitedFormat.of("x.TSV", TextBuffer("a,b"))!!.separator)
    }

    /** Every edit leaves the index as reading the whole text again makes it. */
    @Test
    fun theIndexFollowsEditsAsAFullReadWould() {
        val buffer = TextBuffer("a,b\n\"c\nd\",e\nf,g\nh,i\n")
        val records = RecordIndex(buffer, DelimitedFormat.CSV)
        val edits = listOf(
            Triple(Place(2, 0), Place(2, 0), "\""), // opens a quote: the rest runs on as one value
            Triple(Place(2, 0), Place(2, 1), ""), // and shuts it again
            Triple(Place(0, 3), Place(0, 3), "\nnew,row"), // a record added
            Triple(Place(1, 0), Place(3, 0), ""), // records taken
            Triple(Place(0, 0), Place(0, 0), "x,\"y\nz\",w\n"),
            Triple(Place(1, 2), Place(1, 3), ""), // a quoted value's closing quote taken
        )
        for ((from, to, text) in edits) {
            buffer.replace(from, to, text)
            val fresh = RecordIndex(TextBuffer(buffer.text), DelimitedFormat.CSV)
            assertEquals(fresh.all(), records.all(), "after inserting \"$text\" at $from:\n${buffer.text}")
            assertEquals((0 until fresh.size).map { fresh.firstLine(it) }, (0 until records.size).map { records.firstLine(it) })
        }
    }

    @Test
    fun sortsNumbersAsNumbersAndTextNaturallyEmptiesLast() {
        val records = index("n,t\n10,row 10\n9,Row 9\n,\n100,row 1\n")
        fun sorted(column: Int, descending: Boolean) =
            TableRows.compute(records.snapshot(), 1, emptyMap(), FindQuery(""), false, TableSort(column, descending))!!.order.toList()
        assertEquals(listOf(2, 1, 4, 3), sorted(0, false))
        assertEquals(listOf(4, 1, 2, 3), sorted(0, true))
        assertEquals(listOf(4, 2, 1, 3), sorted(1, false))
    }

    @Test
    fun sortingIsStableAcrossChunks() {
        // More records than one core reads at once, so the chunks' results are put back in order before sorting.
        val text = buildString { append("k\n"); for (i in 0 until 50_000) append(i % 3).append('\n') }
        val records = index(text)
        val order = TableRows.compute(records.snapshot(), 1, emptyMap(), FindQuery(""), false, TableSort(0, descending = false))!!.order
        assertEquals((1..50_000).sortedBy { (it - 1) % 3 }, order.toList())
    }

    @Test
    fun filtersCompareNumbersAndMatchText() {
        val records = index("city,people\nOslo,700000\nBergen,290000\nOsaka,2700000\n")
        fun shown(filters: Map<Int, String>) = TableRows.compute(records.snapshot(), 1, filters, FindQuery(""), false, null)!!.order.toList()
        assertEquals(listOf(1, 3), shown(mapOf(0 to "os")))
        assertEquals(listOf(1, 3), shown(mapOf(1 to ">=700000")))
        assertEquals(listOf(2), shown(mapOf(1 to "<700000")))
        assertEquals(listOf(3), shown(mapOf(0 to "os", 1 to ">1e6")))
        assertEquals(listOf(2, 3), shown(mapOf(0 to "!=oslo")))
    }

    @Test
    fun findMarksCellsAndCanShowOnlyTheirRows() {
        val records = index("a,b\nred,blue\ngreen,red\nnone,here\n")
        val found = TableRows.compute(records.snapshot(), 1, emptyMap(), FindQuery("red", words = true), false, null)!!
        assertTrue(found.matches(1, 0))
        assertTrue(found.matches(2, 1))
        assertFalse(found.matches(2, 0))
        assertEquals(listOf(1, 2, 3), found.order.toList())
        val only = TableRows.compute(records.snapshot(), 1, emptyMap(), FindQuery("red"), true, null)!!
        assertEquals(listOf(1, 2), only.order.toList())
        assertEquals("Unclosed group", TableRows.compute(records.snapshot(), 1, emptyMap(), FindQuery("(", regex = true), false, null)!!.error)
    }

    private fun table(text: String, name: String = "t.csv") = TableState(CodeEditor(text, Language.PLAIN), name)

    @Test
    fun aCellEditWritesTheSourceWithItsQuotingAsOneUndoStep() {
        val state = table("id,name\n1,\"Ann\"\n2,Bo\n")
        assertTrue(state.header)
        assertEquals(2, state.rowCount)
        state.setValues(mapOf(Cell(0, 1) to "Ann, Jr"), "Edit cell")
        assertEquals("id,name\n1,\"Ann, Jr\"\n2,Bo\n", state.editor.text)
        state.setValues(mapOf(Cell(1, 1) to "Bob \"B\""), "Edit cell")
        assertEquals("id,name\n1,\"Ann, Jr\"\n2,\"Bob \"\"B\"\"\"\n", state.editor.text)
        state.editor.undo.undo()
        assertEquals("id,name\n1,\"Ann, Jr\"\n2,Bo\n", state.editor.text)
    }

    @Test
    fun aValueBeyondARecordsEndAddsTheFieldsItLacks() {
        val state = table("a,b,c\n1\n")
        state.setValues(mapOf(Cell(0, 2) to "z"), "Edit cell")
        assertEquals("a,b,c\n1,,z\n", state.editor.text)
    }

    @Test
    fun copyGivesTabsAndPasteWritesABlock() {
        val state = table("a,b\n1,2\n3,4\n")
        state.select(Cell(0, 0))
        state.select(Cell(1, 1), extend = true)
        assertEquals("1\t2\n3\t4", state.copied())
        state.select(Cell(0, 1))
        state.paste("x\ny")
        assertEquals("a,b\n1,x\n3,y\n", state.editor.text)
        state.select(Cell(0, 0))
        state.select(Cell(1, 0), extend = true)
        state.clear()
        assertEquals("a,b\n,x\n,y\n", state.editor.text)
    }

    @Test
    fun theCaretKeepsItsCellAcrossTheToggle() {
        val state = table("a,b\n1,\"two\"\n3,4\n")
        state.select(Cell(0, 1))
        state.placeCaret()
        assertEquals(Place(1, 3), state.editor.primary.caret)
        state.editor.selectOne(Place(2, 2))
        state.followCaret()
        assertEquals(Cell(1, 1), state.caret)
    }

    @Test
    fun rowsAreAddedAndDeletedAsOneUndoStepEach() {
        val state = table("a,b\n1,2\n3,4\n5,6\n")
        state.select(Cell(0, 1))
        state.addRow()
        assertEquals("a,b\n1,2\n,\n3,4\n5,6\n", state.editor.text)
        assertEquals(Cell(1, 1), state.caret)
        state.select(Cell(2, 0))
        state.select(Cell(3, 0), extend = true)
        state.deleteRows()
        assertEquals("a,b\n1,2\n,\n", state.editor.text)
        state.editor.undo.undo()
        assertEquals("a,b\n1,2\n,\n3,4\n5,6\n", state.editor.text)
        // The last row goes with the line break before it.
        val last = table("a\n1\n2")
        last.select(Cell(1, 0))
        last.deleteRows()
        assertEquals("a\n1", last.editor.text)
    }

    @Test
    fun pastePastTheLastRowAddsRows() {
        val state = table("a,b\n1,2\n")
        state.select(Cell(0, 1))
        state.paste("x\ny\nz")
        assertEquals("a,b\n1,x\n,y\n,z\n", state.editor.text)
    }

    @Test
    fun rowsAnEditAddsShowEvenWhereTheRowBeforeIsFilteredOut() {
        val state = table("n\n1\n2\n3\n")
        state.shown(TableRows.compute(state.index.snapshot(), 1, mapOf(0 to "!=1"), FindQuery(""), false, null))
        assertEquals(listOf(2, 3), state.rows!!.order.toList())
        // A record added after record 1, which the filter hides.
        state.editor.change(ditto.ide.code.EditKind.OTHER, listOf(CodeEditor.Replacement(Place(1, 1), Place(1, 1), "\n9")), listOf(ditto.ide.code.Selection(Place(2, 1))))
        assertEquals(listOf(3, 4, 2), state.rows!!.order.toList())
    }

    @Test
    fun closingFindPutsItsMatchesAwayAndOpeningGivesItsQueryBack() {
        val state = table("a\nred\n")
        state.showFind(true)
        state.find = FindQuery("red")
        state.onlyMatching = true
        state.showFind(false)
        assertEquals("", state.find.text)
        assertFalse(state.onlyMatching)
        state.showFind(true)
        assertEquals("red", state.find.text)
    }

    @Test
    fun theMatchCountFollowsTheOrderTheRowsShow() {
        val state = table("n,t\n2,x\n1,x\n")
        state.find = FindQuery("x")
        state.shown(TableRows.compute(state.index.snapshot(), 1, emptyMap(), state.find, false, TableSort(0, descending = false)))
        state.select(Cell(0, 1))
        assertEquals(2 to 1, state.matchPosition())
        state.select(Cell(1, 1))
        assertEquals(2 to 2, state.matchPosition())
    }

    @Test
    fun aHeaderIsGuessedOnlyOverValuesUnlikeIt() {
        assertTrue(table("name,age\nAnn,3\n").header)
        assertFalse(table("1,2\n3,4\n").header)
        assertFalse(table("red,blue\nred,green\n").header)
        assertEquals("B", table("1,2\n3,4\n").columnName(1))
        assertEquals("AA", TableState.letters(26))
    }
}
