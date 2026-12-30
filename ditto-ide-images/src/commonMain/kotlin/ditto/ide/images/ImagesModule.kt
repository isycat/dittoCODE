package ditto.ide.images

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.extension.EditorExtensionHost
import com.isycat.editormodule.extension.FileDocumentType
import ditto.ide.Disk
import ditto.ide.StatusPill
import ditto.ide.StatusText
import ditto.ide.ViewedPlace
import ditto.ide.looksAround
import ditto.ide.pictures.Picture
import ditto.ide.pictures.playing
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import toolkit.text.SourceText
import toolkit.text.loc
import toolkit.ui.Icon
import toolkit.ui.Icons
import toolkit.ui.Label
import toolkit.ui.Theme
import toolkit.ui.model.DocumentHistory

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

        /** [file]'s picture, or where it holds none this program reads, a tab that says so. */
        override suspend fun open(context: DocumentContext, file: FilePath): EditorDocument {
            val bytes = ImageDocument.bytes(file)
            return ImageDocument.decode(bytes)?.let { ImageDocument(file, it) } ?: UnreadImageDocument(file)
        }
    }
}

/** A picture shown: read once as it opens, never changed, so never unsaved. */
class ImageDocument(override val file: FilePath, val picture: Picture) : EditorDocument {
    override val title: String get() = file.name
    override val tip: String get() = "{path}, {width} × {height}".loc("path" to file.text, "width" to picture.first.width, "height" to picture.first.height)
    override val dirty: Boolean get() = false
    override val undo: DocumentHistory? get() = null
    override val icon get() = Icons.Texture
    override val anotherView: (() -> EditorDocument)? get() = { ImageDocument(file, picture) }

    companion object {
        /** The picture in [file], read off the interface's thread; throws IllegalArgumentException, saying why, where it is none. */
        suspend fun read(file: FilePath): ImageDocument {
            val picture = decode(bytes(file)) ?: throw IllegalArgumentException(noPicture(file))
            return ImageDocument(file, picture)
        }

        internal suspend fun bytes(file: FilePath): ByteArray =
            withContext(ditto.ide.ioDispatcher) { Disk.bytes(file) } ?: throw IllegalArgumentException(unread(file))

        internal suspend fun decode(bytes: ByteArray): Picture? = withContext(Dispatchers.Default) { runCatching { Picture.decode(bytes) }.getOrNull() }
    }

    @Composable
    override fun Content(modifier: Modifier) {
        val place = remember(this) { ViewedPlace() }
        Box(modifier.fillMaxSize().viewGround().looksAround(place), contentAlignment = Alignment.Center) {
            PictureView(picture, file.name, place)
            StatusPill { StatusText("{kind}, {width} × {height}".loc("kind" to file.name.substringAfterLast('.').uppercase(), "width" to picture.first.width, "height" to picture.first.height)) }
        }
    }
}

/** A file named as a picture that holds none this program reads: its tab says so where the picture would show. */
class UnreadImageDocument(override val file: FilePath) : EditorDocument {
    override val title: String get() = file.name
    override val tip: String get() = file.text
    override val dirty: Boolean get() = false
    override val undo: DocumentHistory? get() = null
    override val icon get() = Icons.Texture
    override val anotherView: (() -> EditorDocument)? get() = { UnreadImageDocument(file) }

    @Composable
    override fun Content(modifier: Modifier) {
        val colors = Theme.colors
        Box(modifier.fillMaxSize().viewGround().padding(20.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Texture, tint = colors.textSecondary, size = 24.dp)
                Label(unread(file), style = Theme.type.body.copy(fontWeight = FontWeight.SemiBold), color = colors.text)
                Label(noPicture(file), style = Theme.type.body, color = colors.textSecondary)
            }
        }
    }
}

private fun unread(file: FilePath): String = "{file} does not read".loc("file" to file.name)

private fun noPicture(file: FilePath): String = "{file} is not a picture this program reads".loc("file" to file.name)

/** The plain ground a picture shows on, see-through ones too: the window's, a step darker, whatever theme the code has. */
@Composable
private fun Modifier.viewGround(): Modifier = background(Theme.colors.window).background(WELL)

/** The ditto design standard's `well`. */
private val WELL = Color(0x4D000000)

/**
 * [picture] at its own size, a pixel of it one CSS pixel, scaled down evenly to fit where larger, then zoomed and moved
 * as [place] has it; [name] said for it.
 */
@Composable
fun PictureView(picture: Picture, name: String, place: ViewedPlace? = null) {
    val frame = playing(picture)
    val animated = picture.frames > 1
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val width = picture.first.width.toFloat()
        val height = picture.first.height.toFloat()
        val scale = min(1f, min(maxWidth.value / width, maxHeight.value / height))
        val shownWidth: Dp = (width * scale).dp
        val shownHeight: Dp = (height * scale).dp
        Canvas(
            Modifier.size(shownWidth, shownHeight)
                .then(if (place != null) Modifier.graphicsLayer {
                    scaleX = place.zoom
                    scaleY = place.zoom
                    translationX = place.moved.x
                    translationY = place.moved.y
                } else if (animated) Modifier.graphicsLayer() else Modifier)
                .semantics { contentDescription = name },
        ) {
            // Read frame inside draw so animated ticks invalidate only this isolated layer without recomposing.
            frame.value?.let {
                // Drawn to whole device pixels, smoothed only where it is scaled down.
                val size = IntSize(this.size.width.roundToInt(), this.size.height.roundToInt())
                drawImage(it, IntOffset.Zero, IntSize(it.width, it.height), IntOffset.Zero, size, filterQuality = if (scale * (place?.zoom ?: 1f) < 1f) FilterQuality.Medium else FilterQuality.None)
            }
        }
    }
}
