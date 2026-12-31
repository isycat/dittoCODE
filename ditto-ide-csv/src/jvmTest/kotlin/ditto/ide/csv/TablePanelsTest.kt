package ditto.ide.csv

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import ditto.ide.CodeDocument
import ditto.ide.CodeDocumentPanel
import ditto.ide.CodeDocuments
import ditto.ide.CodeHost
import ditto.ide.CodeLog
import ditto.ide.LanguageModule
import ditto.ide.ProjectFindState
import ditto.ide.code.CodeScene
import ditto.ide.code.TableSort
import ditto.ide.code.onUi
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import toolkit.files.FilePath
import toolkit.files.filePath
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A table's find and filter panels and its tools, over the document as the editor shows it. */
class TablePanelsTest {
    private companion object {
        const val CELL_X = 80f
        const val CELL_Y = 124f
    }

    private val directory: Path = Files.createTempDirectory("ditto-table-panels")
    private val documents = CodeDocuments(object : CodeHost {
        override val root: FilePath get() = directory.filePath
        override val sourceDirectory: FilePath? get() = null
        override val log: CodeLog = object : CodeLog {
            override fun info(message: String) = Unit
            override fun warning(message: String) = Unit
            override fun error(message: String, failure: Throwable?) = Unit
        }
        override fun show(document: CodeDocument) = Unit
        override val projectFind: ProjectFindState = ProjectFindState({ directory.filePath }, { emptyMap() }, { null })
    })

    @AfterEach
    fun cleanUp() {
        documents.close()
        directory.toFile().deleteRecursively()
    }

    private val trees = "tree,height,girth,ground,planted\n" + listOf(
        "Oak,21.5,310,clay,1911-03-02", "Ash,18,140,loam,1954-11-20", "Elm,24,205,clay,1932-10-01", "Birch,12.5,80,sand,1998-04-12", "Rowan,7,45,loam,2004-02-27",
        "Beech,29,390,chalk,1889-11-05", "Alder,15,95,clay,1976-01-30", "Yew,11,410,chalk,1702-12-01", "Lime,26,280,loam,1921-03-15", "Pine,31,220,sand,1948-10-10",
    ).joinToString("\n", postfix = "\n")

    private fun shown(density: Float = 1f, test: (TableState, CodeScene) -> Unit) {
        Files.writeString(directory.resolve("trees.csv"), trees)
        LanguageModule.install(listOf(CsvModule))
        val document = assertNotNull(documents.openFile(directory.resolve("trees.csv").filePath))
        val table = assertNotNull(CsvModule.table(document))
        CodeScene(document.editor, width = (1100 * density).toInt(), height = (700 * density).toInt(), density = density) { CodeDocumentPanel(documents, document) }.use { scene ->
            scene.settled().close()
            test(table, scene)
        }
    }

    private fun CodeScene.settled(): Image {
        repeat(30) { render().close() }
        return render()
    }

    private fun left(image: Image, right: Int): IntArray {
        val bitmap = Bitmap.makeFromImage(image)
        return IntArray(right * (image.height - 200)) { bitmap.getColor(it % right, it / right) }
    }

    @Test
    fun theTableStartsClearOfTheSwitchAndEndsClearOfItsTools() {
        LanguageModule.install(listOf(CsvModule))
        val file = directory.resolve("long.csv")
        Files.writeString(file, trees + "Hazel,5,20,loam,2010-01-01\n".repeat(200))
        val document = assertNotNull(documents.openFile(file.filePath))
        val table = assertNotNull(CsvModule.table(document))
        CodeScene(document.editor, width = 1100, height = 700) { CodeDocumentPanel(documents, document) }.use { scene ->
            fun shown(name: String): Bitmap = scene.settled().let { image ->
                System.getProperty("ditto.ide.captures")?.let { scene.save(image, Path.of(it).resolve("table-room-$name.png")) }
                Bitmap.makeFromImage(image)
            }
            fun Bitmap.empty(xs: IntRange, ys: IntRange) = ys.all { y -> xs.all { x -> getColor(x, y) == getColor(xs.first, y) } }
            val top = shown("top")
            assertTrue(top.empty(0..700, 0..58), "nothing lies beside the switch")
            assertTrue(!top.empty(70..700, 60..107), "the header stands under it")
            // A press on a cell finds it under the room.
            scene.click(90f, 60f + 48f + 32f * 1.5f)
            scene.settled().close()
            assertEquals(1, table.caret.row)
            // Scrolled, the header stays at the top, and under the last row there is room for the tools.
            scene.wheel(10_000f, 500f, 400f)
            val end = shown("end")
            assertTrue(!end.empty(70..700, 0..47), "the header stays at the top")
            assertTrue(end.empty(0..360, 700 - 24 - 70..700 - 24 - 14), "the last row is clear of the tools")
            onUi { table.select(Cell(0, 0)) }
            val back = shown("back")
            assertTrue(back.empty(0..700, 0..58), "at the first row the room shows again")
        }
    }

    @Test
    fun everyColumnsNameScrollsSidewaysClearOfTheSwitch() {
        LanguageModule.install(listOf(CsvModule))
        // One wider than the view, and one that fits it with its last column under the switch.
        for ((name, count) in listOf("wide" to 14, "fitting" to 7)) {
            val file = directory.resolve("$name.csv")
            Files.writeString(file, (1..count).joinToString(",") { "column$it" } + "\n" + ((1..count).joinToString(",") { "value$it" } + "\n").repeat(100))
            val document = assertNotNull(documents.openFile(file.filePath))
            val table = assertNotNull(CsvModule.table(document))
            CodeScene(document.editor, width = 1100, height = 700) { CodeDocumentPanel(documents, document) }.use { scene ->
                scene.settled().close()
                scene.wheel(10f, 500f, 400f)
                scene.settled().close()
                assertEquals(0f, table.headTop, "$name: the header stands at the top")
                onUi { table.scrollX = 100_000f; table.select(Cell(60, 0)); table.select(Cell(60, count - 1)) }
                val image = scene.settled()
                System.getProperty("ditto.ide.captures")?.let { scene.save(image, Path.of(it).resolve("table-side-$name.png")) }
                assertTrue(table.scrollX > 0f && table.scrollX < 5000f, "$name: it scrolls sideways, to ${table.scrollX}")
                // The last name ends before the switch begins.
                val map = Bitmap.makeFromImage(image)
                val lastInk = (0 until 945).last { x -> (16..32).any { y -> map.getColor(x, y) and 0xFF > 0xC0 } }
                assertTrue(lastInk < 936, "$name: the last name ends at $lastInk")
            }
        }
    }

    @Test
    fun neitherFindNorTheFiltersMoveTheTable() = shown { table, scene ->
        val before = left(scene.settled(), 650)
        scene.key(KeyEvent.VK_R, InputEvent.CTRL_DOWN_MASK)
        assertTrue(before.contentEquals(left(scene.settled(), 650)), "the cells beside find are as they were")
        onUi { table.filtering = true }
        assertTrue(!table.findShown, "one stands in the other's place")
        assertTrue(before.contentEquals(left(scene.settled(), 650)), "the cells beside the filters are as they were")
        scene.key(KeyEvent.VK_ESCAPE)
        assertTrue(!table.filtering, "Escape closes it")
    }

    @Test
    fun aFilterTypedFiltersAtOnceStaysAsThePanelClosesAndEscapeTakesItBackFirst() = shown { table, scene ->
        onUi {
            table.select(Cell(0, 1))
            table.filtering = true
        }
        scene.settled().close()
        // The caret's column has the keyboard.
        scene.type(">")
        scene.settled().close()
        scene.type("=24")
        scene.renderUntil("filtered") { table.rowCount == 4 }
        assertEquals(">=24", table.filters[1])
        assertEquals("≥ 24", table.filterSaid(1))
        scene.key(KeyEvent.VK_ESCAPE)
        scene.renderUntil("taken back") { table.rowCount == 10 }
        assertTrue(table.filtering)
        scene.settled().close()
        scene.type("<10")
        scene.renderUntil("filtered again") { table.rowCount == 1 }
        scene.key(KeyEvent.VK_ENTER)
        scene.settled().close()
        scene.key(KeyEvent.VK_ESCAPE)
        scene.settled().close()
        assertTrue(!table.filtering)
        assertEquals(1, table.rowCount)
        // The table has the keyboard again.
        scene.key(KeyEvent.VK_RIGHT)
        assertEquals(2, table.caret.column)
    }

    @Test
    fun oneClickPressesAButtonWhileAFieldHasTheKeyboard() = shown { table, scene ->
        fun press(x: Float, y: Float) {
            scene.click(x, y, held = 3)
            scene.settled().close()
        }
        fun filter() {
            onUi {
                table.select(Cell(0, 3))
                table.filtering = true
            }
            scene.settled().close()
            scene.type("a")
            scene.settled().close()
        }
        filter()
        assertEquals("a", table.filters[3])
        press(784f, 294f)
        assertTrue(table.valueFilters.isNotEmpty(), "a value")
        press(940f, 176f)
        press(834f, 480f)
        assertTrue(!table.holdsBack, "clear every filter")
        press(940f, 176f)
        press(1068f, 28f)
        assertTrue(!table.filtering, "close")
        filter()
        press(588f, 665f)
        assertTrue(!table.filtering, "the filters' tool")
        scene.key(KeyEvent.VK_R, InputEvent.CTRL_DOWN_MASK)
        scene.settled().close()
        scene.type("clay")
        scene.settled().close()
        press(1068f, 28f)
        assertTrue(!table.findShown, "close find")
    }

    @Test
    fun findStepsAndReplacesInTheCells() = shown { table, scene ->
        scene.key(KeyEvent.VK_R, InputEvent.CTRL_DOWN_MASK)
        scene.settled().close()
        scene.type("clay")
        scene.renderUntil("found") { table.rows?.matches?.size == 3 }
        scene.key(KeyEvent.VK_ENTER)
        assertEquals(Cell(0, 3), table.caret)
        onUi { table.replacement = "marl" }
        scene.settled().close()
        scene.key(KeyEvent.VK_A, InputEvent.ALT_DOWN_MASK)
        scene.renderUntil("replaced") { table.editor.text.split("marl").size == 4 }
        // The first Escape empties the search, the next closes.
        scene.key(KeyEvent.VK_ESCAPE)
        scene.settled().close()
        assertTrue(table.findShown)
        assertEquals("", table.find.text)
        scene.key(KeyEvent.VK_ESCAPE)
        assertTrue(!table.findShown)
    }

    @Test
    fun escapeEmptiesTheValueSearchBeforeItClosesTheFilters() = shown { table, scene ->
        onUi {
            table.select(Cell(0, 3))
            table.filtering = true
        }
        scene.settled().close()
        // From the column's field to the value list's search.
        scene.key(KeyEvent.VK_TAB)
        scene.settled().close()
        scene.type("clay")
        scene.settled().close()
        assertEquals(10, table.rowCount, "typed in the search, not the column's field")
        scene.key(KeyEvent.VK_ESCAPE)
        scene.settled().close()
        assertTrue(table.filtering, "the search is emptied first")
        scene.key(KeyEvent.VK_ESCAPE)
        scene.settled().close()
        assertTrue(!table.filtering)
    }

    @Test
    fun aRightClickInTheCellBeingTypedOpensOurMenuAndKeepsTheCellOpen() = shown { table, scene ->
        onUi { table.select(Cell(0, 0)) }
        scene.settled().close()
        scene.key(KeyEvent.VK_F2)
        scene.settled().close()
        scene.type("s")
        scene.settled().close()
        // Where the first cell's field stands.
        scene.rightClick(CELL_X, CELL_Y)
        scene.settled().close()
        CodeScene.captures?.let { scene.save(scene.render(), it.resolve("table-cell-menu.png")) }
        assertEquals(Cell(0, 0), table.editing, "the cell is still typed into")
        scene.key(KeyEvent.VK_ESCAPE)
        scene.settled().close()
        assertEquals(Cell(0, 0), table.editing, "Escape closed the menu only")
    }

    @Test
    fun theViewIsWrittenToTheFileOnceTheQuestionIsAnsweredYes() = shown(2f) { table, scene ->
        onUi {
            table.sort = listOf(TableSort(1, descending = false))
            table.filters[3] = "clay"
        }
        scene.renderUntil("sorted and filtered") { table.rowCount == 3 && !table.working }
        onUi { table.askApply() }
        scene.settled().close()
        CodeScene.captures?.let { scene.save(scene.settled(), it.resolve("table-apply.png")) }
        scene.key(KeyEvent.VK_ESCAPE)
        scene.renderUntil("put away") { !table.asksApply }
        assertEquals(trees, table.editor.text, "no is no change")
        onUi { table.askApply() }
        scene.settled().close()
        scene.key(KeyEvent.VK_ENTER)
        val written = "tree,height,girth,ground,planted\nAlder,15,95,clay,1976-01-30\nOak,21.5,310,clay,1911-03-02\nElm,24,205,clay,1932-10-01\n"
        scene.renderUntil("written") { table.editor.text == written }
        assertTrue(table.sort.isEmpty() && !table.holdsBack, "the view shows the file")
        // The table has the keyboard again, so its undo takes the whole write back.
        scene.settled().close()
        scene.key(KeyEvent.VK_RIGHT)
        assertEquals(1, table.caret.column, "the table has the keyboard")
        scene.key(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK)
        scene.renderUntil("undone") { table.editor.text == trees }
        assertEquals("clay", table.filters[3])
    }

    @Test
    fun aRowEditedSinceItWasFilteredIsWrittenAsItStillShows() = shown { table, scene ->
        onUi { table.filters[3] = "clay" }
        scene.renderUntil("filtered") { table.rowCount == 3 && !table.working }
        onUi { table.setValues(mapOf(Cell(0, 3) to "marl"), "Edit cell") }
        scene.settled().close()
        assertEquals(3, table.rowCount)
        onUi { table.askApply() }
        scene.settled().close()
        scene.key(KeyEvent.VK_ENTER)
        scene.renderUntil("written") { !table.editor.text.contains("Ash") }
        assertEquals("tree,height,girth,ground,planted\nOak,21.5,310,marl,1911-03-02\nElm,24,205,clay,1932-10-01\nAlder,15,95,clay,1976-01-30\n", table.editor.text)
    }

    @Test
    fun narrowTableToolsWrapInsideThePaneWithoutClipping() {
        Files.writeString(directory.resolve("trees.csv"), trees)
        LanguageModule.install(listOf(CsvModule))
        val document = assertNotNull(documents.openFile(directory.resolve("trees.csv").filePath))
        val table = assertNotNull(CsvModule.table(document))
        // Capture both a narrow 250 dp pane (wraps onto two rows) and a 340 dp pane (fits on one row) so neither clips.
        for (width in listOf(250, 340)) {
            CodeScene(document.editor, width = width, height = 500) { CodeDocumentPanel(documents, document) }.use { scene ->
                val image = scene.settled()
                CodeScene.captures?.let { scene.save(image, it.resolve("table-narrow-$width.png")) }
                image.close()
                assertTrue(table.header)
            }
        }
        // Directly verify DocumentBar stays within a narrow 250 dp pane (wrapping onto > 46 dp) and keeps 46 dp when wide.
        var narrowRect: androidx.compose.ui.geometry.Rect? = null
        CodeScene(document.editor, width = 250, height = 300) {
            androidx.compose.foundation.layout.Box(
                androidx.compose.ui.Modifier.fillMaxSize().padding(horizontal = 16.dp),
            ) {
                ditto.ide.FootBar {
                    androidx.compose.foundation.layout.Box(
                        androidx.compose.ui.Modifier.onGloballyPositioned { narrowRect = it.boundsInRoot() },
                    ) {
                        ditto.ide.DocumentBar {
                            repeat(7) {
                                androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.size(36.dp))
                            }
                        }
                    }
                }
            }
        }.use { it.settled().close() }
        val narrow = assertNotNull(narrowRect)
        assertTrue(narrow.left >= 15f && narrow.right <= 235f, "narrow DocumentBar must fit inside pane margins: $narrow")
        assertTrue(narrow.height > 46f, "narrow DocumentBar should wrap onto a second row: $narrow")

        var wideRect: androidx.compose.ui.geometry.Rect? = null
        CodeScene(document.editor, width = 600, height = 300) {
            androidx.compose.foundation.layout.Box(
                androidx.compose.ui.Modifier.fillMaxSize().padding(horizontal = 16.dp),
            ) {
                ditto.ide.FootBar {
                    androidx.compose.foundation.layout.Box(
                        androidx.compose.ui.Modifier.onGloballyPositioned { wideRect = it.boundsInRoot() },
                    ) {
                        ditto.ide.DocumentBar {
                            repeat(7) {
                                androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.size(36.dp))
                            }
                        }
                    }
                }
            }
        }.use { it.settled().close() }
        val wide = assertNotNull(wideRect)
        assertEquals(46f, wide.height, "wide DocumentBar must keep its exact 46 dp single-row height: $wide")
    }

    @Test
    fun theyShowAsDesigned() {
        val captures = CodeScene.captures ?: return
        shown(2f) { table, scene ->
            scene.save(scene.settled(), captures.resolve("table.png"))
            onUi {
                table.sort = listOf(TableSort(1, descending = true), TableSort(3, descending = false))
                table.filters[1] = ">=12"
                table.filterValues(3, ValueFilter.not("sand"))
                table.select(Cell(2, 1))
                table.select(Cell(4, 2), extend = true)
                table.select(Cell(4, 3), extend = true)
                table.filtering = true
            }
            scene.settled().close()
            Thread.sleep(300)
            scene.save(scene.settled(), captures.resolve("table-filter.png"))
            scene.key(KeyEvent.VK_ESCAPE)
            scene.key(KeyEvent.VK_R, InputEvent.CTRL_DOWN_MASK)
            scene.settled().close()
            scene.type("clay")
            scene.settled().close()
            Thread.sleep(300)
            scene.save(scene.settled(), captures.resolve("table-find.png"))
        }
    }
}
