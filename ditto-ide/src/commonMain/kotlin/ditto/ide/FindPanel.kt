package ditto.ide

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.Field
import com.isycat.compose.ditto.Edge
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.PanelArea
import com.isycat.compose.ditto.PanelPlaces
import com.isycat.compose.ditto.PanelSpec
import com.isycat.compose.ditto.SearchField
import com.isycat.compose.ditto.Text
import com.isycat.compose.ditto.Tooltip
import com.isycat.compose.ditto.pressable
import ditto.ide.code.FindQuery
import toolkit.text.loc
import toolkit.ui.clearOfNotice

/** How wide the panels that find in a text and filter a table are, and how far they float from its edges. */
val ACTION_PANEL_WIDTH = 340.dp
val ACTION_PANEL_MARGIN = 10.dp

/** What the search of a [FindPanel] came to: how many matches and which ([count]), and what is [wrong] with the query. */
class FindCount(val count: String, val none: Boolean = false, val wrong: String? = null, val working: Boolean = false)

/** Where Find and replace and a table's filters stand: at the view's right at first, and then where they are taken. */
internal val ACTION_PLACES = PanelPlaces(emptyList(), listOf("find", "filter"), emptySet(), mapOf(Edge.Right to ACTION_PANEL_WIDTH))

/**
 * A panel over a view, [modifier] filling it, as the shared column places one: moved by its heading, sized by its edges,
 * closed by its cross, and what else it can do on a right press; the view under it keeps its size. [keys] hears the keys
 * pressed in it.
 */
@Composable
fun ActionPanel(
    key: String, title: String, icon: ImageVector, onClose: () -> Unit, keys: Modifier, modifier: Modifier,
    scrolls: Boolean = true, content: @Composable ColumnScope.() -> Unit,
) {
    PartsBox(modifier) {
        PanelArea(
            ACTION_PLACES, listOf(PanelSpec(key, title, icon, actions = { ClosePanel(onClose) }, scrolls = scrolls, folds = false, content = content)),
            Modifier.clearOfNotice().then(keys), PaddingValues(ACTION_PANEL_MARGIN),
        )
    }
}

/**
 * Find and replace over a text or a table, as a panel that floats at its right: what to look for, with its case, words
 * and regular expression toggles, once something is searched for how many matches and which and the steps between them, [more] of the view's own, and
 * where [replacement] is given, what to put and the two replaces. Each new [opened] gives the search field the keyboard,
 * its text selected to type over. [modifier] fills the view it is over ([ActionPanel]). [onKey] hears every key pressed in it first, but Escape only once no field has used it:
 * a field with something typed takes that back first. Tab goes from the search to the replacement, and Shift+Tab back.
 */
@Composable
fun FindPanel(
    query: FindQuery,
    onQuery: (FindQuery) -> Unit,
    placeholder: String,
    opened: Int,
    count: FindCount,
    onStep: (forward: Boolean) -> Unit,
    onClose: () -> Unit,
    onKey: (KeyEvent) -> Boolean,
    modifier: Modifier = Modifier,
    replacement: String? = null,
    onReplacement: (String) -> Unit = {},
    canReplace: Boolean = false,
    onReplace: () -> Unit = {},
    onReplaceAll: () -> Unit = {},
    replaceTip: String = "Replace the selected match and go to the next".loc,
    replaceAllTip: String = "Replace every match, as one step to undo".loc,
    /** Why the replaces are off, said in place of their tips. */
    replaceOff: String? = null,
    more: @Composable ColumnScope.() -> Unit = {},
) {
    // Read where they show, not here: a letter typed, and what it finds, compose the field and the count again, not the panel.
    val asked = rememberUpdatedState(query)
    val counted = rememberUpdatedState(count)
    FoundPanel(asked, onQuery, placeholder, opened, counted, onStep, onClose, onKey, replacement, onReplacement, canReplace, onReplace, onReplaceAll, replaceOff ?: replaceTip, replaceOff ?: replaceAllTip, more, modifier)
}

@Composable
private fun FoundPanel(
    query: State<FindQuery>, onQuery: (FindQuery) -> Unit, placeholder: String, opened: Int, count: State<FindCount>, onStep: (forward: Boolean) -> Unit, onClose: () -> Unit,
    onKey: (KeyEvent) -> Boolean, replacement: String?, onReplacement: (String) -> Unit, canReplace: Boolean, onReplace: () -> Unit, onReplaceAll: () -> Unit,
    replaceTip: String, replaceAllTip: String, more: @Composable ColumnScope.() -> Unit, modifier: Modifier,
) {
    val search = remember { FocusRequester() }
    val replace = remember { FocusRequester() }
    ActionPanel("find", "Find and replace".loc, DittoIcons.Search, onClose, Modifier.escapesLast(onKey), modifier) {
        Column(Modifier.takesPointer(), Arrangement.spacedBy(Ditto.sizes.gap)) {
        AskedField(query, onQuery, placeholder, opened, count, Modifier.focusRequester(search), replacement?.let { { replace.requestFocus() } })
        CountRow(query, count, onStep)
        WrongText(count)
        more()
        if (replacement != null) {
            LiveField(
                replacement, onReplacement, "Replace".loc,
                Modifier.fillMaxWidth().padding(top = 4.dp).focusRequester(replace).tabsBack { search.requestFocus() }, "Replace".loc, PartIcons.FindReplace,
            )
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(8.dp, Alignment.End)) {
                Tooltip(replaceTip, keys = listOf("Alt", "R")) { Button("Replace".loc, onReplace, enabled = canReplace) }
                Tooltip(replaceAllTip, keys = listOf("Alt", "A")) { Button("Replace all".loc, onReplaceAll, enabled = canReplace) }
            }
        }
        }
    }
}

@Composable
private fun AskedField(
    query: State<FindQuery>, onQuery: (FindQuery) -> Unit, placeholder: String, opened: Int, count: State<FindCount>, modifier: Modifier, onTab: (() -> Unit)?,
) = QueryField(query.value, onQuery, placeholder, opened, count.value.working, modifier, onTab)

/** How many matches and which, and the steps between them, once something is searched for. */
@Composable
private fun CountRow(query: State<FindQuery>, count: State<FindCount>, onStep: (forward: Boolean) -> Unit) {
    val searched by remember(query) { derivedStateOf { query.value.text.isNotEmpty() } }
    if (!searched) return
    Row(Modifier.fillMaxWidth().height(32.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        CountText(count, Modifier.weight(1f))
        IconButton(DittoIcons.KeyboardArrowUp, "Previous occurrence".loc, { onStep(false) }, keys = listOf("Shift", "Enter"))
        IconButton(DittoIcons.KeyboardArrowDown, "Next occurrence".loc, { onStep(true) }, keys = listOf("Enter"))
    }
}

@Composable
private fun CountText(count: State<FindCount>, modifier: Modifier) {
    val now = count.value
    Text(
        if (now.wrong != null) "Bad regex".loc else now.count, modifier, Ditto.type.small,
        if (now.wrong != null || now.none) Ditto.colors.error else Ditto.colors.onSurfaceVariant,
    )
}

@Composable
private fun WrongText(count: State<FindCount>) {
    count.value.wrong?.let { Text(it, style = Ditto.type.small, color = Ditto.colors.error, lines = 3) }
}

/** [content], the standard's parts, in a box placed by [modifier] in what holds it, which the parts' theme would come between. */
@Composable
fun PartsBox(modifier: Modifier, content: @Composable () -> Unit) = Box(modifier) { DittoParts(content) }

/**
 * A field whose [value] is used as it is typed: Escape puts back what it was as the field was entered or last kept, and
 * with nothing typed goes on to what it stands in.
 */
@Composable
internal fun LiveField(value: String, onValue: (String) -> Unit, name: String, modifier: Modifier, placeholder: String, icon: ImageVector? = null) {
    val now = rememberUpdatedState(value)
    var before by remember { mutableStateOf(value) }
    Field(
        value, { before = it; onValue(it) }, name, modifier.onFocusChanged { if (it.hasFocus) before = now.value }, placeholder, icon,
        onDraft = { onValue(it ?: before) }, onEscape = { false },
    )
}

/**
 * Hears keys before what is inside, as [onKey] takes them, but Escape only after it: a field with something typed takes
 * that back, or empties, and only the next Escape reaches [onKey].
 */
internal fun Modifier.escapesLast(onKey: (KeyEvent) -> Boolean): Modifier =
    onPreviewKeyEvent { it.key != Key.Escape && onKey(it) }.onKeyEvent { it.key == Key.Escape && onKey(it) }

/** Shift+Tab goes [back], to the field before. */
internal fun Modifier.tabsBack(back: () -> Unit): Modifier = onPreviewKeyEvent {
    (it.key == Key.Tab && it.isShiftPressed && it.type == KeyEventType.KeyDown).also { tabbed -> if (tabbed) back() }
}

/**
 * The search field of [query] with its toggles; each new [opened] gives it the keyboard, its text selected. Tab goes to
 * the next field where there is one ([onTab]).
 */
@Composable
internal fun QueryField(
    query: FindQuery, onQuery: (FindQuery) -> Unit, placeholder: String, opened: Int, working: Boolean, modifier: Modifier = Modifier, onTab: (() -> Unit)? = null,
) {
    // Read as they are used: what stands round the text is not composed again for a letter typed.
    val asked = rememberUpdatedState(query)
    val change = rememberUpdatedState(onQuery)
    // Made anew each time it is opened, so it holds what is looked for now, all of it selected, wherever the keyboard was.
    key(opened) {
        SearchField(
            query.text, { change.value(asked.value.copy(text = it)) }, placeholder, modifier.fillMaxWidth(), focused = true, working = working,
            onKey = {
                (onTab != null && it.key == Key.Tab && !it.isShiftPressed).also { tabbed -> if (tabbed) onTab?.invoke() }
            },
            // Empty, it has nothing to take back: Escape goes on to what it stands in.
            onEscape = { false },
            trail = { QueryToggles(asked, change) },
        )
    }
}

/** The search field's case, words and regular expression toggles. */
@Composable
private fun RowScope.QueryToggles(asked: State<FindQuery>, change: State<(FindQuery) -> Unit>) {
    val matchCase by remember(asked) { derivedStateOf { asked.value.matchCase } }
    val words by remember(asked) { derivedStateOf { asked.value.words } }
    val regex by remember(asked) { derivedStateOf { asked.value.regex } }
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        LetterToggle("Aa", "Match case".loc, "C", matchCase) { change.value(asked.value.let { it.copy(matchCase = !it.matchCase) }) }
        LetterToggle("W", "Words".loc, "W", words) { change.value(asked.value.let { it.copy(words = !it.words) }) }
        LetterToggle(".*", "Regex".loc, "X", regex) { change.value(asked.value.let { it.copy(regex = !it.regex) }) }
    }
}

/** A toggle in a search field, drawn as [letters], its ground filled while [on]; Alt with [key] turns it too. */
@Composable
private fun LetterToggle(letters: String, name: String, key: String, on: Boolean, onClick: () -> Unit) {
    Tooltip(name, keys = listOf("Alt", key)) {
        Box(
            Modifier.size(20.dp)
                .pressable(RoundedCornerShape(6.dp), role = Role.Checkbox, ground = if (on) Ditto.colors.primaryContainer else Color.Transparent, onClick = onClick)
                .semantics {
                    contentDescription = name
                    selected = on
                },
            Alignment.Center,
        ) { Text(letters, style = Ditto.type.key.copy(fontWeight = FontWeight.SemiBold), color = if (on) Ditto.colors.accentText else Ditto.colors.onSurfaceVariant) }
    }
}

/** The cross at the end of a panel's heading. */
@Composable
fun ClosePanel(onClose: () -> Unit) = IconButton(DittoIcons.Close, "Close".loc, onClose, keys = listOf("Escape"))

/**
 * Keeps presses and the wheel on a panel from what it floats over, whose pointer it does not show either. Moves are
 * left alone: a button gives a click up as one is consumed, and Compose sends one itself during a press that lays the
 * panel out again, as when a field loses the keyboard to it.
 */
fun Modifier.takesPointer(): Modifier = pointerHoverIcon(PointerIcon.Default).pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            when (event.type) {
                PointerEventType.Press, PointerEventType.Release, PointerEventType.Scroll -> event.changes.forEach { it.consume() }
            }
        }
    }
}

/** The Material Symbols these panels show that the standard's own ([DittoIcons]) leave out. */
object PartIcons {
    val FindReplace: ImageVector by lazy { DittoIcons.symbol("M440-740q-70 0-127 39t-80 103q-4 11-15 16.5t-22 2.5q-12-3-18.5-13.5T175-615q29-83 101.5-134T440-800q65 0 121.5 30t98.5 81v-81q0-13 8.5-21.5T690-800q13 0 21.5 8.5T720-770v168q0 13-8.5 21.5T690-572H522q-13 0-21.5-8.5T492-602q0-13 8.5-21.5T522-632h104q-32-48-80.5-78T440-740Zm0 499q-65 0-122.5-27T220-346v76q0 13-8.5 21.5T190-240q-13 0-21.5-8.5T160-270v-168q0-13 8.5-21.5T190-468h168q13 0 21.5 8.5T388-438q0 13-8.5 21.5T358-408H249q33 48 83 77.5T440-301q67 0 121-37.5t80-98.5q5-12 15.5-19.5T680-461q13 3 19.5 14t1.5 23q-8 21-19.5 40.5T656-347l163 163q9 9 9 21t-9 21q-9 9-21.5 9t-21.5-9L613-304q-37 31-81 47t-92 16Z") }
    val Filter: ImageVector by lazy { DittoIcons.symbol("M440-160q-17 0-28.5-11.5T400-200v-240L161-745q-14-17-4-36t31-19h584q21 0 31 19t-4 36L560-440v240q0 17-11.5 28.5T520-160h-80Zm40-276 240-304H240l240 304Zm0 0Z") }
    val Columns: ImageVector by lazy { DittoIcons.symbol("M120-260v-440q0-24.75 17.63-42.38Q155.25-760 180-760h600q24.75 0 42.38 17.62Q840-724.75 840-700v440q0 24.75-17.62 42.37Q804.75-200 780-200H180q-24.75 0-42.37-17.63Q120-235.25 120-260Zm60 0h160v-440H180v440Zm220 0h160v-440H400v440Zm220 0h160v-440H620v440Z") }
    val HeaderRow: ImageVector by lazy { DittoIcons.symbol("M780-180v-157H180v157h600Zm0-217v-166H180v166h600Zm0-226v-157H180v157h600ZM180-120q-24 0-42-18t-18-42v-600q0-24 18-42t42-18h600q24 0 42 18t18 42v600q0 24-18 42t-42 18H180Z") }
    val Save: ImageVector by lazy { DittoIcons.symbol("M180-120q-24 0-42-18t-18-42v-600q0-24 18-42t42-18h478q12.44 0 23.72 5T701-822l121 121q8 8 13 19.28 5 11.28 5 23.72v478q0 24-18 42t-42 18H180Zm600-536L656-780H180v600h600v-476ZM553.5-275.26q30.5-30.27 30.5-73.5 0-43.24-30.26-73.74-30.27-30.5-73.5-30.5-43.24 0-73.74 30.26-30.5 30.27-30.5 73.5 0 43.24 30.26 73.74 30.27 30.5 73.5 30.5 43.24 0 73.74-30.26ZM263-584h298q12.75 0 21.38-8.63Q591-601.25 591-614v-83q0-12.75-8.62-21.38Q573.75-727 561-727H263q-12.75 0-21.37 8.62Q233-709.75 233-697v83q0 12.75 8.63 21.37Q250.25-584 263-584Zm-83-72v476-600 124Z") }
}
