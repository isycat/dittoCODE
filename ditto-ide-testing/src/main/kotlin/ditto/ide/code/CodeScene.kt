package ditto.ide.code

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import toolkit.ui.EditorTheme
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes

/**
 * A code view drawn off the screen, as tests and measures draw it: never a window, so nothing shows on the screen of
 * whoever uses the machine. Keys and clicks go to it as the editor's window would send them. It is made, drawn and sent
 * input on AWT's event thread, as a window is ([onUi]), whichever thread calls.
 */
class CodeScene(
    val editor: CodeEditor,
    val theme: CodeTheme = Themes.DITTO_DARK,
    val width: Int = 1280,
    val height: Int = 800,
    density: Float = 1f,
    marks: List<CodeMark> = emptyList(),
    font: CodeFont? = null,
    /** What is drawn in place of the code view, given what it takes the keyboard by. */
    content: (@androidx.compose.runtime.Composable (FocusRequester) -> Unit)? = null,
) : AutoCloseable {
    private val focus = FocusRequester()
    /** The scene's time, in nanoseconds: its frames' ([render]), which its coroutines wait on ([TimedSceneDispatcher]). */
    var time = 0L
        private set
    private val component = java.awt.Canvas()

    /** Where the view lays the text out, as its overlay is told: where carets draw and what a point lies at. */
    lateinit var layout: CodeLayoutInfo
        private set

    /** Where the scene's coroutines run: on the thread that draws it, AWT's, waiting on the frames' time ([TimedSceneDispatcher]). */
    val dispatcher = onUi { TimedSceneDispatcher() }

    private val scene = onUi {
        ImageComposeScene(width, height, Density(density), dispatcher) {
            EditorTheme { if (content != null) content(focus) else CodeView(editor, theme, font = font, marks = androidx.compose.runtime.remember(marks) { anchoredMarks(marks) }, focusRequester = focus) { layout = it } }
        }
    }

    init {
        render()
        onUi { focus.requestFocus() }
        render()
    }

    /** Draws a frame, [stepNanos] after the last. */
    fun render(stepNanos: Long = 16_666_667L): Image = onUi {
        time += stepNanos
        dispatcher.runQueued()
        dispatcher.advanceTo(time)
        val image = scene.render(time)
        dispatcher.runQueued()
        image
    }

    /** Whether the scene asks for another frame: something it shows changed, or code awaits the next frame. */
    val wantsFrame: Boolean get() = onUi { scene.hasInvalidations() }

    /**
     * Draws [count] frames, each [stepNanos] after the last, keeping none: each frame's picture is native memory, which a
     * dropped one holds until the collector happens to free it.
     */
    fun frames(count: Int, stepNanos: Long = 16_666_667L) = repeat(count) { render(stepNanos).close() }

    /**
     * Draws a frame each time the scene's coroutines are given work from another thread (an answer from a language
     * server, a file read), until [done], read on AWT's event thread: no frame drawn and no look taken while nothing
     * comes. Fails naming [what], and what [said] says, where it is not done after [limitSeconds].
     */
    fun renderAsWorkComes(what: String, limitSeconds: Long = 120, said: () -> String = { "" }, done: () -> Boolean) {
        val end = System.nanoTime() + limitSeconds * 1_000_000_000
        // State the test itself set (a save) is told to what follows it, as a frame tells it, before each look.
        while (!onUi { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); dispatcher.runQueued(); done() }) {
            val left = end - System.nanoTime()
            check(left > 0) { "$what: not after $limitSeconds s${said().let { if (it.isEmpty()) "" else "\n$it" }}" }
            if (dispatcher.awaitQueued(left)) render().close()
        }
    }

    /**
     * Draws frames until [done], read on AWT's event thread and so never halfway through an edit made there, as [waitFor]
     * waits, failing naming [what] where it has not after [limitSeconds].
     */
    fun renderUntil(what: String, limitSeconds: Long = 120, done: () -> Boolean) = waitFor(what, limitSeconds, step = { render().close() }, done = { onUi(done) })

    /** Presses and lets go of [keyCode], with [modifiers] (AWT's masks) held, as the window sends it; with [char] typed. */
    fun key(keyCode: Int, modifiers: Int = 0, char: Char = java.awt.event.KeyEvent.CHAR_UNDEFINED) {
        val now = System.currentTimeMillis()
        send(java.awt.event.KeyEvent(component, java.awt.event.KeyEvent.KEY_PRESSED, now, modifiers, keyCode, char, java.awt.event.KeyEvent.KEY_LOCATION_STANDARD))
        if (char != java.awt.event.KeyEvent.CHAR_UNDEFINED) send(java.awt.event.KeyEvent(component, java.awt.event.KeyEvent.KEY_TYPED, now, modifiers, java.awt.event.KeyEvent.VK_UNDEFINED, char))
        send(java.awt.event.KeyEvent(component, java.awt.event.KeyEvent.KEY_RELEASED, now, modifiers, keyCode, char, java.awt.event.KeyEvent.KEY_LOCATION_STANDARD))
    }

    /** Presses [keyCode] and holds it, with [modifiers] (AWT's masks) held, as the window sends it. */
    fun press(keyCode: Int, modifiers: Int = 0) =
        send(java.awt.event.KeyEvent(component, java.awt.event.KeyEvent.KEY_PRESSED, System.currentTimeMillis(), modifiers, keyCode, java.awt.event.KeyEvent.CHAR_UNDEFINED, java.awt.event.KeyEvent.KEY_LOCATION_LEFT))

    /** Lets go of [keyCode], with [modifiers] still held. */
    fun release(keyCode: Int, modifiers: Int = 0) =
        send(java.awt.event.KeyEvent(component, java.awt.event.KeyEvent.KEY_RELEASED, System.currentTimeMillis(), modifiers, keyCode, java.awt.event.KeyEvent.CHAR_UNDEFINED, java.awt.event.KeyEvent.KEY_LOCATION_LEFT))

    /** Types [text] a character at a time, as keys do. */
    fun type(text: String) {
        for (c in text) key(java.awt.event.KeyEvent.getExtendedKeyCodeForChar(c.code), 0, c)
    }

    // Compose makes its key events from AWT's only inside itself; a test makes them as it does.
    @OptIn(androidx.compose.ui.InternalComposeUiApi::class)
    private fun send(event: java.awt.event.KeyEvent) {
        val type = when (event.id) {
            java.awt.event.KeyEvent.KEY_PRESSED -> KeyEventType.KeyDown
            java.awt.event.KeyEvent.KEY_RELEASED -> KeyEventType.KeyUp
            else -> KeyEventType.Unknown
        }
        onUi { scene.sendKeyEvent(
            KeyEvent(
                key = Key(event.keyCode, event.keyLocation),
                type = type,
                codePoint = event.keyChar.code,
                isCtrlPressed = event.isControlDown,
                isMetaPressed = event.isMetaDown,
                isAltPressed = event.isAltDown,
                isShiftPressed = event.isShiftDown,
                nativeEvent = event,
            ),
        ) }
    }

    /** A click at [x], [y] in the view's pixels, [held] frames drawn between the press and the let go. */
    fun click(x: Float, y: Float, held: Int = 0) {
        onUi { scene.sendPointerEvent(PointerEventType.Press, Offset(x, y), buttons = androidx.compose.ui.input.pointer.PointerButtons(isPrimaryPressed = true), button = androidx.compose.ui.input.pointer.PointerButton.Primary) }
        frames(held)
        onUi { scene.sendPointerEvent(PointerEventType.Release, Offset(x, y), button = androidx.compose.ui.input.pointer.PointerButton.Primary) }
    }

    /**
     * A press at [from], a move to each of [through], and a let go at the last, in the view's pixels: with the middle
     * button where [middle], else the left; with Alt, Shift and Ctrl held as asked. A press and let go in place where
     * [through] is empty.
     */
    fun drag(from: Offset, through: List<Offset> = emptyList(), middle: Boolean = false, alt: Boolean = false, shift: Boolean = false, ctrl: Boolean = false) {
        val buttons = androidx.compose.ui.input.pointer.PointerButtons(isPrimaryPressed = !middle, isTertiaryPressed = middle)
        val button = if (middle) androidx.compose.ui.input.pointer.PointerButton.Tertiary else androidx.compose.ui.input.pointer.PointerButton.Primary
        val keys = androidx.compose.ui.input.pointer.PointerKeyboardModifiers(isCtrlPressed = ctrl, isAltPressed = alt, isShiftPressed = shift)
        onUi { scene.sendPointerEvent(PointerEventType.Press, from, buttons = buttons, keyboardModifiers = keys, button = button) }
        for (point in through) {
            onUi { scene.sendPointerEvent(PointerEventType.Move, point, buttons = buttons, keyboardModifiers = keys) }
            render()
        }
        onUi { scene.sendPointerEvent(PointerEventType.Release, through.lastOrNull() ?: from, keyboardModifiers = keys, button = button) }
        render()
    }

    /** A click of the mouse's back or forward button at ([x], [y]). */
    fun sideButton(x: Float, y: Float, back: Boolean) {
        val button = if (back) androidx.compose.ui.input.pointer.PointerButton.Back else androidx.compose.ui.input.pointer.PointerButton.Forward
        val buttons = androidx.compose.ui.input.pointer.PointerButtons(isBackPressed = back, isForwardPressed = !back)
        onUi { scene.sendPointerEvent(PointerEventType.Press, Offset(x, y), buttons = buttons, button = button) }
        onUi { scene.sendPointerEvent(PointerEventType.Release, Offset(x, y), button = button) }
    }

    /** A right-click at [x], [y] in the view's pixels. */
    fun rightClick(x: Float, y: Float) {
        onUi { scene.sendPointerEvent(PointerEventType.Press, Offset(x, y), buttons = androidx.compose.ui.input.pointer.PointerButtons(isSecondaryPressed = true), button = androidx.compose.ui.input.pointer.PointerButton.Secondary) }
        onUi { scene.sendPointerEvent(PointerEventType.Release, Offset(x, y), button = androidx.compose.ui.input.pointer.PointerButton.Secondary) }
    }

    /** The pointer moved to [x], [y] in the view's pixels, no button down; with Ctrl held where [ctrl]. */
    fun move(x: Float, y: Float, ctrl: Boolean = false) {
        onUi { scene.sendPointerEvent(PointerEventType.Move, Offset(x, y), keyboardModifiers = androidx.compose.ui.input.pointer.PointerKeyboardModifiers(isCtrlPressed = ctrl)) }
    }

    /** What [type] says of fingers on the view: each its place in the view's pixels and whether it is down, in one order throughout. */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    fun touch(type: PointerEventType, vararg fingers: Pair<Offset, Boolean>) {
        val pointers = fingers.mapIndexed { i, (place, down) ->
            androidx.compose.ui.scene.ComposeScenePointer(
                androidx.compose.ui.input.pointer.PointerId(i + 1L), place, down, androidx.compose.ui.input.pointer.PointerType.Touch,
            )
        }
        onUi { scene.sendPointerEvent(type, pointers, timeMillis = time / 1_000_000) }
    }

    /** Turns the wheel [notches] over the view. */
    fun wheel(notches: Float, x: Float = width / 2f, y: Float = height / 2f) {
        onUi { scene.sendPointerEvent(PointerEventType.Scroll, Offset(x, y), scrollDelta = Offset(0f, notches)) }
    }

    /** Writes [image] as a PNG to [file]. */
    fun save(image: Image, file: Path) {
        file.parent?.createDirectories()
        file.writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    override fun close() = onUi { scene.close() }

    companion object {
        /** Where captures go when `ditto.ide.captures` names a directory; null otherwise, and none are written. */
        val captures: Path? = System.getProperty("ditto.ide.captures")?.let { Path.of(it) }

        fun scratch(): Path = Files.createTempDirectory("ditto-code")
    }
}
