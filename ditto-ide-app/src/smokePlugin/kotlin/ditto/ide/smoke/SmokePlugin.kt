package ditto.ide.smoke

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.MenuButton
import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.extension.EditorExtensionHost
import com.isycat.editormodule.extension.EditorModuleApi
import com.isycat.editormodule.extension.FileDocumentType
import java.io.File
import toolkit.files.FilePath
import toolkit.text.SourceText
import toolkit.ui.Icons
import toolkit.ui.Label
import toolkit.ui.model.DocumentHistory

/**
 * A plugin as a person installs one, for the shipped program's smoke test (smokeIdeNative) alone: an editor of its own
 * for `.smoke` files, in a jar the program is not built with.
 */
class SmokePlugin : EditorExtension {
    override val id: String = "ditto.ide.smoke"
    override val name: SourceText = "Smoke"
    override val apiVersion: String = EditorModuleApi.VERSION

    override fun install(host: EditorExtensionHost) = host.files(SmokeFiles)

    private object SmokeFiles : FileDocumentType {
        override val id: String = "ditto.ide.smoke"
        override val name: SourceText = "Smoke"
        override val icon get() = Icons.File
        override val extensions: List<String> = listOf("smoke")

        override suspend fun open(context: DocumentContext, file: FilePath): EditorDocument = SmokeDocument(file)
    }
}

/** Its content writes `<file>.drawn` once it is drawn, which the test looks for. */
private class SmokeDocument(override val file: FilePath) : EditorDocument {
    override val title: String get() = file.name
    override val dirty: Boolean get() = false
    override val undo: DocumentHistory? get() = null
    override val icon get() = Icons.File

    @Composable
    override fun Content(modifier: Modifier) {
        // The host's parts and the design's as a plugin calls them, compiled in it: they are here as it was built, or it fails.
        Column(modifier) {
            Label(title)
            MenuButton("Menu", DittoIcons.CloudDownload, entries = { emptyList() })
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Color.Green)
                File("${file.text}.drawn").writeText("${size.width} x ${size.height}")
            }
        }
    }
}
