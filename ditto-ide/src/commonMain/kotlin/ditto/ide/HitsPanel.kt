package ditto.ide

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Panel
import com.isycat.compose.ditto.PropertyRows
import com.isycat.compose.ditto.ScrollHints
import com.isycat.compose.ditto.Text
import com.isycat.compose.ditto.middleScroll
import ditto.ide.code.CodeColours
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeThemes
import ditto.ide.code.CodeView
import ditto.ide.code.FileLanguages
import ditto.ide.code.FoundMatches
import ditto.ide.code.ProjectFind
import toolkit.files.FilePath
import toolkit.ui.EditorPopup

private val WIDTH = 480.dp

/** The part of a [HitsPanel] under its fields that its list may take, the file under it having the rest. */
private const val LIST_SHARE = 0.45f

/**
 * [content] floating at the right of the place this is drawn in, as high as the place, while [shown]: it takes the keyboard,
 * and a click outside it closes it ([onDismiss]). [onLeft] is told where it begins in the window, null once it goes.
 */
@Composable
internal fun HitsPopup(shown: Boolean, onLeft: (Float?) -> Unit, onDismiss: () -> Unit, onKey: (KeyEvent) -> Boolean, content: @Composable (Modifier) -> Unit) {
    var place by remember { mutableStateOf(IntSize.Zero) }
    var right by remember { mutableStateOf(0f) }
    Spacer(Modifier.size(0.dp).onGloballyPositioned { at -> at.parentLayoutCoordinates?.let { place = it.size; right = it.boundsInRoot().right } })
    if (!shown || place == IntSize.Zero) return
    val density = LocalDensity.current
    val margin = with(density) { ACTION_PANEL_MARGIN.roundToPx() }
    val left = right - margin - with(density) { minOf(WIDTH.roundToPx(), place.width - 2 * margin) }
    SideEffect { onLeft(left) }
    DisposableEffect(Unit) { onDispose { onLeft(null) } }
    EditorPopup(
        onDismissRequest = onDismiss, alignment = Alignment.TopEnd, offset = IntOffset(-margin, margin), focusable = true, onPreviewKeyEvent = onKey,
    ) {
        val size = with(density) { minOf(WIDTH.roundToPx(), place.width - 2 * margin) to place.height - 2 * margin }
        content(with(LocalDensity.current) { Modifier.width(size.first.coerceAtLeast(0).toDp()).heightIn(max = size.second.coerceAtLeast(0).toDp()) })
    }
}

/**
 * Places found in the project's files: [head] (what they were looked for by), how many ([count]), each one's line and
 * file, and the [chosen] one in its file below, in the text [textOf] gives. A click on one chooses it and a double click
 * opens it, or with [openOnClick] a click opens it.
 */
@Composable
internal fun HitsPanel(
    title: String,
    icon: ImageVector?,
    count: String,
    wrong: Boolean,
    hits: List<ProjectFind.Hit>,
    root: FilePath,
    chosen: Int,
    onChoose: (Int) -> Unit,
    onOpen: (ProjectFind.Hit) -> Unit,
    onClose: () -> Unit,
    textOf: (FilePath) -> String?,
    modifier: Modifier,
    openOnClick: Boolean = false,
    head: @Composable ColumnScope.() -> Unit = {},
) = DittoParts {
    Panel(title, modifier, icon, actions = { ClosePanel(onClose) }, scrolls = false) {
        PropertyRows(Modifier.fillMaxWidth().padding(horizontal = Ditto.sizes.padding)) {
            head()
            Text(count, Modifier.padding(vertical = 4.dp), Ditto.type.caption, if (wrong) Ditto.colors.error else Ditto.colors.onSurfaceVariant, lines = 3)
        }
        // As tall as its place with something to show, else no taller than what it says.
        if (hits.isNotEmpty()) BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val most = maxHeight * LIST_SHARE
            Column(Modifier.fillMaxSize()) {
                val list = rememberLazyListState()
                LaunchedEffect(chosen, hits) { if (hits.isNotEmpty()) list.scrollToItem((chosen - 2).coerceAtLeast(0)) }
                ScrollHints(list, Modifier.fillMaxWidth().heightIn(max = most).padding(horizontal = 6.dp, vertical = 6.dp)) {
                    LazyColumn(Modifier.fillMaxWidth().middleScroll(list), list, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        itemsIndexed(hits) { index, hit ->
                            HitRow(hit, root, index == chosen, index == 0, index == hits.lastIndex, { onChoose(index) }, openOnClick) { onOpen(hit) }
                        }
                    }
                }
                hits.getOrNull(chosen)?.let { hit ->
                    val text = remember(hit.file, hits) { textOf(hit.file) ?: hit.lineText }
                    HitPreview(hit, text, hits, root, Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
    }
}

/** One place found: its line, what was found in it marked, and its file and line number under it. */
@Composable
private fun HitRow(hit: ProjectFind.Hit, root: FilePath, chosen: Boolean, first: Boolean, last: Boolean, onChoose: () -> Unit, openOnClick: Boolean, onOpen: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val top = if (first || chosen) 12.dp else 4.dp
    val bottom = if (last || chosen) 12.dp else 4.dp
    Column(
        Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(top, top, bottom, bottom))
            .background(if (chosen) Ditto.colors.secondaryContainer else Ditto.raised)
            .indication(source, LocalIndication.current).hoverable(source)
            .pointerInput(hit, openOnClick) {
                if (openOnClick) detectTapGestures(onTap = { onOpen() }) else detectTapGestures(onDoubleTap = { onOpen() }, onTap = { onChoose() })
            }.semantics { selected = chosen }.padding(horizontal = 12.dp),
        Arrangement.Center,
    ) {
        val ink = if (chosen) Ditto.colors.onSecondaryContainer else Ditto.colors.onSurface
        Text(line(hit, Ditto.colors.primaryContainer), style = Ditto.type.code.copy(fontSize = 12.sp, lineHeight = 17.sp), color = ink)
        val file = relativePath(hit.file, root).substringAfterLast('/')
        Text("$file ${hit.line + 1}", style = Ditto.type.caption, color = if (chosen) ink else Ditto.colors.onSurfaceVariant)
    }
}

/**
 * [hit]'s line without its indent, in its language's colours where the code's theme is a dark one, as the panel is, and
 * what was found in it on [ground].
 */
@Composable
private fun line(hit: ProjectFind.Hit, ground: Color): AnnotatedString {
    val theme = CodeThemes.current
    val shown = hit.lineText.trimStart()
    val indent = hit.lineText.length - shown.length
    val from = (hit.column - indent).coerceIn(0, shown.length)
    val to = (from + (hit.end - hit.start)).coerceAtMost(shown.length)
    // Of a very long line, the start is all that shows.
    val end = shown.length.coerceAtMost(maxOf(to, LONGEST).coerceAtMost(2 * LONGEST))
    val coloured = CodeColours.remembered(shown.substring(0, end), if (theme.dark) FileLanguages.shared.languageOf(hit.file) else null, theme)
    return remember(coloured, from, to, ground) {
        buildAnnotatedString {
            append(coloured)
            if (from < end) addStyle(SpanStyle(background = ground), from, to.coerceAtMost(end))
        }
    }
}

private const val LONGEST = 400

/** The place [hit] in its file holding [text], read only, the file's others among [hits] shown too, scrolled to it. */
@Composable
private fun HitPreview(hit: ProjectFind.Hit, text: String, hits: List<ProjectFind.Hit>, root: FilePath, modifier: Modifier) {
    val editor = remember(hit.file, text) { CodeEditor(text, FileLanguages.shared.languageOf(hit.file), readOnly = true) }
    DisposableEffect(editor) { onDispose { editor.close() } }
    LaunchedEffect(editor, hit) {
        val inFile = hits.filter { it.file == hit.file }
        val length = editor.buffer.offsetOf(editor.buffer.end)
        if (inFile.all { it.end <= length }) {
            editor.showFound(FoundMatches(inFile.map { it.start }.toIntArray(), inFile.map { it.end }.toIntArray(), inFile.indexOf(hit), editor.revision))
            editor.selectOne(editor.buffer.placeOf(hit.start), editor.buffer.placeOf(hit.end))
            editor.reveal(centre = true)
        }
    }
    Column(modifier) {
        Text(relativePath(hit.file, root), Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 6.dp), Ditto.type.caption, Ditto.colors.onSurfaceVariant)
        CodeView(editor, CodeThemes.current, Modifier.fillMaxWidth().fillMaxHeight())
    }
}

/** [file] from [root], `/` between names and `..` for each name it lies outside [root]; where they share no root, [file] whole. */
internal fun relativePath(file: FilePath, root: FilePath): String {
    if (file.root != root.root) return displayPath(file)
    val from = root.names
    val to = file.names
    var common = 0
    while (common < from.size && common < to.size && from[common] == to[common]) common++
    return (List(from.size - common) { ".." } + to.drop(common)).joinToString("/")
}
