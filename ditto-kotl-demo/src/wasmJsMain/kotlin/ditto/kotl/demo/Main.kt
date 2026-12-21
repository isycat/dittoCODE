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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.ComposeViewport
import ditto.ide.EmbeddedCodeView
import ditto.ide.LanguageModule
import ditto.ide.WasmBundled
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeFont
import ditto.ide.code.CodeTheme
import ditto.ide.code.CodeThemes
import ditto.ide.code.JetBrainsSchemes
import ditto.ide.code.Themes
import ditto.ide.code.kotlin.KotlIntelligence
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.modules.KotlinModule
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.await
import kotlin.js.js
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.get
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

private val THEME_FILES = listOf(
    "themes/isycat.icls",
    "schemes/Darcula.xml",
    "schemes/Darcula_Kotlin.xml",
    "schemes/IntelliJComposeColorSchemeDarcula.xml",
    "schemes/YAMLDarcula.xml",
    "schemes/MarkdownDarcula.xml",
    "schemes/MarkdownDefault.xml",
    "schemes/RustDarcula.xml",
)

private suspend fun fetchBytes(url: String): ByteArray? = runCatching {
    val response: Response = window.fetch(url).await()
    if (!response.ok) return null
    val buffer: ArrayBuffer = response.arrayBuffer().await()
    val view = Int8Array(buffer)
    ByteArray(view.length) { i -> view[i] }
}.getOrNull()

private fun holdBrowserPage(): Unit = js(
    """{
        if (typeof window !== 'undefined') {
            window.addEventListener('wheel', function(event) {
                event.deltaMode;
                if (event.ctrlKey && event.cancelable) event.preventDefault();
            }, { capture: true, passive: false });
            window.addEventListener('mousedown', function(event) {
                if (event.button === 1) event.preventDefault();
            }, { capture: true });
        }
    }""",
)

fun main() {
    holdBrowserPage()
    LanguageModule.install(listOf(KotlinModule))
    val body = checkNotNull(document.body) { "No document body" }
    ComposeViewport(body) {
        var ready by remember { mutableStateOf(false) }
        var isycatTheme by remember { mutableStateOf(Themes.DITTO_DARK) }

        LaunchedEffect(Unit) {
            for (file in FONT_FILES) {
                fetchBytes("fonts/$file")?.let { WasmBundled.put("fonts/$file", it) }
            }
            for (file in THEME_FILES) {
                fetchBytes(file)?.let { WasmBundled.put(file, it) }
            }
            CodeThemes.chooseFont("Source Code Pro")
            runCatching {
                val icls = WasmBundled.get("themes/isycat.icls")?.decodeToString()
                if (icls != null) {
                    JetBrainsSchemes.load(
                        icls,
                        "isycat.icls",
                        CodeFont(listOf("Source Code Pro"), size = 13.5f, lineSpacing = 1.48f),
                    )
                } else null
            }.getOrNull()?.let { isycatTheme = it }
            ready = true
            document.getElementById("loading")?.classList?.add("done")
        }

        CompositionLocalProvider(LocalColors provides DEMO_COLORS) {
            EditorTheme {
                if (ready) {
                    KotlPlayground(isycatTheme)
                } else {
                    Box(Modifier.fillMaxSize().background(Color(0xFF14131A)))
                }
            }
        }
    }
}

@Composable
private fun KotlPlayground(theme: CodeTheme) {
    var resetKey by remember { mutableStateOf(0) }
    val editor = remember(resetKey) {
        CodeEditor(KotlRunner.DEFAULT_CODE, KotlinLanguage)
    }
    val intelligence = remember { KotlIntelligence("hello.kotl") }
    val focusManager = LocalFocusManager.current
    DisposableEffect(editor) {
        onDispose { editor.close() }
    }

    var result by remember { mutableStateOf<KotlRunResult?>(null) }
    var runCount by remember { mutableStateOf(0) }

    fun execute() {
        focusManager.clearFocus()
        result = KotlRunner.run(editor.text)
        runCount++
    }

    val codeBg = theme.palette.background
    val colors = Theme.colors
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
                    Label("Ctrl+Space · Ctrl+Enter", style = Theme.type.small, color = colors.textMuted)
                    Spacer(Modifier.width(10.dp))
                }
                Button("Reset") {
                    focusManager.clearFocus()
                    result = null
                    runCount = 0
                    resetKey++
                }
                Spacer(Modifier.width(6.dp))
                Button("Run", primary = true) {
                    execute()
                }
            }

            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.border))

            // Standard embeddable dittoCODE editor with central mobile touch/IME and live kotl intelligence.
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(0.62f)
                    .background(codeBg),
            ) {
                EmbeddedCodeView(
                    editor = editor,
                    theme = theme,
                    modifier = Modifier.fillMaxSize(),
                    font = editorFont,
                    intelligence = intelligence,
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
                            focusManager.clearFocus()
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
