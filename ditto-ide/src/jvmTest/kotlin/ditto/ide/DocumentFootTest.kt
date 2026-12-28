package ditto.ide

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.Language
import ditto.ide.code.onUi
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What stands at a document's foot never meets: the pill at its bottom right, a bar in its middle, and a panel over its right. */
class DocumentFootTest {
    private var panelLeft: Float? by mutableStateOf(null)
    private val foot = DocumentFoot { panelLeft }
    private var bar = Rect.Zero
    private var found by mutableStateOf(false)

    /** A document [width] wide, its text the left [source] of it, with a bar of 200 by 46. */
    private fun scene(width: Int, source: Int = width, density: Float = 1f) = CodeScene(CodeEditor("", Language.PLAIN), width = (width * density).toInt(), height = (400 * density).toInt(), density = density) {
        CompositionLocalProvider(LocalDocumentFoot provides foot) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.width(source.dp).fillMaxHeight()) {
                    StatusPill { for (part in listOf("Ln 1, Col 1", "UTF-8", "LF", "Kotlin")) StatusText(part) }
                }
                FootBar(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                    Spacer(Modifier.size(200.dp, 46.dp).onGloballyPositioned { bar = it.boundsInRoot() })
                }
                HitsPopup(found, { panelLeft = it }, {}, { false }) { Spacer(it.fillMaxHeight()) }
            }
        }
    }

    private fun CodeScene.pill(): Rect {
        frames(6)
        return onUi { assertNotNull(foot.status) }
    }

    @Test
    fun theBarStandsInTheMiddleWhereThePillLeavesItRoom() = scene(1000).use { scene ->
        val pill = scene.pill()
        assertEquals(980f, pill.right)
        assertEquals(388f, pill.bottom)
        assertEquals(32f, pill.height)
        assertEquals(500f, bar.center.x)
        assertEquals(388f, bar.bottom)
        assertEquals(0.dp, foot.lift)
    }

    @Test
    fun theBarMovesLeftOfThePillAndOverItWhereThereIsNoRoom() {
        scene(560).use { scene ->
            val pill = scene.pill()
            assertEquals(pill.left - 8f, bar.right)
            assertEquals(388f, bar.bottom)
        }
        scene(380).use { scene ->
            val pill = scene.pill()
            assertEquals(190f, bar.center.x)
            assertEquals(pill.top - 8f, bar.bottom)
            assertTrue(foot.lift > 0.dp, "a view leaves room for the bar's lift")
        }
    }

    @Test
    fun besideAPreviewThePillStaysWithTheSourceAndTheBarClearOfIt() = scene(1200, source = 600, density = 1.5f).use { scene ->
        val pill = scene.pill()
        assertEquals(580f * 1.5f, pill.right)
        assertTrue(!bar.overlaps(pill), "$bar meets $pill")
    }

    @Test
    fun aNarrowDocumentsPillWrapsWithinIt() = scene(150).use { scene ->
        val pill = scene.pill()
        assertTrue(pill.left >= 0f && pill.right <= 130f && pill.height > 40f, "$pill")
        assertTrue(!bar.overlaps(pill), "$bar meets $pill")
    }

    @Test
    fun thePillStandsBesideAPanelOfFoundPlaces() = scene(1200).use { scene ->
        assertEquals(1180f, scene.pill().right)
        onUi { found = true }
        val beside = scene.pill().right
        assertEquals(onUi { assertNotNull(panelLeft) } - 8f, beside)
        assertTrue(beside < 1000f, "$beside")
        onUi { found = false }
        assertEquals(1180f, scene.pill().right)
    }
}
