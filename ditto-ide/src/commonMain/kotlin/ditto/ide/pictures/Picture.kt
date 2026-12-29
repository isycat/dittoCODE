package ditto.ide.pictures

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.skia.AnimationDisposalMode
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.Image as SkiaImage

/**
 * A picture read: its first frame, and, for a gif or an animated webp, how long each of its frames shows ([durations],
 * milliseconds, as a browser times them) and the frames themselves, decoded as they are wanted ([frame]). Each frame is
 * decoded over the one before it, as the format draws it, so frame n costs one frame's work, not n. Every frame is kept
 * where all of them fit the frames' shared budget ([KEPT_BYTES] among all pictures read); else only the last frame a
 * later one is drawn over, so a picture of any length holds two frames at most.
 */
class Picture(val first: ImageBitmap, private var codec: Codec?) {
    /** How many frames: 1 for a still picture. */
    val frames: Int = codec?.frameCount ?: 1

    private val infos = codec?.framesInfo

    /** The milliseconds each frame shows; a frame given none (0 or a hundredth) shows as long as a browser shows it, 100. */
    val durations: IntArray = IntArray(frames) { i -> infos?.get(i)?.duration?.takeIf { it > 10 } ?: 100 }

    private val frameBytes = first.width.toLong() * first.height * 4
    private val kept: Array<ImageBitmap?>? = if (codec != null && frames > 1 && Budget.take(frameBytes * frames)) {
        arrayOfNulls<ImageBitmap?>(frames).also { it[0] = first }
    } else null

    /** The pixels of the last frame decoded that a later frame may be drawn over, and which frame that is; none yet. */
    private val lock = SynchronizedObject()
    private var base: ByteArray? = null
    private var baseIndex = -1
    private var cachedCount = 1

    /** How many frames this picture has decoded so far: the work [frame] did, counted rather than timed. */
    var decoded = 0
        private set

    /** Frame [index] if it is already decoded in memory (no lock, no thread hop); null if it still needs decoding. */
    fun cachedFrame(index: Int): ImageBitmap? = when {
        frames == 1 || index == 0 -> first
        else -> kept?.get(index)
    }

    /** Frame [index] (from 0), decoded off the interface's thread. */
    fun frame(index: Int): ImageBitmap {
        if (frames == 1 || index == 0) return first
        synchronized(lock) {
            kept?.get(index)?.let { return it }
            if (codec == null) return first
            // The frame it is drawn over: the one held where it may be, else the chain decoded again from the frame
            // that needs none (only after a jump, as the loop's start; playing on, the held one is the one before).
            val required = infos!![index].requiredFrame
            if (required >= 0 && !(baseIndex in required until index)) {
                var start = required
                while (infos[start].requiredFrame >= 0) start = infos[start].requiredFrame
                for (at in start until index) decode(at)
            }
            return decode(index)
        }
    }

    /** Decodes [index] over the held frame where it needs one, holding it in turn where a later frame may be drawn over it. */
    private fun decode(index: Int): ImageBitmap {
        val currentCodec = codec ?: return first
        val info = currentCodec.imageInfo
        val rowBytes = info.minRowBytes
        val bitmap = Bitmap()
        val prior = if (infos!![index].requiredFrame >= 0) baseIndex else -1
        val held = base
        if (prior >= 0 && held != null) bitmap.installPixels(info, held.copyOf(), rowBytes) else bitmap.allocPixels(info)
        if (prior >= 0) currentCodec.readPixels(bitmap, index, prior) else currentCodec.readPixels(bitmap, index)
        decoded++
        if (infos[index].disposalMethod != AnimationDisposalMode.RESTORE_PREVIOUS) {
            base = bitmap.readPixels(info, rowBytes, 0, 0)
            baseIndex = index
        }
        bitmap.setImmutable()
        val frame = SkiaImage.makeFromBitmap(bitmap).toComposeImageBitmap()
        if (kept != null) {
            if (kept[index] == null) cachedCount++
            kept[index] = frame
            if (cachedCount >= frames) {
                base = null
                currentCodec.close()
                codec = null
            }
        }
        return frame
    }

    /** Lets its kept frames go, giving their room back to the budget, and frees any native codec. */
    fun release() {
        synchronized(lock) {
            base = null
            codec?.close()
            codec = null
        }
        if (kept != null) Budget.give(frameBytes * frames)
    }

    /** The bytes all pictures' kept frames may take together. */
    private object Budget {
        private val lock = SynchronizedObject()
        private var left = KEPT_BYTES

        fun take(bytes: Long): Boolean = synchronized(lock) { (bytes <= left).also { if (it) left -= bytes } }

        fun give(bytes: Long) {
            synchronized(lock) { left += bytes }
        }
    }

    companion object {
        private const val KEPT_BYTES = 128L shl 20

        /** The picture [bytes] encode: a gif or webp of several frames animated, any other as it is. */
        fun decode(bytes: ByteArray): Picture {
            val codec = runCatching { Codec.makeFromData(Data.makeFromBytes(bytes)) }.getOrNull()
            if (codec != null && codec.frameCount > 1) {
                val first = Bitmap().apply { allocPixels(codec.imageInfo) }.also { codec.readPixels(it, 0); it.setImmutable() }
                return Picture(SkiaImage.makeFromBitmap(first).toComposeImageBitmap(), codec)
            }
            codec?.close()
            return Picture(SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap(), null)
        }
    }
}

/**
 * The frame of [picture] to draw now: its first, and for an animated one each frame in its time, round and round, for
 * as long as this is composed. Only a drawing that reads it is drawn again for a new frame.
 */
@Composable
fun playing(picture: Picture?): State<ImageBitmap?> {
    if (picture == null || picture.frames < 2) return remember(picture) { mutableStateOf(picture?.first) }
    return produceState<ImageBitmap?>(picture.first, picture) {
        var at = 0
        while (true) {
            delay(picture.durations[at].toLong())
            at = (at + 1) % picture.frames
            value = picture.cachedFrame(at) ?: withContext(Dispatchers.Default) { picture.frame(at) }
        }
    }
}
