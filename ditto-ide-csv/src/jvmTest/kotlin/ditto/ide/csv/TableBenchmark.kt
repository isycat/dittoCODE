package ditto.ide.csv

import toolkit.files.filePath
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import ditto.ide.CodeDocuments
import ditto.ide.code.CodeEditor
import ditto.ide.code.FindQuery
import ditto.ide.code.Language
import ditto.ide.code.OffScreenScene
import ditto.ide.code.TableSort
import ditto.ide.code.Themes
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import toolkit.ui.EditorTheme

/**
 * Measures a 100 MB CSV (a million rows of twelve columns, some quoted) as the table opens it, off the screen at
 * 1920 × 1080: reading and decoding, the editor's lines, the records' index, the first frame, scrolling and jumping
 * to the end, sorting, filtering and finding off the UI thread, and a cell edit to its next frame. Runs only when asked:
 * `-Pditto.ide.bench=true`.
 */
class TableBenchmark {
    private fun ms(nanos: Long) = "%.1f ms".format(nanos / 1e6)

    private inline fun timed(block: () -> Unit): Long {
        val at = System.nanoTime()
        block()
        return System.nanoTime() - at
    }

    private fun quantiles(samples: List<Long>): String {
        val sorted = samples.sorted()
        fun at(q: Double) = sorted[((sorted.size - 1) * q).toInt()] / 1e6
        return "p50 %.2f ms, p90 %.2f ms, slowest %.2f ms".format(at(0.5), at(0.9), sorted.last() / 1e6)
    }

    @Test
    fun measureAHundredMegabytes() {
        Assumptions.assumeTrue(System.getProperty("ditto.ide.bench") == "true", "measures run when asked (-Pditto.ide.bench=true)")
        val file = kotlin.io.path.createTempFile("table", ".csv")
        try {
            val random = java.util.Random(7)
            val cities = listOf("Oslo", "Bergen", "Osaka", "São Paulo", "Lyon", "Kraków", "\"Washington, D.C.\"", "Perth")
            file.toFile().bufferedWriter().use { out ->
                out.write("id,city,people,lat,lon,code,when,score,flag,note,grade,amount\n")
                var row = 0
                var written = 0L
                while (written < 100L * 1024 * 1024) {
                    val line = "$row,${cities[row % cities.size]},${random.nextInt(9_000_000)},${"%.5f".format(random.nextDouble() * 180 - 90)},${"%.5f".format(random.nextDouble() * 360 - 180)}," +
                        "C${random.nextInt(100000)},2026-${1 + row % 12}-${1 + row % 28},${random.nextInt(1000) / 10.0},${row % 2 == 0},\"note $row, with a comma\",${'A' + row % 5},${random.nextInt(100000) / 100.0}\n"
                    out.write(line)
                    written += line.length
                    row++
                }
            }
            val report = StringBuilder("100 MB table (${java.nio.file.Files.size(file) shr 20} MB):\n")
            // The first view a process draws loads its classes and fonts: not what is measured.
            OffScreenScene(400, 300) { EditorTheme { TableView(TableState(CodeEditor("a,b\n1,2", Language.PLAIN), "w.csv"), Themes.DITTO_DARK) } }.use { it.render().close() }

            lateinit var text: String
            report.append("  read and decode (on the host's opening thread, off the interface's): ${ms(timed { text = CodeDocuments.decodeFile(file.filePath)!! })}\n")
            lateinit var editor: CodeEditor
            report.append("  the editor's lines (opening thread): ${ms(timed { editor = CodeEditor(text, Language.PLAIN) })}\n")
            lateinit var state: TableState
            report.append("  records' index, header and sample (opening thread): ${ms(timed { state = TableState(editor, file.fileName.toString()) })} (${state.index.size} records, ${state.columns} columns)\n")
            val focus = FocusRequester()
            var time = 16_666_667L
            val scene = OffScreenScene(1920, 1080, 1f) { EditorTheme { TableView(state, Themes.DITTO_DARK, Modifier, focusRequester = focus) } }
            try {
                report.append("  first frame: ${ms(timed { scene.render(time).close() })}\n")
                val scrolls = (0 until 120).map { i ->
                    timed {
                        when (i % 30) {
                            10 -> state.select(Cell(state.rowCount - 1, state.columns - 1))
                            11 -> state.select(Cell(0, 0))
                            else -> state.scrollY += 400f
                        }
                        time += 16_666_667L
                        scene.render(time).close()
                    }
                }
                report.append("  frames scrolling and jumping to the end: ${quantiles(scrolls)}\n")
                val snapshot = timed { state.index.snapshot() }
                report.append("  snapshot for the work off the UI thread (on it): ${ms(snapshot)}\n")
                val records = state.index.snapshot()
                fun rows(what: String, filters: Map<Int, String> = emptyMap(), find: FindQuery = FindQuery(""), only: Boolean = false, sort: List<TableSort> = emptyList(), values: Map<Int, ValueFilter> = emptyMap()) {
                    var made: TableRows? = null
                    // Once to warm the code up, as a second sort in a session runs; the second is measured.
                    TableRows.compute(records, 1, filters, find, only, sort, values)
                    val took = timed { made = TableRows.compute(records, 1, filters, find, only, sort, values) }
                    report.append("  $what: ${ms(took)} (${made!!.order.size} rows, ${made.matches.size} cells found)\n")
                }
                rows("sort by a number column", sort = listOf(TableSort(2, descending = false)))
                rows("sort by a text column", sort = listOf(TableSort(1, descending = true)))
                rows("filter a number column", filters = mapOf(2 to ">4500000"))
                rows("filter a text column", filters = mapOf(1 to "os"))
                rows("filter by a compound condition in two columns", filters = mapOf(2 to ">1000000 & <5000000 | =0", 1 to "^os | /kra/"))
                rows("filter by a value list", values = mapOf(1 to ValueFilter(setOf("Oslo", "Perth"), keep = true)))
                fun distinct(what: String, column: Int) {
                    TableRows.distinct(records, 1, column, emptyMap(), emptyMap())
                    var made: ColumnValues? = null
                    val took = timed { made = TableRows.distinct(records, 1, column, emptyMap(), emptyMap()) }
                    report.append("  $what: ${ms(took)} (${made!!.size} values)\n")
                }
                distinct("value list of a column of 8 values", 1)
                distinct("value list of a column of 100 k values", 5)
                rows("find in every cell", find = FindQuery("Kraków"))
                rows("find, only rows matching", find = FindQuery("note 99"), only = true)
                state.select(Cell(500_000, 1))
                time += 16_666_667L
                scene.render(time).close()
                val edits = (0 until 40).map { i ->
                    timed {
                        state.setValues(mapOf(Cell(500_000 + i, 1) to "Edited $i"), "Edit cell")
                        time += 16_666_667L
                        scene.render(time).close()
                    }
                }
                report.append("  cell edit to its frame: ${quantiles(edits)}\n")
                rows("sort by two columns", sort = listOf(TableSort(1, descending = false), TableSort(2, descending = true)))
                val spansTime = timed { java.util.stream.IntStream.range(0, records.size).parallel().forEach { records.spans(it) } }
                report.append("  every record's fields read, side by side: ${ms(spansTime)}\n")
                state.select(Cell(0, 1))
                report.append("  add a column to every record, to its frame: ${ms(timed { kotlinx.coroutines.runBlocking { state.addColumn() }; time += 16_666_667L; scene.render(time).close() })}\n")
                report.append("  undo it: ${ms(timed { editor.undo.undo(); time += 16_666_667L; scene.render(time).close() })}\n")
                report.append("  redo it (the part made on the UI thread): ${ms(timed { editor.undo.redo(); time += 16_666_667L; scene.render(time).close() })}\n")
                editor.undo.undo()
                state.select(Cell(0, 1))
                report.append("  delete a column from every record, to its frame: ${ms(timed { kotlinx.coroutines.runBlocking { state.deleteColumns() }; time += 16_666_667L; scene.render(time).close() })}\n")
                editor.undo.undo()
                state.find = FindQuery("note 9")
                state.replacement = "remark 9"
                state.shown(TableRows.compute(state.index.snapshot(), 1, emptyMap(), state.find, false, emptyList()))
                var replaced = 0
                report.append("  replace all: ${ms(timed { replaced = kotlinx.coroutines.runBlocking { state.replaceAll() }; time += 16_666_667L; scene.render(time).close() })} ($replaced cells)\n")
                editor.undo.undo()
                state.find = FindQuery("")
                state.shown(null)
                state.sort = listOf(TableSort(2, descending = false))
                report.append("  apply a sort by a number column to the file, to its frame: ${ms(timed { kotlinx.coroutines.runBlocking { state.writeView(order = true, keep = false) }; time += 16_666_667L; scene.render(time).close() })}\n")
                report.append("  undo it: ${ms(timed { editor.undo.undo(); time += 16_666_667L; scene.render(time).close() })}\n")
                state.sort = emptyList()
                state.filters[1] = "^os"
                report.append("  apply a filter to the file, to its frame: ${ms(timed { kotlinx.coroutines.runBlocking { state.writeView(order = false, keep = true) }; time += 16_666_667L; scene.render(time).close() })} (${state.index.size} records left)\n")
                editor.undo.undo()
                report.append("  the unsaved mark after an edit (comparing in place): ${ms(timed { editor.buffer.contentEquals(text) })}\n")
                report.append("  the whole text joined, as saving does: ${ms(timed { editor.text })}\n")
                val runtime = Runtime.getRuntime()
                System.gc()
                report.append("  heap in use: ${(runtime.totalMemory() - runtime.freeMemory()) shr 20} MB\n")
            } finally {
                scene.close()
                state.close()
                editor.close()
            }
            println(report)
        } finally {
            java.nio.file.Files.deleteIfExists(file)
        }
    }
}
