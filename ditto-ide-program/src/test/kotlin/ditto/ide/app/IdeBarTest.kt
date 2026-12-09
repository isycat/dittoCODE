package ditto.ide.app

import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import toolkit.ui.SearchBar

/** dittoCODE's title bar: the search bar unless the person hides it, and no jobs sign, as no module of it runs jobs. */
class IdeBarTest {
    @AfterTest
    fun shown() {
        SearchBar.shown = true
    }

    /** The title bar's pixels, its top [rows] rows. */
    private fun bar(image: Image, rows: Int = 40): IntArray {
        val bitmap = Bitmap.makeFromImage(image)
        return IntArray(image.width * rows) { bitmap.getColor(it % image.width, it / image.width) }
    }

    @Test
    fun theSearchBarHidesWhenTurnedOffAndNoModuleAddsAJobsSign() {
        val window = IdeTestWindow()
        assertTrue(window.documents.extensions.barItems.isEmpty(), "no module of dittoCODE adds a sign to the bar, the jobs sign among them")
        CodeScene(CodeEditor("", Language.PLAIN), width = 1400, height = 820, content = { window.Content() }).use { scene ->
            scene.frames(5)
            val shown = scene.render().use { bar(it) }
            SearchBar.shown = false
            scene.frames(3)
            val hidden = scene.render().use { image ->
                CodeScene.captures?.let { scene.save(image, it.resolve("ide-app-no-search-bar.png")) }
                bar(image)
            }
            assertNotEquals(shown.toList(), hidden.toList(), "the search bar is gone from the title bar")
            SearchBar.shown = true
            scene.frames(3)
            assertTrue(shown.contentEquals(scene.render().use { bar(it) }), "and back as it was")
        }
        window.close()
    }
}
