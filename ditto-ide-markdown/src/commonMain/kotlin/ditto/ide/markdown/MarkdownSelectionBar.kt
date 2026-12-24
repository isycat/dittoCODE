package ditto.ide.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.Floating
import com.isycat.compose.ditto.FloatingContent
import com.isycat.compose.ditto.Icon
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.Keycap
import com.isycat.compose.ditto.Menu
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.Text
import com.isycat.compose.ditto.floating
import com.isycat.compose.ditto.pressable
import ditto.ide.DittoParts
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeLayoutInfo
import toolkit.text.loc
import toolkit.ui.EditorPopup

/** The icons of the selection bar the shared set has none for, from the same Material Symbols (rounded, weight 400; Apache License 2.0). */
internal object MarkdownIcons {
    val Bold by lazy { DittoIcons.symbol("M335-200q-25 0-42.5-17.5T275-260v-440q0-25 17.5-42.5T335-760h168q66 0 114.5 42T666-612q0 38-21 70t-56 49v6q43 14 69.5 50t26.5 81q0 68-52.5 112T510-200H335Zm26-76h144q38 0 66-25t28-63q0-37-28-62t-66-25H361v175Zm0-247h136q35 0 60.5-23t25.5-58q0-35-25.5-58.5T497-686H361v163Z") }
    val Italic by lazy { DittoIcons.symbol("M264-199q-16.8 0-28.4-11.64-11.6-11.64-11.6-28.5t11.6-28.36Q247.2-279 264-279h94l139-409H378q-16.8 0-28.4-11.64-11.6-11.64-11.6-28.5t11.6-28.36Q361.2-768 378-768h300q16.8 0 28.4 11.64 11.6 11.64 11.6 28.5t-11.6 28.36Q694.8-688 678-688h-94L445-279h119q16.8 0 28.4 11.64 11.6 11.64 11.6 28.5t-11.6 28.36Q580.8-199 564-199H264Z") }
    val Underline by lazy { DittoIcons.symbol("M230-140q-13 0-21.5-8.5T200-170q0-13 8.5-21.5T230-200h500q13 0 21.5 8.5T760-170q0 13-8.5 21.5T730-140H230Zm93.5-198.5Q267-397 267-497v-302q0-17 12.5-29t29.5-12q17 0 29 12t12 29v302q0 63 34 101t96 38q62 0 96-38t34-101v-302q0-17 12.5-29t29.5-12q17 0 29 12t12 29v302q0 100-56.5 158.5T480-280q-100 0-156.5-58.5Z") }
    val Strikethrough by lazy { DittoIcons.symbol("M504-160q-67 0-125-31t-93-88q-7-12-2.5-25t17.5-20q14-8 29.5-3.5T356-309q26 35 65 54t83 19q46 0 80-28t34-72q0-12-3-24t-7-24q-5-15 2-28.5t22-18.5q14-5 27.5 2.5T679-407q7 17 11 35t4 36q0 75-56.5 125.5T504-160ZM110-490q-13 0-21.5-8.5T80-520q0-13 8.5-21.5T110-550h740q13 0 21.5 8.5T880-520q0 13-8.5 21.5T850-490H110Zm218-120q-15 0-26-11t-11-26q0-70 55-114.5T474-806q48 0 92 18.5t74 55.5q9 11 6.5 25.5T632-684q-13 10-29 8t-27-14q-20-20-46.5-30T474-730q-42 0-74.5 22.5T365-647q0 15-11 26t-26 11Z") }
    val Emoji by lazy { DittoIcons.symbol("M626-533q22.5 0 38.25-15.5T680-587q0-23-15.75-38.5T626-641q-22.5 0-38.25 15.5T572-587q0 23 15.75 38.5T626-533Zm-292 0q22.5 0 38.25-15.5T388-587q0-23-15.75-38.5T334-641q-22.5 0-38.25 15.5T280-587q0 23 15.75 38.5T334-533Zm-10 421.5Q251-143 197-197t-85.5-127Q80-397 80-480t31.5-156Q143-709 197-763t127-85.5Q397-880 480-880t156 31.5Q709-817 763-763t85.5 127Q880-563 880-480t-31.5 156Q817-251 763-197t-127 85.5Q563-80 480-80t-156-31.5ZM480-480Zm241 241q99-99 99-241t-99-241q-99-99-241-99t-241 99q-99 99-99 241t99 241q99 99 241 99t241-99Zm-241.5-22q57.5 0 106-26t78.5-72.4q6-11.6-.75-22.6-6.75-11-20.25-11H316.92q-13.92 0-20.42 11-6.5 11-.5 22.6 30 46.4 78.5 72.4 48.5 26 105 26Z") }
    val TextSize by lazy { DittoIcons.symbol("M430-700H250q-20.83 0-35.42-14.62Q200-729.24 200-750.12q0-20.88 14.58-35.38Q229.17-800 250-800h460q20.83 0 35.42 14.62Q760-770.76 760-749.88q0 20.88-14.58 35.38Q730.83-700 710-700H530v490q0 20.83-14.62 35.42Q500.76-160 479.88-160q-20.88 0-35.38-14.58Q430-189.17 430-210v-490Z") }
    val Bullets by lazy { DittoIcons.symbol("M407-198q-12.75 0-21.37-8.68-8.63-8.67-8.63-21.5 0-12.82 8.63-21.32 8.62-8.5 21.37-8.5h403q12.75 0 21.38 8.68 8.62 8.67 8.62 21.5 0 12.82-8.62 21.32-8.63 8.5-21.38 8.5H407Zm0-252q-12.75 0-21.37-8.68-8.63-8.67-8.63-21.5 0-12.82 8.63-21.32 8.62-8.5 21.37-8.5h403q12.75 0 21.38 8.68 8.62 8.67 8.62 21.5 0 12.82-8.62 21.32-8.63 8.5-21.38 8.5H407Zm0-253q-12.75 0-21.37-8.68-8.63-8.67-8.63-21.5 0-12.82 8.63-21.32 8.62-8.5 21.37-8.5h403q12.75 0 21.38 8.68 8.62 8.67 8.62 21.5 0 12.82-8.62 21.32-8.63 8.5-21.38 8.5H407ZM189-161q-28.05 0-48.02-19Q121-199 121-227.5t19.5-48q19.5-19.5 48-19.5t47.5 19.98q19 19.97 19 48.02 0 27.23-19.39 46.61Q216.23-161 189-161Zm0-252q-28.05 0-48.02-19.5Q121-452 121-480t19.98-47.5Q160.95-547 189-547q27.23 0 46.61 19.5Q255-508 255-480t-19.39 47.5Q216.23-413 189-413Zm-48.5-272.5Q121-705 121-733t19.5-47.5Q160-800 188-800t47.5 19.5Q255-761 255-733t-19.5 47.5Q216-666 188-666t-47.5-19.5Z") }
    val Numbers by lazy { DittoIcons.symbol("M150-80q-13 0-21.5-8.5T120-110q0-13 8.5-21.5T150-140h70v-30h-30q-13 0-21.5-8.5T160-200q0-13 8.5-21.5T190-230h30v-30h-70q-13 0-21.5-8.5T120-290q0-13 8.5-21.5T150-320h90q17 0 28.5 11.5T280-280v40q0 17-11.5 28.5T240-200q17 0 28.5 11.5T280-160v40q0 17-11.5 28.5T240-80h-90Zm-7-280q-9 0-16-7t-7-16v-87q0-17 11.5-28.5T160-510h60v-30h-70q-13 0-21.5-8.5T120-570q0-13 8.5-21.5T150-600h90q17 0 28.5 11.5T280-560v70q0 17-11.5 28.5T240-450h-60v30h70q13 0 21.5 8.5T280-390q0 13-8.5 21.5T250-360H143Zm45.5-288.5Q180-657 180-670v-150h-30q-13 0-21.5-8.5T120-850q0-13 8.5-21.5T150-880h68q9 0 15.5 6.5T240-858v188q0 13-8.5 21.5T210-640q-13 0-21.5-8.5ZM399-209q-12.75 0-21.37-8.68-8.63-8.67-8.63-21.5 0-12.82 8.63-21.32 8.62-8.5 21.37-8.5h411q12.75 0 21.38 8.68 8.62 8.67 8.62 21.5 0 12.82-8.62 21.32-8.63 8.5-21.38 8.5H399Zm0-243q-12.75 0-21.37-8.68-8.63-8.67-8.63-21.5 0-12.82 8.63-21.32 8.62-8.5 21.37-8.5h411q12.75 0 21.38 8.68 8.62 8.67 8.62 21.5 0 12.82-8.62 21.32-8.63 8.5-21.38 8.5H399Zm0-243q-12.75 0-21.37-8.68-8.63-8.67-8.63-21.5 0-12.82 8.63-21.32 8.62-8.5 21.37-8.5h411q12.75 0 21.38 8.68 8.62 8.67 8.62 21.5 0 12.82-8.62 21.32-8.63 8.5-21.38 8.5H399Z") }
    val Task by lazy { DittoIcons.symbol("m419-407-98-98q-9-9-21.5-8.5T278-504q-9 9-9 21.5t9 21.5l120 119q9 9 21 9t21-9l247-247q9-9 9-21.5t-9-21.5q-9-9-21.5-9t-21.5 9L419-407ZM180-120q-24 0-42-18t-18-42v-600q0-24 18-42t42-18h600q24 0 42 18t18 42v600q0 24-18 42t-42 18H180Zm0-60h600v-600H180v600Zm0-600v600-600Z") }
    val Quote by lazy { DittoIcons.symbol("m275-287 67-115q-5 1-11 1.5t-11 .5q-66 0-113-47t-47-113q0-66 47-113t113-47q66 0 113 47t47 113q0 21-5.5 41T458-480L329-255q-4 8-11.5 11.5T302-240q-18 0-27-15.5t0-31.5Zm360 0 67-115q-5 1-11 1.5t-11 .5q-66 0-113-47t-47-113q0-66 47-113t113-47q66 0 113 47t47 113q0 21-5.5 41T818-480L689-255q-4 8-11.5 11.5T662-240q-18 0-27-15.5t0-31.5ZM376.5-503.5Q400-527 400-560t-23.5-56.5Q353-640 320-640t-56.5 23.5Q240-593 240-560t23.5 56.5Q287-480 320-480t56.5-23.5Zm360 0Q760-527 760-560t-23.5-56.5Q713-640 680-640t-56.5 23.5Q600-593 600-560t23.5 56.5Q647-480 680-480t56.5-23.5ZM680-560Zm-360 0Z") }
}

private val TEXT_SIZES = listOf(
    MarkdownAction.HEADING_1 to 1, MarkdownAction.HEADING_2 to 2, MarkdownAction.HEADING_3 to 3, MarkdownAction.HEADING_4 to 4,
    MarkdownAction.HEADING_5 to 5, MarkdownAction.HEADING_6 to 6, MarkdownAction.PARAGRAPH to 0,
)

private val LISTS = listOf(
    MarkdownAction.BULLETS to MarkdownIcons.Bullets, MarkdownAction.NUMBERS to MarkdownIcons.Numbers, MarkdownAction.TASK to MarkdownIcons.Task,
)

private val BUTTONS = listOf(
    MarkdownAction.BOLD to MarkdownIcons.Bold, MarkdownAction.ITALIC to MarkdownIcons.Italic, MarkdownAction.UNDERLINE to MarkdownIcons.Underline,
    MarkdownAction.STRIKETHROUGH to MarkdownIcons.Strikethrough, MarkdownAction.CODE to DittoIcons.Code, MarkdownAction.LINK to DittoIcons.Link,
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

/** A bar button's [letter] at its bottom left while Alt is held. */
@Composable
private fun Keyed(state: MarkdownBarState, letter: String?, content: @Composable () -> Unit) {
    Box {
        content()
        if (state.altHeld && letter != null) Keycap(letter.uppercase(), Modifier.align(Alignment.BottomStart).offset(x = (-4).dp, y = 6.dp))
    }
}

/**
 * The bar over the text selected, a button for each formatting action a Markdown tab has, as Typora and Notion show
 * one: the design's floating bar. Drawn in the editor's own window, above the selection's first line, or under its last
 * where there is no room above; [keys] gives the keys an action has, which its tooltip shows, and [barKeys] the Alt key a
 * button has by its id while the bar is up, which holding Alt shows. [focus] is given the keyboard back after a press, so
 * typing goes on where it was.
 */
@Composable
fun MarkdownSelectionBar(
    editor: CodeEditor, layout: CodeLayoutInfo, focus: FocusRequester, state: MarkdownBarState, barKeys: (String) -> String?,
    keys: (MarkdownAction) -> String?,
) {
    if (!state.shows(editor)) return
    val selection = editor.primary
    // Asked again a frame after the text or the selection changed: its lines lie where they now are only once drawn.
    var drawn by remember { mutableIntStateOf(0) }
    LaunchedEffect(editor.revision, selection) {
        withFrameNanos { }
        drawn++
    }
    drawn
    val start = layout.caretRect(selection.start)
    val end = layout.caretRect(selection.end)
    // Out of sight: scrolled away with its text.
    if (end.bottom < 0f || start.top > layout.visibleHeight) return
    var size by remember { mutableStateOf(IntSize.Zero) }
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    val above = start.top - size.height - gap
    val y = if (above >= 0f) above else end.bottom + gap
    fun done() {
        state.menu = null
        runCatching { focus.requestFocus() }
    }
    fun perform(action: MarkdownAction) {
        MarkdownEdits.perform(editor, action)
        done()
    }
    fun toggle(menu: BarMenu) {
        state.menu = if (state.menu == menu) null else menu
    }
    fun letter(id: String): String? = barKeys(id)?.substringAfterLast('+')
    // A row of a menu shows the Alt key while Alt is held, as the buttons do, and its usual keys otherwise.
    fun row(action: MarkdownAction, checked: Boolean, icon: ImageVector? = null) =
        MenuItem(action.title.loc, icon, (if (state.altHeld) barKeys(action.id) else null) ?: keys(action).orEmpty(), checked) { perform(action) }
    Box(Modifier.offset { IntOffset(start.left.toInt().coerceAtLeast(gap), y.toInt()) }.onSizeChanged { size = it }) {
        DittoParts {
            Row(
                Modifier.testTag("selection bar").floating(Floating.Bar).height(46.dp).padding(horizontal = 6.dp),
                Arrangement.spacedBy(2.dp), Alignment.CenterVertically,
            ) {
                FloatingContent {
                    for ((action, icon) in BUTTONS) Keyed(state, letter(action.id)) {
                        IconButton(icon, action.title.loc, { perform(action) }, keys = keys(action)?.split(BETWEEN_KEYS).orEmpty())
                    }
                    Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(20.dp).background(Ditto.colors.outlineVariant))
                    Keyed(state, letter("emoji")) {
                        MenuButton(MarkdownIcons.Emoji, "Emoji".loc, { toggle(BarMenu.EMOJI) }, open = state.menu == BarMenu.EMOJI)
                        if (state.menu == BarMenu.EMOJI) EmojiGrid({ state.menu = null }) { emoji ->
                            MarkdownEdits.insert(editor, emoji)
                            done()
                        }
                    }
                    Keyed(state, letter("text-size")) {
                        MenuButton(MarkdownIcons.TextSize, "Text size".loc, { toggle(BarMenu.SIZE) }, open = state.menu == BarMenu.SIZE)
                        if (state.menu == BarMenu.SIZE) {
                            val level = MarkdownEdits.headingLevel(editor)
                            Menu({ state.menu = null }, least = 160.dp) { TEXT_SIZES.map { (action, n) -> row(action, checked = n == level) } }
                        }
                    }
                    val list = MarkdownEdits.listKind(editor)
                    Keyed(state, letter("list")) {
                        val icon = LISTS.firstOrNull { it.first == list }?.second ?: MarkdownIcons.Bullets
                        MenuButton(icon, "List".loc, { toggle(BarMenu.LIST) }, open = state.menu == BarMenu.LIST, on = list != null)
                        if (state.menu == BarMenu.LIST) Menu({ state.menu = null }, least = 160.dp) {
                            LISTS.map { (action, icon) -> row(action, checked = action == list, icon) } + row(MarkdownAction.QUOTE, checked = false, MarkdownIcons.Quote)
                        }
                    }
                }
            }
        }
    }
}

/** What parts the keys of one shortcut, as Ctrl+B; the last + of Ctrl++ is a key. */
private val BETWEEN_KEYS = Regex("\\+(?=.)")

/** A bar button that opens a menu, by its [name]; [on] where what the menu chooses is in effect. */
@Composable
private fun MenuButton(icon: ImageVector, name: String, onClick: () -> Unit, open: Boolean, on: Boolean = false) {
    val colors = Ditto.colors
    val ink = if (on) colors.accentText else colors.onSurface
    Row(
        Modifier.semantics { contentDescription = name }.height(26.dp)
            .pressable(RoundedCornerShape(5.dp), ground = if (on) colors.primaryContainer else if (open) colors.surfaceHigh else Color.Transparent, onClick = onClick)
            .padding(start = 8.dp, end = 6.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        Icon(icon, null, size = 16.dp, tint = ink)
        Text(name, style = Ditto.type.label.copy(fontSize = 12.sp, lineHeight = 16.sp), color = ink)
        Icon(DittoIcons.KeyboardArrowDown, null, size = 12.dp, tint = ink)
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
    EditorPopup(onDismissRequest = close, below = true, focusable = true) {
        DittoParts {
            // Clear of the popup's edges, which cut its line and its shadow.
            Column(Modifier.padding(8.dp).floating(Floating.Menu).padding(10.dp), Arrangement.spacedBy(2.dp)) {
                FloatingContent {
                    for (row in EMOJI.chunked(8)) Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        for (emoji in row) Box(
                            Modifier.testTag("emoji $emoji").size(32.dp).pressable(RoundedCornerShape(8.dp)) { onPick(emoji) }, Alignment.Center,
                        ) { Text(emoji, style = Ditto.type.body.copy(fontSize = 18.sp, lineHeight = 24.sp)) }
                    }
                }
            }
        }
    }
}
