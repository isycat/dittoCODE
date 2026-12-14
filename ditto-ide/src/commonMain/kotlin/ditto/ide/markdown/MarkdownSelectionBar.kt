package ditto.ide.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import toolkit.text.loc
import toolkit.ui.EditorPopup
import toolkit.ui.Icon
import toolkit.ui.Label
import toolkit.ui.MenuItem
import toolkit.ui.PopupMenu
import toolkit.ui.Tip
import toolkit.ui.popupShadow
import toolkit.ui.rememberHover
import toolkit.ui.Icons
import toolkit.ui.IconButton
import toolkit.ui.Metrics
import toolkit.ui.Theme

/** The icons of the selection bar's buttons that the icon set has none for, drawn as the set's are. */
internal object MarkdownIcons {
    val Bold = Icons.line("M7 4.5h6a3.4 3.4 0 0 1 0 6.8H7z", "M7 11.3h7.2a3.6 3.6 0 0 1 0 7.2H7z")
    val Italic = Icons.line("M10 4.5h7", "M7 19.5h7", "M14.6 4.5l-5.2 15")
    val Strikethrough = Icons.line("M4 12h16", "M16.6 7.4C16 5.7 14.2 4.5 12 4.5c-2.5 0-4.2 1.3-4.2 3.1 0 1.1.6 2 1.8 2.6", "M7.4 16.6c.7 1.8 2.5 2.9 4.7 2.9 2.7 0 4.3-1.3 4.3-3.2 0-.9-.4-1.6-1.2-2.1")
    val Heading = Icons.line("M6 4.5v15", "M18 4.5v15", "M6 12h12")
    val Quote = Icons.line("M5 5v14", "M10 8h9", "M10 12h9", "M10 16h6")
    val Bullets = Icons.line("M9.5 6h10.5", "M9.5 12h10.5", "M9.5 18h10.5", "M4.5 6h.01", "M4.5 12h.01", "M4.5 18h.01")
    val Numbers = Icons.line("M10 6h10", "M10 12h10", "M10 18h10", "M4 4.8l1.4-.8v4.5", "M4 11.2h2.6L4 14.6h2.8", "M4 16.6h2.6v1.2H5.2h1.4v1.4H4")
    val Underline = Icons.line("M7 4.5v7a5 5 0 0 0 10 0v-7", "M5 20h14")
    val TextSize = Icons.line("M4 7V5h10v2", "M9 5v13", "M7 18h4", "M15 11h5", "M17.5 11v7", "M16 18h3")
    val Emoji = Icons.line("M12 3.5a8.5 8.5 0 1 0 0 17 8.5 8.5 0 0 0 0-17z", "M8.5 14c.8 1.4 2 2.1 3.5 2.1s2.7-.7 3.5-2.1", "M9 9.8h.01", "M15 9.8h.01")
    val Task = Icons.line("M4 4.5h6v6H4z", "M5.3 7.6l1.2 1.2 2-2.3", "M13 7.5h7", "M4 13.5h6v6H4z", "M13 16.5h7")
}

private val TEXT_SIZES = listOf(
    MarkdownAction.PARAGRAPH to 0, MarkdownAction.HEADING_1 to 1, MarkdownAction.HEADING_2 to 2, MarkdownAction.HEADING_3 to 3,
    MarkdownAction.HEADING_4 to 4, MarkdownAction.HEADING_5 to 5, MarkdownAction.HEADING_6 to 6,
)

private val LISTS = listOf(
    MarkdownAction.BULLETS to MarkdownIcons.Bullets, MarkdownAction.NUMBERS to MarkdownIcons.Numbers, MarkdownAction.TASK to MarkdownIcons.Task,
)

private val MARKS = listOf(
    MarkdownAction.BOLD to MarkdownIcons.Bold, MarkdownAction.ITALIC to MarkdownIcons.Italic, MarkdownAction.UNDERLINE to MarkdownIcons.Underline,
    MarkdownAction.STRIKETHROUGH to MarkdownIcons.Strikethrough, MarkdownAction.CODE to Icons.Code,
)

/** Which of the bar's menus a key or a click has open. */
enum class BarMenu { EMOJI, SIZE, LIST }

/**
 * What the bar of a document shows beyond its text: whether Alt is held, which makes each button show its key, and
 * which menu is open, which keys open as well as clicks. Kept with the document, since the keys come from outside the bar.
 */
class MarkdownBarState(private val alt: () -> Boolean) {
    val altHeld: Boolean get() = alt()
    var menu by mutableStateOf<BarMenu?>(null)

    /** Whether the bar is up for [editor]: one selection, with text in it, in a text that can be edited. */
    fun shows(editor: CodeEditor): Boolean = !editor.readOnly && editor.selections.size == 1 && !editor.primary.empty
}

/** A bar button's [letter] at the bottom left of its icon while Alt is held. */
@Composable
private fun Keyed(state: MarkdownBarState, letter: String?, content: @Composable () -> Unit) {
    Box {
        content()
        if (state.altHeld && letter != null) {
            Label(
                letter.uppercase(),
                Modifier.align(androidx.compose.ui.Alignment.BottomStart).padding(start = 1.dp)
                    .background(Theme.colors.panelRaised, RoundedCornerShape(2.dp)).padding(horizontal = 2.dp),
                style = Theme.type.small, color = Theme.colors.accent,
            )
        }
    }
}

/**
 * A row of icon buttons over the text selected, one for each formatting action a Markdown tab has, as Typora and
 * Notion show one. Drawn in the editor's own window, above the selection's first line, or under its last where there
 * is no room above; [keys] gives the keys an action has, which its tooltip shows, and [barKeys] the Alt key a button
 * has by its id while the bar is up, which holding Alt shows. [focus] is given the keyboard back after a press, so
 * typing goes on where it was.
 */
@Composable
fun MarkdownSelectionBar(
    editor: CodeEditor, layout: CodeLayoutInfo, focus: FocusRequester, state: MarkdownBarState, barKeys: (String) -> String?,
    keys: (MarkdownAction) -> String?,
) {
    if (!state.shows(editor)) return
    val selection = editor.primary
    val start = layout.caretRect(selection.start)
    val end = layout.caretRect(selection.end)
    // Out of sight: scrolled away with its text.
    if (end.bottom < 0f || start.top > layout.visibleHeight) return
    var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    val above = start.top - size.height - gap
    val y = if (above >= 0f) above else end.bottom + gap
    val colors = Theme.colors
    Row(
        Modifier.offset { IntOffset(start.left.toInt().coerceAtLeast(gap), y.toInt()) }
            .onSizeChanged { size = it }
            .testTag("selection bar")
            .background(colors.panelRaised, RoundedCornerShape(Metrics.radius))
            .border(1.dp, colors.borderStrong, RoundedCornerShape(Metrics.radius))
            .padding(horizontal = 3.dp, vertical = 2.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        fun done() {
            state.menu = null
            runCatching { focus.requestFocus() }
        }
        fun keyed(action: MarkdownAction) = keys(action).let { if (it == null) action.title.loc else "{command} ({keys})".loc("command" to action.title.loc, "keys" to it) }
        fun letter(id: String): String? = barKeys(id)?.substringAfterLast('+')
        // A row of a menu shows the Alt key while Alt is held, as the buttons do, and its usual keys otherwise.
        fun shortcut(action: MarkdownAction) = if (state.altHeld) barKeys(action.id) ?: keys(action) else keys(action)
        @Composable fun divider() = Box(Modifier.padding(horizontal = 3.dp).width(1.dp).height(16.dp).background(colors.border))
        Keyed(state, letter("emoji")) {
            BarMenu(MarkdownIcons.Emoji, "Emoji".loc, open = state.menu == BarMenu.EMOJI, toggle = { state.menu = if (state.menu == BarMenu.EMOJI) null else BarMenu.EMOJI }) {
                EmojiGrid({ state.menu = null }) { emoji ->
                    MarkdownEdits.insert(editor, emoji)
                    done()
                }
            }
        }
        divider()
        val level = MarkdownEdits.headingLevel(editor)
        Keyed(state, letter("text-size")) {
            BarMenu(MarkdownIcons.TextSize, "Text size".loc, open = state.menu == BarMenu.SIZE, toggle = { state.menu = if (state.menu == BarMenu.SIZE) null else BarMenu.SIZE }) {
                PopupMenu(
                    TEXT_SIZES.map { (action, n) -> MenuItem(action.title.loc, shortcut(action), checked = n == level) { MarkdownEdits.perform(editor, action).also { done() } } },
                    onDismiss = { state.menu = null }, minWidth = 170.dp, below = true,
                )
            }
        }
        divider()
        for ((action, icon) in MARKS) Keyed(state, letter(action.id)) {
            IconButton(icon, keyed(action), size = 26.dp) {
                MarkdownEdits.perform(editor, action)
                done()
            }
        }
        divider()
        val list = MarkdownEdits.listKind(editor)
        Keyed(state, letter("list")) {
            BarMenu(
                LISTS.firstOrNull { it.first == list }?.second ?: MarkdownIcons.Bullets, "List".loc, active = list != null,
                open = state.menu == BarMenu.LIST, toggle = { state.menu = if (state.menu == BarMenu.LIST) null else BarMenu.LIST },
            ) {
                PopupMenu(
                    LISTS.map { (action, _) -> MenuItem(action.title.loc, shortcut(action), checked = action == list) { MarkdownEdits.perform(editor, action).also { done() } } },
                    onDismiss = { state.menu = null }, minWidth = 170.dp, below = true,
                )
            }
        }
        Keyed(state, letter(MarkdownAction.QUOTE.id)) {
            IconButton(MarkdownIcons.Quote, keyed(MarkdownAction.QUOTE), size = 26.dp) {
                MarkdownEdits.perform(editor, MarkdownAction.QUOTE)
                done()
            }
        }
        divider()
        Keyed(state, letter(MarkdownAction.LINK.id)) {
            IconButton(Icons.Link, keyed(MarkdownAction.LINK), size = 26.dp) {
                MarkdownEdits.perform(editor, MarkdownAction.LINK)
                done()
            }
        }
    }
}

/** A bar button that opens [popup] under it, a chevron beside its icon; [active] shows it as a toggle in effect. */
@Composable
private fun BarMenu(icon: ImageVector, tooltip: String, open: Boolean, toggle: () -> Unit, active: Boolean = false, popup: @Composable () -> Unit) {
    val colors = Theme.colors
    val hover = rememberHover()
    Box {
        Tip(tooltip) {
            Row(
                Modifier.height(26.dp).clip(RoundedCornerShape(Metrics.radius))
                    .background(if (active || open) colors.selection else if (hover.hovered) colors.hover else Color.Transparent)
                    .hoverable(hover.source).clickable(hover.source, indication = null, onClick = toggle)
                    .pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = tooltip }.padding(horizontal = 4.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Icon(icon, size = Metrics.iconSize, tint = if (active) colors.accent else if (hover.hovered || open) colors.text else colors.textSecondary)
                Icon(Icons.ChevronDown, size = 10.dp, tint = colors.textMuted)
            }
        }
        if (open) popup()
    }
}

private val EMOJI = listOf(
    "\uD83D\uDE00", "\uD83D\uDE03", "\uD83D\uDE04", "\uD83D\uDE01", "\uD83D\uDE06", "\uD83D\uDE05", "\uD83D\uDE02", "\uD83D\uDE42",
    "\uD83D\uDE09", "\uD83D\uDE0A", "\uD83D\uDE0D", "\uD83D\uDE18", "\uD83D\uDE0E", "\uD83E\uDD14", "\uD83D\uDE10", "\uD83D\uDE2E",
    "\uD83D\uDE22", "\uD83D\uDE2D", "\uD83D\uDE20", "\uD83D\uDE31", "\uD83D\uDE34", "\uD83E\uDD73", "\uD83D\uDC4D", "\uD83D\uDC4E",
    "\uD83D\uDC4F", "\uD83D\uDE4F", "\uD83D\uDCAA", "\uD83D\uDC4B", "\u2764\uFE0F", "\uD83D\uDC94", "\u2728", "\uD83D\uDD25",
    "\uD83C\uDF89", "\uD83D\uDCA1", "\u2705", "\u274C", "\u26A0\uFE0F", "\u2753", "\u2757", "\uD83D\uDE80",
    "\uD83D\uDC1B", "\uD83D\uDD27", "\uD83D\uDCDD", "\uD83D\uDCCC", "\uD83D\uDD0D", "\uD83C\uDFAE", "\uD83C\uDF1F", "\uD83D\uDC40",
)

/** A grid of common emoji under the bar's emoji button, one picked given to [onPick]. */
@Composable
private fun EmojiGrid(close: () -> Unit, onPick: (String) -> Unit) {
    val colors = Theme.colors
    val shape = RoundedCornerShape(Metrics.radius)
    EditorPopup(onDismissRequest = close, below = true, focusable = true) {
        Column(Modifier.popupShadow(10.dp).clip(shape).background(colors.panelRaised).border(1.dp, colors.borderStrong, shape).padding(6.dp)) {
            for (row in EMOJI.chunked(8)) {
                Row {
                    for (emoji in row) {
                        val hover = rememberHover()
                        Box(
                            Modifier.size(30.dp).clip(shape).background(if (hover.hovered) colors.hover else Color.Transparent)
                                .hoverable(hover.source).clickable(hover.source, indication = null) { onPick(emoji) }.testTag("emoji $emoji"),
                            contentAlignment = androidx.compose.ui.Alignment.Center,
                        ) { Label(emoji, style = Theme.type.body) }
                    }
                }
            }
        }
    }
}
