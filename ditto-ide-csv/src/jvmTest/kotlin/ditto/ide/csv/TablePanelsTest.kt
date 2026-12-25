package ditto.ide.csv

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

    /** How strongly the tools over the table's foot show: the brightest of their outline's top, where no cell's text is. */
    private fun CodeScene.toolsStrength(): Int {
        frames(60)
        Thread.sleep(450)
        val image = settled()
        System.getProperty("ditto.ide.captures")?.let { save(image, Path.of(it).resolve("table-tools-${image.width}x${image.height}.png")) }
        val map = Bitmap.makeFromImage(image)
        val top = image.height - 24 - 12 - 46
        return (top - 1..top + 1).maxOf { y -> (460 until 640).map { x -> map.getColor(x, y) and 0xFF }.sorted()[90] }
    }

    @Test
    fun theToolsAreFainterOverCellsThanUnderTheLastRow() {
        val clear = shownWith(trees) { scene -> scene.toolsStrength() }
        val over = shownWith(trees + "Hazel,5,20,loam,2010-01-01\n".repeat(200)) { scene -> scene.toolsStrength() }
        assertTrue(over < clear, "$over over cells, $clear under them")
    }

    private fun shownWith(text: String, test: (CodeScene) -> Int): Int {
        LanguageModule.install(listOf(CsvModule))
        val file = directory.resolve("table-${text.length}.csv")
        Files.writeString(file, text)
        val document = assertNotNull(documents.openFile(file.filePath))
        return CodeScene(document.editor, width = 1100, height = 700) { CodeDocumentPanel(documents, document) }.use { scene ->
            scene.settled().close()
            test(scene)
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
        press(940f, 162f)
        press(834f, 436f)
        assertTrue(!table.holdsBack, "clear every filter")
        press(940f, 162f)
        press(1072f, 28f)
        assertTrue(!table.filtering, "close")
        filter()
        press(607f, 641f)
        assertTrue(!table.filtering, "the filters' tool")
        scene.key(KeyEvent.VK_R, InputEvent.CTRL_DOWN_MASK)
        scene.settled().close()
        scene.type("clay")
        scene.settled().close()
        press(1072f, 28f)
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
        scene.key(KeyEvent.VK_ESCAPE)
        assertTrue(!table.findShown)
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
