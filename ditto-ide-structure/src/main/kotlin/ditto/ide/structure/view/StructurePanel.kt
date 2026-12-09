package ditto.ide.structure.view

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.isycat.editormodule.extension.EditorPanel
import com.isycat.editormodule.extension.PanelPlace
import com.isycat.editormodule.extension.PanelSide
import ditto.ide.structure.StructureNode
import ditto.ide.structure.StructureVisibility
import ditto.ide.structure.StructuredText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import toolkit.files.Preferences
import toolkit.text.loc
import toolkit.ui.Icon
import toolkit.ui.IconButton
import toolkit.ui.Icons
import toolkit.ui.Label
import toolkit.ui.MenuItem
import toolkit.ui.PopupMenu
import toolkit.ui.TextInput
import toolkit.ui.Theme
import toolkit.ui.awaitPress
import toolkit.ui.rememberHover

/**
 * The outline of the document in front ([StructuredText]), docked at the left beside the files, as IntelliJ's
 * Structure and VS Code's Outline show it (docs/structure.md): its nodes as a tree, the one round the caret chosen as
 * the caret moves, a click going to a node's name, a filter typed at its top, three orders, and each node's problems.
 */
object StructurePanel : EditorPanel<PanelPlace> {
    override val id = "STRUCTURE"
    override val title = "Structure"
    override val icon = Icons.Hierarchy
    override val side = PanelSide.LEFT

    /** The choices kept for the next start, one for every document. */
    internal val choices by lazy { StructureChoices() }

    @Composable
    override fun Content(place: PanelPlace, modifier: Modifier) {
        val document = place.front as? StructuredText
        Box(modifier.fillMaxSize().background(Theme.colors.panel)) {
            if (document == null || document.provider == null) {
                Label("No structure for this document".loc, Modifier.padding(12.dp), style = Theme.type.small, color = Theme.colors.textMuted)
            } else {
                Outline(document)
            }
        }
    }
}

/** Sort order and following the caret, as last chosen. */
internal class StructureChoices(private val kept: Preferences? = Preferences.shared()) {
    var sort: StructureSort by mutableStateOf(kept?.read(SORT)?.let { name -> StructureSort.entries.firstOrNull { it.name == name.trim() } } ?: StructureSort.POSITION)
        private set
    var follow: Boolean by mutableStateOf(kept?.read(FOLLOW)?.trim() != "false")
        private set

    fun sortBy(order: StructureSort) {
        sort = order
        kept?.write(SORT, order.name)
    }

    fun follow(on: Boolean) {
        follow = on
        kept?.write(FOLLOW, on.toString())
    }

    private companion object {
        const val SORT = "structure-sort"
        const val FOLLOW = "structure-follow-caret"
    }
}

@Composable
private fun Outline(document: StructuredText) {
    val choices = StructurePanel.choices
    val colors = Theme.colors
    // The last outline read stays shown while the next is read, so typing never blanks it.
    var nodes by remember(document) { mutableStateOf<List<StructureNode>?>(null) }
    var expansion by remember(document) { mutableStateOf(Expansion()) }
    var chosen by remember(document) { mutableStateOf<String?>(null) }
    var filter by remember(document) { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val keys = remember { FocusRequester() }
    val field = remember { FocusRequester() }

    LaunchedEffect(document) {
        var first = true
        snapshotFlow { document.provider to document.revision }.collectLatest { (provider, _) ->
            if (provider == null) return@collectLatest
            // Read again once the typing pauses, as fold regions are, so a parse runs for a pause, not for every key.
            if (!first) delay(READ_PAUSE_MILLIS)
            first = false
            val text = document.textSnapshot()
            val name = document.name
            try {
                nodes = withContext(Dispatchers.Default) { provider.structure(text, name) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // A reader that fails on this text leaves the outline as it last read, as folding keeps its regions.
                java.util.logging.Logger.getLogger("ditto.ide").warning("Could not read the structure of $name: $failure")
            }
        }
    }
    val outline = nodes ?: return
    val problems = document.problems
    val rows = remember(outline, expansion, choices.sort, filter, problems) { StructureTree.rows(outline, expansion, choices.sort, filter, problems) }

    // The node round the caret, chosen and shown as the caret moves, its parents opened.
    // Keyed on the caret alone: a new outline from typing does not reopen what was closed.
    LaunchedEffect(document, choices.follow) {
        if (!choices.follow) return@LaunchedEffect
        snapshotFlow { document.caretOffset to (nodes != null) }.distinctUntilChanged().collectLatest { (caret, _) ->
            val outline = nodes ?: return@collectLatest
            // Outside every node, none is chosen, so the one chosen always holds the caret.
            val path = StructureTree.pathAt(outline, caret) ?: return@collectLatest run { chosen = null }
            var opened = expansion
            path.dropLast(1).forEachIndexed { level, above -> opened = opened.open(above, level) }
            expansion = opened
            chosen = path.last()
            val index = StructureTree.rows(outline, opened, choices.sort, filter).indexOfFirst { it.path == chosen }
            if (index >= 0) {
                val shown = list.layoutInfo.visibleItemsInfo
                if (shown.none { it.index == index } || shown.last().index == index) list.scrollToItem((index - 3).coerceAtLeast(0))
            }
        }
    }

    fun goTo(row: StructureRow, focus: Boolean) {
        chosen = row.path
        document.goTo(row.node, focus)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextInput(
                filter, onCommit = { filter = it }, Modifier.weight(1f), placeholder = "Filter".loc, live = true, focusRequester = field,
                leading = { Icon(Icons.Search, size = 12.dp, tint = colors.textMuted) },
                onEscape = { filter = ""; keys.requestFocus() },
            )
            Spacer(Modifier.width(2.dp))
            IconButton(Icons.Focus, "Follow the caret".loc, selected = choices.follow) { choices.follow(!choices.follow) }
            Box {
                IconButton(Icons.More, "Sort and expand".loc, selected = menu) { menu = true }
                if (menu) PopupMenu(
                    listOf(
                        MenuItem("Sort by position".loc, checked = choices.sort == StructureSort.POSITION) { choices.sortBy(StructureSort.POSITION) },
                        MenuItem("Sort by name".loc, checked = choices.sort == StructureSort.NAME) { choices.sortBy(StructureSort.NAME) },
                        MenuItem("Sort by kind".loc, checked = choices.sort == StructureSort.KIND) { choices.sortBy(StructureSort.KIND) },
                        MenuItem.SEPARATOR,
                        MenuItem("Expand all".loc) { expansion = Expansion.ALL },
                        MenuItem("Collapse all".loc) { expansion = Expansion.NONE },
                    ),
                    onDismiss = { menu = false }, below = true,
                )
            }
        }
        if (rows.isEmpty()) {
            Label(if (filter.isNotBlank()) "Nothing matches".loc else "Nothing to outline".loc, Modifier.padding(12.dp), style = Theme.type.small, color = colors.textMuted)
            return@Column
        }
        LazyColumn(
            Modifier.fillMaxSize().focusRequester(keys).focusable().onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val at = rows.indexOfFirst { it.path == chosen }
                val row = rows.getOrNull(at)
                when (event.key) {
                    Key.DirectionDown -> rows.getOrNull(at + 1)?.let { goTo(it, focus = false) }
                    Key.DirectionUp -> rows.getOrNull((if (at < 0) rows.size else at) - 1)?.let { goTo(it, focus = false) }
                    Key.DirectionRight -> if (row != null && row.hasChildren && !row.open) expansion = expansion.open(row.path, row.level)
                        else rows.getOrNull(at + 1)?.takeIf { row != null && it.parent == row.path }?.let { goTo(it, focus = false) }
                    Key.DirectionLeft -> if (row != null && row.open) expansion = expansion.close(row.path, row.level)
                        else rows.firstOrNull { it.path == row?.parent }?.let { goTo(it, focus = false) }
                    Key.Enter, Key.NumPadEnter -> row?.let { goTo(it, focus = true) }
                    Key.Escape -> if (filter.isNotEmpty()) filter = "" else return@onPreviewKeyEvent false
                    else -> {
                        // A letter typed over the tree filters it, as VS Code's filter on type does.
                        val char = event.utf16CodePoint
                        if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed || char < 0x20 || char == 0x7F) return@onPreviewKeyEvent false
                        filter += char.toChar()
                        field.requestFocus()
                    }
                }
                true
            },
            state = list,
        ) {
            itemsIndexed(rows, key = { _, row -> row.path }) { _, row ->
                StructureRowView(
                    row, row.path == chosen,
                    onToggle = { expansion = if (row.open) expansion.close(row.path, row.level) else expansion.open(row.path, row.level) },
                    onClick = { twice -> keys.requestFocus(); goTo(row, focus = twice) },
                )
            }
        }
    }
}

@Composable
private fun StructureRowView(row: StructureRow, chosen: Boolean, onToggle: () -> Unit, onClick: (twice: Boolean) -> Unit) {
    val colors = Theme.colors
    // The row as it is now, for the pointer's handlers, which outlive a recomposition.
    val toggle by rememberUpdatedState(onToggle)
    val click by rememberUpdatedState(onClick)
    val children by rememberUpdatedState(row.hasChildren)
    val hover = rememberHover()
    var last by remember { mutableStateOf(0L) }
    Row(
        Modifier.fillMaxWidth().height(22.dp)
            .background(if (chosen) colors.selection else if (hover.hovered) colors.hover else Color.Transparent)
            .hoverable(hover.source)
            .pointerInput(row.path) {
                awaitEachGesture {
                    val (event, down) = awaitPress()
                    if (!event.buttons.isPrimaryPressed) return@awaitEachGesture
                    down.consume()
                    val now = down.uptimeMillis
                    val twice = now - last < DOUBLE_CLICK_MS
                    last = if (twice) 0L else now
                    click(twice)
                }
            }
            .padding(start = (6 + row.level * 14).dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.width(14.dp).pointerInput(row.path) {
                awaitEachGesture {
                    val (_, down) = awaitPress()
                    if (children) { down.consume(); toggle() }
                }
            },
        ) {
            if (row.hasChildren) Icon(if (row.open) Icons.ChevronDown else Icons.ChevronRight, size = 12.dp, tint = colors.textMuted)
        }
        val kind = row.node.kind
        Box(Modifier.size(16.dp)) {
            Box(Modifier.size(16.dp).clip(RoundedCornerShape(3.dp)).background(kind.tint.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Label(kind.mark, style = Theme.type.small, color = kind.tint)
            }
            // Who sees it, at the mark's corner, as IntelliJ's visibility marks: private red, protected amber, internal blue.
            val seen = when (row.node.visibility) {
                StructureVisibility.PRIVATE -> colors.error
                StructureVisibility.PROTECTED -> colors.warning
                StructureVisibility.INTERNAL -> colors.accent
                else -> null
            }
            if (seen != null) Box(Modifier.align(Alignment.BottomEnd).size(6.dp).clip(androidx.compose.foundation.shape.CircleShape).background(colors.panel).padding(1.dp).clip(androidx.compose.foundation.shape.CircleShape).background(seen))
        }
        Spacer(Modifier.width(6.dp))
        val tone = when {
            row.errors > 0 -> colors.error
            row.warnings > 0 -> colors.warning
            else -> colors.text
        }
        val name = remember(row.node.name, row.matched.contentHashCode(), tone, colors.accent) {
            buildAnnotatedString {
                append(row.node.name)
                for (i in row.matched) addStyle(SpanStyle(color = colors.accent, fontWeight = FontWeight.Bold), i, i + 1)
            }
        }
        BasicText(name, style = Theme.type.body.copy(color = tone), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (row.node.detail.isNotEmpty()) {
            Spacer(Modifier.width(6.dp))
            Label(row.node.detail, Modifier.weight(1f, fill = false), style = Theme.type.small, color = colors.textMuted)
        }
        // A closed node says how many problems it holds, as IntelliJ's project view marks a file's.
        if (row.hasChildren && !row.open && (row.errors > 0 || row.warnings > 0)) {
            Spacer(Modifier.weight(1f))
            val count = buildAnnotatedString {
                if (row.errors > 0) withStyle(SpanStyle(color = colors.error)) { append(row.errors.toString()) }
                if (row.errors > 0 && row.warnings > 0) append(" ")
                if (row.warnings > 0) withStyle(SpanStyle(color = colors.warning)) { append(row.warnings.toString()) }
            }
            BasicText(count, style = Theme.type.small, maxLines = 1)
        }
    }
}

private const val DOUBLE_CLICK_MS = 400L

/** How long typing pauses before the outline is read again: the code view's wait before its fold regions (FOLD_PAUSE_MILLIS). */
private const val READ_PAUSE_MILLIS = 300L
