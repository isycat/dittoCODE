package ditto.ide

import toolkit.ui.middleButtonAutoScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ditto.ide.code.FileLanguages
import ditto.ide.code.Language
import toolkit.text.loc
import toolkit.ui.AutoFocus
import toolkit.ui.Checkbox
import toolkit.ui.EditorPopup
import toolkit.ui.Icon
import toolkit.ui.Icons
import toolkit.ui.KeepChoiceInView
import toolkit.ui.Label
import toolkit.ui.ListChoice
import toolkit.ui.SearchField
import toolkit.ui.Separator
import toolkit.ui.Shape
import toolkit.ui.Theme
import toolkit.ui.matchPositions
import toolkit.ui.matchScore
import toolkit.ui.popupShadow
import toolkit.ui.rememberHover
import toolkit.files.FilePath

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
 * The status bar's language: the language [file] is read in, which a click turns into [LanguagePicker]. [label] is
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
            style = Theme.type.small, color = if (hover.hovered || open) Theme.colors.text else Theme.colors.textMuted,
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
 * Down move the choice, Enter or a click picks it, Alt+E turns "every file" on and off, Escape closes.
 */
@Composable
fun LanguagePicker(current: Language, chosen: Boolean, file: FilePath, onPick: (Language?, Boolean) -> Unit, onDismiss: () -> Unit) {
    val languages = FileLanguages.shared
    val name = file.name
    val extension = remember(name) { FileLanguages.extensionOf(name) }
    val associated = extension?.let(languages::associated)
    var everyFile by remember { mutableStateOf(!chosen && associated != null) }
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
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
    KeepChoiceInView(list, row)
    EditorPopup(onDismissRequest = onDismiss, below = true, focusable = true) {
        Column(
            Modifier.width(320.dp).heightIn(max = 390.dp).popupShadow(10.dp).clip(Shape).background(Theme.colors.panelRaised)
                .border(1.dp, Theme.colors.borderStrong, Shape).padding(6.dp)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        event.key == Key.DirectionDown -> true.also { if (shown.isNotEmpty()) row.step((at + 1) % shown.size) }
                        event.key == Key.DirectionUp -> true.also { if (shown.isNotEmpty()) row.step((at - 1 + shown.size) % shown.size) }
                        event.key == Key.Enter || event.key == Key.NumPadEnter -> true.also { shown.getOrNull(at)?.let { onPick(it.language, everyFile) } }
                        event.key == Key.E && event.isAltPressed && extension != null -> true.also { everyFile = !everyFile }
                        else -> false
                    }
                },
        ) {
            SearchField(
                query, {
                    query = it
                    row.step(0)
                },
                Modifier.fillMaxWidth(), placeholder = if (everyFile) "Select the language of every .{extension} file".loc("extension" to extension) else "Select the file's language".loc,
                focusRequester = focus, onEscape = onDismiss,
            )
            AutoFocus(focus)
            Spacer(Modifier.height(6.dp))
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).middleButtonAutoScroll(list), state = list) {
                itemsIndexed(shown, key = { _, option -> option.language?.id ?: "" }) { index, option ->
                    LanguageRow(option, query, current = isCurrent(option), chosen = index == at, onPoint = { row.point(index) }) { onPick(option.language, everyFile) }
                }
            }
            if (shown.isEmpty()) Label("No language matches “{query}”".loc("query" to query.trim()), Modifier.padding(6.dp), style = Theme.type.small, color = Theme.colors.textMuted)
            if (extension != null) {
                Separator(Modifier.padding(vertical = 4.dp))
                Row(
                    Modifier.fillMaxWidth().height(26.dp).clip(Shape).clickable { everyFile = !everyFile }.padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(everyFile, { everyFile = it })
                    Spacer(Modifier.width(8.dp))
                    Label("Every .{extension} file".loc("extension" to extension), Modifier.weight(1f))
                    Label("Alt+E", style = Theme.type.small, color = Theme.colors.textMuted)
                }
            }
        }
    }
}

/** One language in the picker: a check where it is the file's, its name with the letters [query] matched in bold, and its extensions. */
@Composable
private fun LanguageRow(option: LanguageOption, query: String, current: Boolean, chosen: Boolean, onPoint: () -> Unit, onClick: () -> Unit) {
    val hover = rememberHover()
    val hovered = hover.hovered
    LaunchedEffect(hovered) { if (hovered) onPoint() }
    val colors = Theme.colors
    Row(
        Modifier.fillMaxWidth().height(26.dp).clip(Shape).background(if (chosen) colors.selection else Color.Transparent)
            .hoverable(hover.source).clickable(hover.source, indication = null, onClick = onClick).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(20.dp)) { if (current) Icon(Icons.Check, size = 14.dp, tint = colors.accent) }
        val matched = remember(query, option.title) { matchPositions(query, option.title).toSet() }
        val title = remember(option.title, matched, colors.accent) {
            buildAnnotatedString {
                option.title.forEachIndexed { index, char ->
                    if (index in matched) pushStyle(SpanStyle(color = colors.accent, fontWeight = FontWeight.SemiBold))
                    append(char)
                    if (index in matched) pop()
                }
            }
        }
        BasicText(title, style = Theme.type.body.copy(color = colors.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(10.dp))
        Label(option.detail, Modifier.weight(1f), style = Theme.type.small, color = colors.textMuted)
    }
}
