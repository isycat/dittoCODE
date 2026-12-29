package ditto.ide

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Checkbox
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.Floating
import com.isycat.compose.ditto.FloatingContent
import com.isycat.compose.ditto.Icon
import com.isycat.compose.ditto.ScrollHints
import com.isycat.compose.ditto.SearchField
import com.isycat.compose.ditto.Text
import com.isycat.compose.ditto.floating
import com.isycat.compose.ditto.matched
import com.isycat.compose.ditto.pressable
import com.isycat.compose.ditto.reveal
import ditto.ide.code.FileLanguages
import ditto.ide.code.Language
import toolkit.files.FilePath
import toolkit.text.loc
import toolkit.ui.EditorPopup
import toolkit.ui.Label
import toolkit.ui.ListChoice
import toolkit.ui.Shape
import toolkit.ui.Theme
import toolkit.ui.matchScore
import toolkit.ui.middleButtonAutoScroll
import toolkit.ui.rememberHover

/** One entry of the language picker: a language to read the file in, or, for a null [language], auto detect. */
class LanguageOption(val language: Language?, val title: String, val detail: String)

/**
 * The language picker's entries for [query]: auto detect first, saying what it reads the file in ([detects]), then
 * every language the code editor knows by its name, as VS Code's Select Language Mode lists them. Typed, they match by
 * name, by id (`yaml`), by extension (`yml`) or by file name (`Makefile`), best first, as quick search ranks ([matchScore]).
 */
fun languageOptions(query: String, detects: String): List<LanguageOption> {
    val auto = LanguageOption(null, "Auto detect".loc, detects)
    val languages = Language.all.sortedBy { it.displayName.lowercase() }.map { language ->
        LanguageOption(language, language.displayName, (language.fileNames + language.extensions.map { ".$it" }).joinToString(", "))
    }
    if (query.isBlank()) return listOf(auto) + languages
    fun score(option: LanguageOption): Int? {
        val language = option.language
        val words = if (language == null) listOf(option.title) else listOf(language.displayName, language.id) + language.extensions + language.fileNames
        return words.mapNotNull { matchScore(query, it) }.maxOrNull()
    }
    return (listOf(auto) + languages).mapNotNull { option -> score(option)?.let { option to it } }.sortedByDescending { it.second }.map { it.first }
}

/**
 * The status pill's language: the language [file] is read in, which a click turns into [LanguagePicker]. [label] is
 * what it shows; [chosen] says whether the file's language was set by hand.
 */
@Composable
fun LanguageStatus(label: String, current: Language, chosen: Boolean, file: FilePath, onChoose: (Language?, Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val hover = rememberHover()
    Box {
        Label(
            label,
            Modifier.clip(Shape).background(if (hover.hovered || open) Theme.colors.fieldHover else Color.Transparent)
                .hoverable(hover.source).clickable(hover.source, indication = null) { open = true }.pointerHoverIcon(PointerIcon.Hand)
                .padding(horizontal = 5.dp, vertical = 1.dp),
            style = Theme.type.small, color = if (hover.hovered || open) Theme.colors.text else Theme.colors.textSecondary,
        )
        if (open) LanguagePicker(current, chosen, file, onPick = { language, everyFile ->
            open = false
            onChoose(language, everyFile)
        }, onDismiss = { open = false })
    }
}

/**
 * Chooses the language [file] is read in: a search over [languageOptions], the file's language ticked and chosen as it
 * opens (auto detect where it was not [chosen] by hand). Below, "Every .conf file" chooses for every file with its
 * extension instead, as VS Code's file associations, ticked as it opens where that is what the file is read by. Up and
 * Down move the choice, Enter or a click picks it, Alt+E turns "every file" on and off, Escape empties the search, then
 * closes.
 */
@Composable
fun LanguagePicker(current: Language, chosen: Boolean, file: FilePath, onPick: (Language?, Boolean) -> Unit, onDismiss: () -> Unit) {
    val languages = FileLanguages.shared
    val name = file.name
    val extension = remember(name) { FileLanguages.extensionOf(name) }
    val associated = extension?.let(languages::associated)
    var everyFile by remember { mutableStateOf(!chosen && associated != null) }
    var query by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    val byName = Language.forFile(name)
    val detects = when {
        everyFile -> "by their name: ${byName.displayName}"
        associated != null -> "as every .$extension file: ${associated.displayName}"
        else -> "by its name: ${byName.displayName}"
    }
    val shown = remember(query, detects) { languageOptions(query, detects) }
    fun isCurrent(option: LanguageOption) = when {
        everyFile -> option.language === associated
        chosen -> option.language === current
        else -> option.language == null
    }
    val row = remember { ListChoice(shown.indexOfFirst(::isCurrent).coerceAtLeast(0)) }
    val at = row.index.coerceIn(0, maxOf(0, shown.lastIndex))
    val density = LocalDensity.current
    LaunchedEffect(row.stepped) { if (row.stepped == 0) list.scrollToItem(maxOf(0, row.index - ROWS_ABOVE)) else list.reveal(row.index, density) }
    EditorPopup(onDismissRequest = onDismiss, below = true, focusable = true) {
        DittoParts {
            FloatingContent {
                Column(
                    Modifier.padding(4.dp).floating(Floating.Menu).width(360.dp).heightIn(max = 390.dp).padding(4.dp)
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when {
                                event.key == Key.DirectionDown -> true.also { if (shown.isNotEmpty()) row.step((at + 1) % shown.size) }
                                event.key == Key.DirectionUp -> true.also { if (shown.isNotEmpty()) row.step((at - 1 + shown.size) % shown.size) }
                                event.key == Key.Enter || event.key == Key.NumPadEnter -> true.also { shown.getOrNull(at)?.let { onPick(it.language, everyFile) } }
                                event.key == Key.E && event.isAltPressed && extension != null -> true.also { everyFile = !everyFile }
                                // With something typed, Escape is the search field's, which empties.
                                event.key == Key.Escape && query.isEmpty() -> true.also { onDismiss() }
                                else -> false
                            }
                        },
                ) {
                    SearchField(
                        query, {
                            query = it
                            row.step(0)
                        },
                        if (everyFile) "Select the language of every .{extension} file".loc("extension" to extension) else "Select the file's language".loc,
                        Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, end = 4.dp, bottom = 8.dp), focused = true,
                    )
                    ScrollHints(list, Modifier.weight(1f, fill = false)) {
                        LazyColumn(Modifier.fillMaxWidth().middleButtonAutoScroll(list), state = list) {
                            itemsIndexed(shown, key = { _, option -> option.language?.id ?: "" }) { index, option ->
                                LanguageRow(option, query, current = isCurrent(option), chosen = index == at, onPoint = { row.point(index) }) { onPick(option.language, everyFile) }
                            }
                        }
                    }
                    if (shown.isEmpty()) Text("No language matches “{query}”".loc("query" to query.trim()), Modifier.padding(horizontal = 12.dp, vertical = 7.dp), color = Ditto.colors.onSurfaceVariant)
                    if (extension != null) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp).height(1.dp).background(Ditto.colors.outlineVariant))
                        Row(
                            Modifier.fillMaxWidth().height(32.dp).pressable(ROW) { everyFile = !everyFile }.padding(horizontal = 10.dp),
                            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
                        ) {
                            val every = "Every .{extension} file".loc("extension" to extension)
                            Checkbox(everyFile, { everyFile = it }, every)
                            Text(every, Modifier.weight(1f))
                            Text("Alt+E", style = Ditto.type.caption, color = Ditto.colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** How many rows show above the file's language as the picker opens. */
private const val ROWS_ABOVE = 3

private val ROW = RoundedCornerShape(12.dp)

/** One language in the picker: a check where it is the file's, its name with the letters [query] matched in bold, and its extensions. */
@Composable
private fun LanguageRow(option: LanguageOption, query: String, current: Boolean, chosen: Boolean, onPoint: () -> Unit, onClick: () -> Unit) {
    val colors = Ditto.colors
    val ink = if (chosen) colors.onPrimaryContainer else colors.onSurface
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    LaunchedEffect(hovered) { if (hovered) onPoint() }
    Row(
        Modifier.fillMaxWidth().height(Ditto.sizes.menuRow).clip(ROW).background(if (chosen) colors.primaryContainer else Color.Transparent)
            .hoverable(source).clickable(source, indication = null, onClick = onClick).pointerHoverIcon(PointerIcon.Hand).padding(horizontal = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        if (current) Icon(DittoIcons.Check, null, size = Ditto.sizes.smallIcon, tint = ink)
        val title = remember(option.title, query, colors.primary) {
            val matched = matched(option.title, query).orEmpty().toSet()
            buildAnnotatedString {
                option.title.forEachIndexed { index, char ->
                    if (index in matched) pushStyle(SpanStyle(color = colors.primary, fontWeight = FontWeight.Bold))
                    append(char)
                    if (index in matched) pop()
                }
            }
        }
        Text(title, color = ink)
        Text(option.detail, Modifier.weight(1f).padding(start = 12.dp), Ditto.type.small, if (chosen) ink else colors.onSurfaceVariant, align = TextAlign.End)
    }
}
