@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, kotlin.js.ExperimentalWasmJsInterop::class)

package ditto.kotl.demo

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.ComposeViewport
import ditto.ide.LanguageModule
import ditto.ide.WasmBundled
import ditto.ide.code.CodeActions
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeFont
import ditto.ide.code.CodeThemes
import ditto.ide.code.CodeView
import ditto.ide.code.Themes
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.modules.KotlinModule
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.await
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.get
import org.w3c.dom.HTMLTextAreaElement
import org.w3c.dom.TouchEvent
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent
import org.w3c.fetch.Response
import toolkit.ui.Button
import toolkit.ui.EditorColors
import toolkit.ui.EditorTheme
import toolkit.ui.Label
import toolkit.ui.LocalColors
import toolkit.ui.Theme

private val DEMO_COLORS = EditorColors(
    accent = Color(0xFFBCB1F1),
    accentStrong = Color(0xFFD3CAF5),
    selection = Color(0xFF322E63),
    focus = Color(0xFFBCB1F1),
)

private val FONT_FILES = listOf(
    "SourceCodePro-Regular.ttf",
    "SourceCodePro-Bold.ttf",
    "SourceCodePro-It.ttf",
    "SourceCodePro-BoldIt.ttf",
)

private const val SENTINEL = "\u200B"

private suspend fun fetchBytes(url: String): ByteArray? = runCatching {
    val response: Response = window.fetch(url).await()
    if (!response.ok) return null
    val buffer: ArrayBuffer = response.arrayBuffer().await()
    val view = Int8Array(buffer)
    ByteArray(view.length) { i -> view[i] }
}.getOrNull()

/**
 * Hidden DOM textarea bridge so tapping the Skiko CodeView canvas on mobile/touch
 * opens the OS soft keyboard and forwards typing, newlines, paste, and Backspace to [CodeEditor].
 * Desktop mouse/keyboard events bypass this bridge completely.
 */
private class MobileKeyboardBridge(private var editor: CodeEditor) {
    private val input: HTMLTextAreaElement = (document.createElement("textarea") as HTMLTextAreaElement).apply {
        id = "mobile-kb-bridge"
        setAttribute("autocapitalize", "off")
        setAttribute("autocomplete", "off")
        setAttribute("autocorrect", "off")
        setAttribute("spellcheck", "false")
        setAttribute("aria-label", "Code editor keyboard input")
        style.position = "fixed"
        style.left = "0"
        style.top = "0"
        style.width = "1px"
        style.height = "1px"
        style.opacity = "0"
        style.fontSize = "16px" // Prevents iOS Safari auto-zoom on focus
        style.border = "0"
        style.padding = "0"
        style.margin = "0"
        style.setProperty("pointer-events", "none")
        value = SENTINEL
        document.body?.appendChild(this)
    }

    var editorTopCss: Double = 41.0
    var editorBottomCss: Double = 320.0
    private var composing = false
    private var touchStartX = 0.0
    private var touchStartY = 0.0
    private var touchStartedInEditor = false

    private fun resetSentinel() {
        input.value = SENTINEL
        runCatching { input.setSelectionRange(1, 1) }
    }

    private fun commitText(raw: String) {
        val text = raw.replace("\r\n", "\n").replace('\r', '\n')
        var start = 0
        for (i in text.indices) {
            if (text[i] == '\n') {
                if (i > start) CodeActions.type(editor, text.substring(start, i))
                CodeActions.newLine(editor)
                start = i + 1
            }
        }
        if (start < text.length) {
            CodeActions.type(editor, text.substring(start))
        }
    }

    private fun flushInput() {
        val v = input.value
        when {
            v.isEmpty() -> CodeActions.backspace(editor, word = false)
            v.startsWith(SENTINEL) && v.length > SENTINEL.length -> commitText(v.substring(SENTINEL.length))
            v != SENTINEL -> commitText(v.replace(SENTINEL, ""))
        }
        resetSentinel()
    }

    private val onCompositionStart: (Event) -> Unit = { composing = true }
    private val onCompositionEnd: (Event) -> Unit = {
        composing = false
        flushInput()
    }
    private val onInput: (Event) -> Unit = {
        if (!composing) flushInput()
    }
    private val onKeyDown: (Event) -> Unit = { ev ->
        val ke = ev as? KeyboardEvent
        if (ke != null && !composing) {
            when (ke.key) {
                "Tab" -> {
                    ke.preventDefault()
                    CodeActions.type(editor, "    ")
                }
                "Delete" -> {
                    ke.preventDefault()
                    CodeActions.delete(editor, word = false)
                }
            }
        }
    }
    private val onTouchStart: (Event) -> Unit = { ev ->
        val te = ev as? TouchEvent
        val t = te?.touches?.item(0)
        if (t != null) {
            touchStartX = t.clientX.toDouble()
            touchStartY = t.clientY.toDouble()
            touchStartedInEditor = touchStartY in editorTopCss..editorBottomCss
        } else {
            touchStartedInEditor = false
        }
    }
    private val onTouchEnd: (Event) -> Unit = { ev ->
        val te = ev as? TouchEvent
        val t = te?.changedTouches?.item(0)
        if (touchStartedInEditor && t != null) {
            val dx = t.clientX.toDouble() - touchStartX
            val dy = t.clientY.toDouble() - touchStartY
            // Open/keep soft keyboard on taps (small movement); drags just select without fighting keyboard.
            if (dx * dx + dy * dy <= 144.0) {
                resetSentinel()
                input.focus()
            }
        }
        touchStartedInEditor = false
    }

    init {
        input.addEventListener("compositionstart", onCompositionStart)
        input.addEventListener("compositionend", onCompositionEnd)
        input.addEventListener("input", onInput)
        input.addEventListener("keydown", onKeyDown)
        document.addEventListener("touchstart", onTouchStart, true)
        document.addEventListener("touchend", onTouchEnd, true)
    }

    fun updateEditor(next: CodeEditor) {
        editor = next
    }

    fun blur() {
        input.blur()
    }

    fun dispose() {
        input.removeEventListener("compositionstart", onCompositionStart)
        input.removeEventListener("compositionend", onCompositionEnd)
        input.removeEventListener("input", onInput)
        input.removeEventListener("keydown", onKeyDown)
        document.removeEventListener("touchstart", onTouchStart, true)
        document.removeEventListener("touchend", onTouchEnd, true)
        input.remove()
    }
}

fun main() {
    LanguageModule.install(listOf(KotlinModule))
    val body = checkNotNull(document.body) { "No document body" }
    ComposeViewport(body) {
        var ready by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            for (file in FONT_FILES) {
                fetchBytes("fonts/$file")?.let { WasmBundled.put("fonts/$file", it) }
            }
            CodeThemes.chooseFont("Source Code Pro")
            ready = true
            document.getElementById("loading")?.classList?.add("done")
        }

        CompositionLocalProvider(LocalColors provides DEMO_COLORS) {
            EditorTheme {
                if (ready) {
                    KotlPlayground()
                } else {
                    Box(Modifier.fillMaxSize().background(Color(0xFF14131A)))
                }
            }
        }
    }
}

@Composable
private fun KotlPlayground() {
    var resetKey by remember { mutableStateOf(0) }
    val editor = remember(resetKey) {
        CodeEditor(KotlRunner.DEFAULT_CODE, KotlinLanguage)
    }
    DisposableEffect(editor) {
        onDispose { editor.close() }
    }
    val mobileBridge = remember { MobileKeyboardBridge(editor) }
    mobileBridge.updateEditor(editor)
    DisposableEffect(Unit) {
        onDispose { mobileBridge.dispose() }
    }

    var result by remember { mutableStateOf<KotlRunResult?>(null) }
    var runCount by remember { mutableStateOf(0) }

    fun execute() {
        mobileBridge.blur()
        result = KotlRunner.run(editor.text)
        runCount++
    }

    // Run once on initial load or after reset so visitors immediately see live WebAssembly execution output.
    LaunchedEffect(editor) {
        result = KotlRunner.run(editor.text)
        runCount++
    }

    val theme = Themes.DITTO_DARK
    val codeBg = theme.palette.background
    val colors = Theme.colors
    val density = LocalDensity.current.density
    val editorFont = remember { CodeFont(listOf("Source Code Pro"), size = 13.5f, lineSpacing = 1.48f) }

    BoxWithConstraints(Modifier.fillMaxSize().background(codeBg)) {
        val compact = maxWidth < 480.dp
        val veryCompact = maxWidth < 370.dp

        Column(Modifier.fillMaxSize()) {
            // Top bar: file tab + language badge on left; Reset + Run on right
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .background(colors.header)
                    .padding(horizontal = if (compact) 8.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // File pill
                Row(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(codeBg)
                        .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                        .padding(horizontal = if (compact) 8.dp else 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(colors.accent))
                    Spacer(Modifier.width(6.dp))
                    Label("hello.kotl", style = Theme.type.small, color = colors.text)
                }
                if (!veryCompact) {
                    Spacer(Modifier.width(8.dp))
                    Label("dittoCODE", style = Theme.type.small, color = colors.textMuted)
                }
                Spacer(Modifier.weight(1f))
                if (!compact) {
                    Label("Ctrl+Enter", style = Theme.type.small, color = colors.textMuted)
                    Spacer(Modifier.width(10.dp))
                }
                Button("Reset") {
                    mobileBridge.blur()
                    resetKey++
                }
                Spacer(Modifier.width(6.dp))
                Button("Run", primary = true) {
                    execute()
                }
            }

            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.border))

            // Real dittoCODE editor
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(0.62f)
                    .background(codeBg)
                    .onGloballyPositioned { coords ->
                        val bounds = coords.boundsInWindow()
                        mobileBridge.editorTopCss = (bounds.top / density).toDouble()
                        mobileBridge.editorBottomCss = (bounds.bottom / density).toDouble()
                    },
            ) {
                CodeView(
                    editor = editor,
                    theme = theme,
                    modifier = Modifier.fillMaxSize(),
                    font = editorFont,
                    onKey = { event ->
                        if (event.type == KeyEventType.KeyDown &&
                            (event.isCtrlPressed || event.isMetaPressed) &&
                            event.key == Key.Enter
                        ) {
                            execute()
                            true
                        } else {
                            false
                        }
                    },
                )
            }

            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.border))

            // Console output pane
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(0.38f)
                    .background(Color(0xFF0F0E14)),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(30.dp)
                        .background(colors.panel)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Label("Console", style = Theme.type.small, color = colors.textSecondary)
                    Spacer(Modifier.width(10.dp))
                    val current = result
                    if (current != null) {
                        val statusColor = if (current.error == null) Color(0xFF7EE787) else Color(0xFFFF7B72)
                        val statusText = if (current.error == null) {
                            "OK · ${current.elapsedMillis} ms"
                        } else {
                            "Error · ${current.elapsedMillis} ms"
                        }
                        Label(statusText, style = Theme.type.small, color = statusColor)
                    }
                    Spacer(Modifier.weight(1f))
                    if (runCount > 0) {
                        Button("Clear") {
                            mobileBridge.blur()
                            result = KotlRunResult(output = "", error = null, elapsedMillis = 0L)
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(colors.border))

                val scroll = rememberScrollState()
                SelectionContainer {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(scroll)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        val current = result
                        if (current == null) {
                            Label("Click Run to execute.", style = Theme.type.small, color = colors.textMuted)
                        } else {
                            if (current.output.isNotEmpty()) {
                                androidx.compose.foundation.text.BasicText(
                                    text = current.output.trimEnd('\n'),
                                    style = androidx.compose.ui.text.TextStyle(
                                        color = Color(0xFFE6E4F0),
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp,
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                )
                            }
                            if (current.error != null) {
                                if (current.output.isNotEmpty()) Spacer(Modifier.height(8.dp))
                                androidx.compose.foundation.text.BasicText(
                                    text = current.error,
                                    style = androidx.compose.ui.text.TextStyle(
                                        color = Color(0xFFFF7B72),
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp,
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                )
                            }
                            if (current.output.isEmpty() && current.error == null) {
                                Label("(no output)", style = Theme.type.small, color = colors.textMuted)
                            }
                        }
                    }
                }
            }
        }
    }
}
