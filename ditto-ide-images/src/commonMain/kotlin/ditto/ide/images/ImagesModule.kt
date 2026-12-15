package ditto.ide.images

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.isycat.editormodule.extension.DocumentContext
import toolkit.ui.model.DocumentHistory
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.extension.EditorExtensionHost
import com.isycat.editormodule.extension.FileDocumentType
import ditto.ide.Disk
import ditto.ide.code.CodeThemes
import ditto.ide.pictures.Picture
import ditto.ide.pictures.playing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import toolkit.text.SourceText
import toolkit.text.loc
import toolkit.ui.Icons
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * dittoCODE's image viewer (IDE-146): a picture opens in a view of its own, no text editor, at its own size (a pixel
 * of it a CSS pixel, as a browser and VS Code show it), scaled down to fit where it is larger, an animated one playing.
 * dittoCODE's program lists it among its modules, so a host embedding the code editors keeps its own way with pictures.
 */
class ImagesModule : EditorExtension {
    override val id: String = "ditto.ide.images"

    override val name: SourceText = "Images"

    override val apiVersion: String = com.isycat.editormodule.extension.EditorModuleApi.VERSION

    override fun install(host: EditorExtensionHost) {
        host.files(ImageFiles)
    }

    /** Pictures, by their extensions: those Skia decodes on every system. */
    object ImageFiles : FileDocumentType {
        override val id: String = "ditto.ide.images"
        override val name: SourceText = "Images"
        override val icon = Icons.Texture
        override val extensions: List<String> = listOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "ico")

        override suspend fun open(context: DocumentContext, file: FilePath): EditorDocument = ImageDocument.read(file)
    }
}

/** A picture shown: read once as it opens, never changed, so never unsaved. */
class ImageDocument(override val file: FilePath, val picture: Picture) : EditorDocument {
    override val title: String get() = file.name
    override val tip: String get() = "{path}, {width} × {height}".loc("path" to file.text, "width" to picture.first.width, "height" to picture.first.height)
    override val dirty: Boolean get() = false
    override val undo: DocumentHistory? get() = null
    override val icon get() = Icons.Texture

    companion object {
        /** The picture in [file], read off the interface's thread; throws IllegalArgumentException, saying why, where it is none. */
        suspend fun read(file: FilePath): ImageDocument {
            val bytes = withContext(Dispatchers.IO) { Disk.bytes(file) } ?: throw IllegalArgumentException("{file} does not read".loc("file" to file.name))
            val picture = withContext(Dispatchers.Default) { runCatching { Picture.decode(bytes) }.getOrNull() }
                ?: throw IllegalArgumentException("{file} is not a picture this program reads".loc("file" to file.name))
            return ImageDocument(file, picture)
        }
    }

    @Composable
    override fun Content(modifier: Modifier) {
        Box(modifier.fillMaxSize().background(CodeThemes.current.palette.background), contentAlignment = Alignment.Center) {
            PictureView(picture, file.name)
        }
    }
}

/** [picture] at its own size, a pixel of it one CSS pixel, scaled down evenly to fit where larger; [name] said for it. */
@Composable
fun PictureView(picture: Picture, name: String) {
    val frame by playing(picture)
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val width = picture.first.width.toFloat()
        val height = picture.first.height.toFloat()
        val scale = min(1f, min(maxWidth.value / width, maxHeight.value / height))
        val shownWidth: Dp = (width * scale).dp
        val shownHeight: Dp = (height * scale).dp
        Canvas(Modifier.size(shownWidth, shownHeight).semantics { contentDescription = name }) {
            frame?.let {
                // Drawn to whole device pixels, smoothed only where it is scaled down.
                val size = IntSize(this.size.width.roundToInt(), this.size.height.roundToInt())
                drawImage(it, IntOffset.Zero, IntSize(it.width, it.height), IntOffset.Zero, size, filterQuality = if (scale < 1f) FilterQuality.Medium else FilterQuality.None)
            }
        }
    }
}
