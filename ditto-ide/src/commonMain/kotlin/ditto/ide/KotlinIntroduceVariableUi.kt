package ditto.ide

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import ditto.ide.code.kotlin.KotlinIntroduced
import ditto.ide.code.kotlin.KotlinIntroduceOptions
import ditto.ide.code.kotlin.KotlinIntroduceCandidate
import ditto.ide.code.kotlin.KotlinTypeWriting
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import ditto.ide.code.CodeEditor
import ditto.ide.code.FoundMatches
import ditto.ide.code.CodeLayoutInfo
import ditto.ide.code.EditKind
import ditto.ide.code.Place
import ditto.ide.code.Selection
import ditto.ide.code.kotlin.KotlinAnalyses
import toolkit.text.loc
import toolkit.ui.EditorPopup
import toolkit.ui.Label
import toolkit.ui.Metrics
import toolkit.ui.Theme
import toolkit.ui.rememberHover

/**
 * Introduce variable for Kotlin, as IntelliJ's Ctrl+Alt+V ([KotlinIntroduceVariable]): with nothing selected, the
 * expressions round the caret are listed to choose from; then, where there are several, the blocks the variable can be
 * declared in, whether to replace every occurrence or this one alone, and whether to take a value apart into a
 * destructuring declaration. The item chosen (↑↓, or under the pointer) is marked in the text as it would be taken: the
 * expression, the block, the occurrences. The variable is introduced as one undo step, worked out off the interface's
 * thread; its name is then typed in place at every use at once, the names suggested listed under it (↑↓ then Enter
 * take one), and Enter or Esc otherwise keeps the name as it stands. Meanwhile, as IntelliJ's, it can be declared with
 * `var` (Alt+V) and its type written out (Alt+T), each choice kept for the next ([IntroduceVariableChoices]); a
 * destructuring declaration's names are typed one after another (Tab and Shift+Tab move between them).
 */
class KotlinIntroduceVariableUi(
    private val analyses: KotlinAnalyses, private val editor: CodeEditor, private val document: CodeDocument, private val documents: CodeDocuments, private val scope: CoroutineScope,
) {
    /** Whether another of the editor's lists or modes holds the keys (completion or the intentions open, a rename under way). */
    var busy: () -> Boolean = { false }

    /**
     * A list to choose from, under [at] in the text at [revision]: its [items] under [title], the one [chosen], and
     * what each stands for in the text ([previews], marked while it is chosen).
     */
    class Choice internal constructor(
        val title: String, val items: List<String>, val chosen: Int, val at: Place, val revision: Long,
        internal val previews: List<List<IntRange>>, internal val pick: (Int) -> Unit,
    ) {
        internal fun moved(to: Int) = Choice(title, items, to, at, revision, previews, pick)
    }

    var choice by mutableStateOf<Choice?>(null)
        private set

    /**
     * The name being typed in place: the names suggested, the one [chosen] in their list (-1 till ↑↓ choose one);
     * whether it is declared with `var` and has its type written out (null where that cannot be chosen, or is not yet
     * worked out); for a destructuring declaration, the [part] being typed of its [parts].
     */
    class Naming internal constructor(
        val suggestions: List<String>, val chosen: Int, val isVar: Boolean?, val typeWritten: Boolean?, val part: Int = 0, val parts: Int = 1,
    ) {
        internal fun copy(chosen: Int = this.chosen, isVar: Boolean? = this.isVar, typeWritten: Boolean? = this.typeWritten, part: Int = this.part) =
            Naming(suggestions, chosen, isVar, typeWritten, part, parts)
    }

    var naming by mutableStateOf<Naming?>(null)
        private set

    /** Whether a list or a name being typed holds the keys, or what to list or introduce is being worked out. */
    val active: Boolean get() = choice != null || naming != null || work?.isActive == true

    // The work of finding what to list, or of introducing the variable chosen.
    private var work by mutableStateOf<Job?>(null)

    // Where each use of the name being typed begins, moved with every edit while it lasts; the declaration's first. For
    // a destructuring declaration, where each of its names begins.
    private var starts: List<Place> = emptyList()
    private var listening: AutoCloseable? = null
    // The type written the other way round, and back, worked out once the name is being typed.
    private var typeWays: Pair<KotlinTypeWriting, KotlinTypeWriting>? = null
    private var typing: Job? = null

    /**
     * Starts introducing a variable of the selection, or of an expression round the caret where nothing is selected;
     * returns the work of finding what can be, done once a list is open or the variable introduced; null where it
     * cannot start (the text read-only, several carets, another list open).
     */
    fun start(): Job? {
        if (editor.readOnly || editor.selections.size != 1 || active || busy()) return null
        val primary = editor.primary
        val from = editor.buffer.offsetOf(primary.start)
        val to = editor.buffer.offsetOf(primary.end)
        val text = editor.text
        val revision = editor.revision
        return scope.launch {
            val found = try {
                analyses.introduceCandidates(document.file.text, text, from, to, documents.sourceDirectory?.text, documents.openKotlinTexts())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                documents.log.error("Working out what to introduce in ${document.name} failed (${failure::class.simpleName}: ${failure.message})", failure)
                return@launch
            }
            if (editor.revision != revision) return@launch
            val candidates = found.candidates
            if (candidates.isEmpty()) {
                editor.hint = "Cannot introduce a variable: ${found.why?.replaceFirstChar { it.lowercase() } ?: "nothing here can be"}"
                return@launch
            }
            val at = editor.primary.caret
            if (candidates.size == 1) chooseScope(candidates.single(), text, revision, at)
            else offer("Expressions".loc, candidates.map { it.label }, candidates.map { listOf(it.range) }, at, revision) { chooseScope(candidates[it], text, revision, at) }
        }.also { work = it }
    }

    private fun chooseScope(candidate: KotlinIntroduceCandidate, text: String, revision: Long, at: Place) {
        val scopes = candidate.scopes
        if (scopes.size == 1) return chooseOccurrences(candidate, 0, text, revision, at)
        offer("Declare it in".loc, scopes.map { it.label }, scopes.map { listOf(it.ranges) }, at, revision) { chooseOccurrences(candidate, it, text, revision, at) }
    }

    private fun chooseOccurrences(candidate: KotlinIntroduceCandidate, scopeIndex: Int, text: String, revision: Long, at: Place) {
        val occurrences = candidate.scopes[scopeIndex].occurrences
        if (occurrences.size <= 1) return chooseDestructuring(candidate, scopeIndex, true, text, revision, at)
        offer(
            "Multiple occurrences found".loc, listOf("Replace this occurrence only".loc, "Replace all {count} occurrence".loc(occurrences.size, "Replace all {count} occurrences")),
            listOf(listOf(candidate.range), occurrences), at, revision, chosen = 1,
        ) { chooseDestructuring(candidate, scopeIndex, it == 1, text, revision, at) }
    }

    private fun chooseDestructuring(candidate: KotlinIntroduceCandidate, scopeIndex: Int, all: Boolean, text: String, revision: Long, at: Place) {
        val scope = candidate.scopes[scopeIndex]
        val names = scope.destructuring?.takeIf { !all || scope.occurrences.size <= 1 }
            ?: return introduce(candidate, scopeIndex, options(all, destructure = false), text, revision)
        offer(
            "Introduce".loc, listOf("A single variable".loc, "A destructuring declaration ({names})".loc("names" to names.joinToString(", "))),
            listOf(listOf(candidate.range), listOf(candidate.range)), at, revision,
        ) { introduce(candidate, scopeIndex, options(all, destructure = it == 1), text, revision) }
    }

    private fun options(all: Boolean, destructure: Boolean) = KotlinIntroduceOptions(
        all = all, isVar = IntroduceVariableChoices.declareWithVar, explicitType = IntroduceVariableChoices.specifyType, destructure = destructure,
    )

    /** Opens a list of [items], the [chosen] one's [previews] marked. */
    private fun offer(title: String, items: List<String>, previews: List<List<IntRange>>, at: Place, revision: Long, chosen: Int = 0, pick: (Int) -> Unit) {
        choice = Choice(title, items, chosen, at, revision, previews, pick)
        preview()
    }

    // The marks the list shows in the find bar's way (painted under every theme), and the find bar's own, kept to show again.
    private var shown: FoundMatches? = null
    private var foundBefore: FoundMatches? = null

    /** Marks what the item chosen stands for, as found text is marked, until the list closes. */
    private fun preview() {
        val now = choice ?: return
        val ranges = now.previews.getOrNull(now.chosen).orEmpty()
        val marks = FoundMatches(IntArray(ranges.size) { ranges[it].first }, IntArray(ranges.size) { ranges[it].last + 1 }, -1, now.revision)
        if (shown == null) foundBefore = editor.found
        shown = marks
        editor.showFound(marks)
    }

    /** Takes the item [index] of the list open: the next list, or the variable introduced. */
    fun pick(index: Int) {
        val now = choice ?: return
        close()
        if (editor.revision == now.revision) now.pick(index)
    }

    /** Closes the list open, its marks with it. */
    fun close() {
        if (choice == null) return
        choice = null
        if (shown != null && editor.found === shown) editor.showFound(foundBefore?.takeIf { it.revision == editor.revision })
        shown = null
        foundBefore = null
    }

    private fun introduce(candidate: KotlinIntroduceCandidate, scopeIndex: Int, options: KotlinIntroduceOptions, text: String, revision: Long) {
        work = scope.launch {
            val made = try {
                analyses.introduceVariable(document.file.text, text, candidate.range, scopeIndex, options, documents.sourceDirectory?.text, documents.openKotlinTexts())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                documents.log.error("Introducing a variable in ${document.name} failed (${failure::class.simpleName}: ${failure.message})", failure)
                return@launch
            }
            if (editor.revision != revision) return@launch
            val introduced = made.introduced ?: run {
                editor.hint = "Cannot introduce a variable: ${made.why ?: "it could not be worked out"}"
                return@launch
            }
            val buffer = editor.buffer
            val applied = editor.change(
                EditKind.INTENTION,
                introduced.change.edits.map { CodeEditor.Replacement(buffer.placeOf(it.start), buffer.placeOf(it.end), it.text) },
                listOf(Selection(made.caret ?: editor.primary.caret)),
                title = "Introduce variable {names}".loc("names" to introduced.names.joinToString(", ")),
            )
            if (!applied) return@launch
            if (introduced.names.size == 1) {
                name(introduced, options)
                typing = scope.launch {
                    val there = try {
                        analyses.introducedTypeWriting(document.file.text, text, candidate.range, scopeIndex, options, introduced, documents.sourceDirectory?.text, documents.openKotlinTexts())
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        documents.log.error("Working out the type of the variable in ${document.name} failed (${failure::class.simpleName}: ${failure.message})", failure)
                        null
                    } ?: return@launch
                    val now = naming ?: return@launch
                    typeWays = there to (there.back ?: return@launch)
                    naming = now.copy(typeWritten = there.written)
                }
            } else nameParts(introduced)
        }
    }

    /** Puts a caret on the declared name and on each use the change wrote, the whole name selected at each, and lists the names suggested. */
    private fun name(introduced: KotlinIntroduced, options: KotlinIntroduceOptions) {
        val buffer = editor.buffer
        val ranges = listOf(introduced.declared) + introduced.uses
        starts = ranges.map { buffer.placeOf(it.first) }
        listening?.close()
        listening = buffer.listen { change -> starts = starts.map(change::map) }
        editor.select(ranges.map { Selection(buffer.placeOf(it.first), buffer.placeOf(it.last + 1)) }, primary = 0)
        editor.reveal()
        naming = Naming(introduced.suggestions, -1, isVar = options.isVar, typeWritten = null)
    }

    /** Selects a destructuring declaration's first name, to be typed in place, then each of the others in turn. */
    private fun nameParts(introduced: KotlinIntroduced) {
        val buffer = editor.buffer
        // `val (a, b, c)`: each name after the one before it and ", ".
        var at = introduced.declared.first
        val offsets = introduced.names.map { name -> at.also { at += name.length + 2 } }
        starts = offsets.map(buffer::placeOf)
        listening?.close()
        listening = buffer.listen { change -> starts = starts.map(change::map) }
        naming = Naming(emptyList(), -1, isVar = null, typeWritten = null, part = 0, parts = starts.size)
        selectPart(0)
    }

    private fun selectPart(part: Int) {
        val start = starts[part]
        val word = wordFrom(start) ?: return
        editor.select(listOf(Selection(start, Place(start.line, start.column + word.length))), primary = 0)
        editor.reveal()
    }

    /** The name the uses now have, while every caret stands on one of them; null once they do not. For a destructuring declaration, the name of the part being typed, while the caret stands on it. */
    private fun currentName(): String? {
        val now = naming
        if (now != null && now.parts > 1) {
            val start = starts.getOrNull(now.part) ?: return null
            val word = wordFrom(start) ?: return null
            fun onName(place: Place) = place.line == start.line && place.column in start.column..start.column + word.length
            return word.takeIf { editor.selections.size == 1 && onName(editor.primary.anchor) && onName(editor.primary.caret) }
        }
        val words = starts.map { wordFrom(it) ?: return null }
        val name = words.first()
        if (words.any { it != name } || editor.selections.size != starts.size) return null
        fun onName(place: Place) = starts.any { it.line == place.line && place.column in it.column..it.column + name.length }
        return name.takeIf { editor.selections.all { onName(it.anchor) && onName(it.caret) } }
    }

    private fun wordFrom(place: Place): String? {
        if (place.line >= editor.buffer.lineCount) return null
        val line = editor.buffer.line(place.line)
        if (place.column > line.length) return null
        var to = place.column
        while (to < line.length && (line[to].isLetterOrDigit() || line[to] == '_')) to++
        return line.substring(place.column, to)
    }

    /** Ends whatever is under way: the list closed, the name kept as it stands, the work cancelled. Another refactoring starting, or the tab closing, ends it. */
    fun finish() {
        work?.cancel()
        typing?.cancel()
        close()
        if (naming != null) endNaming()
    }

    /** Ends typing the name, the carets left as they are but the first: the name stays as it stands. */
    private fun endNaming(keepCaret: Boolean = true) {
        naming = null
        typing?.cancel()
        typeWays = null
        listening?.close()
        listening = null
        if (keepCaret && editor.selections.size > 1) editor.selectOne(editor.primary.caret)
    }

    /** Writes [name] in place of the name at every use, as the step typing it would be, the whole name left selected at each. */
    private fun write(name: String) {
        val current = currentName() ?: return
        if (name == current) return
        val delta = name.length - current.length
        // Each use's start once those before it on its line have the new name.
        val moved = starts.map { start -> Place(start.line, start.column + starts.count { it.line == start.line && it.column < start.column } * delta) }
        editor.change(
            EditKind.RENAME,
            starts.map { CodeEditor.Replacement(it, Place(it.line, it.column + current.length), name) },
            moved.map { Selection(it, Place(it.line, it.column + name.length)) },
        )
    }

    /** Follows the carets: typing the name ends once they leave it (a click elsewhere, an edit that is not the name's); a list closes once the text or the caret moves. */
    suspend fun follow() {
        snapshotFlow { editor.selections to editor.revision }.collect { (selections, revision) ->
            choice?.let { now -> if (now.revision != revision || selections.size != 1 || selections.first().caret != now.at && selections.first().anchor != now.at) close() }
            if (naming != null && currentName() == null) endNaming(keepCaret = false)
        }
    }

    /** While a list is open, ↑↓ choose, Enter takes, Esc closes; while the name is typed, ↑↓ choose a name suggested, Enter takes it (or keeps the name typed), Esc keeps the name. */
    fun key(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val plain = !event.isAltPressed && !event.isCtrlPressed && !event.isShiftPressed && !event.isMetaPressed
        choice?.let { now ->
            when (event.key) {
                Key.DirectionDown, Key.DirectionUp -> {
                    choice = now.moved((now.chosen + if (event.key == Key.DirectionDown) 1 else -1).mod(now.items.size))
                    preview()
                    return true
                }
                Key.Enter, Key.NumPadEnter -> {
                    if (plain) pick(now.chosen)
                    return true
                }
                Key.Escape -> {
                    close()
                    return true
                }
            }
            return false
        }
        naming?.let { now ->
            if (now.parts > 1) return partKey(event, now)
            val alt = event.isAltPressed && !event.isCtrlPressed && !event.isShiftPressed && !event.isMetaPressed
            if (alt && event.key == Key.V && now.isVar != null) return true.also { toggleVar() }
            if (alt && event.key == Key.T && now.typeWritten != null) return true.also { toggleType() }
            when (event.key) {
                Key.DirectionDown, Key.DirectionUp -> {
                    if (now.suggestions.size <= 1) return false
                    val next = if (now.chosen < 0) (if (event.key == Key.DirectionDown) 0 else now.suggestions.size - 1)
                        else (now.chosen + if (event.key == Key.DirectionDown) 1 else -1).mod(now.suggestions.size)
                    naming = now.copy(chosen = next)
                    return true
                }
                Key.Enter, Key.NumPadEnter, Key.Tab -> {
                    if (!plain) return false
                    // A name suggested is taken only once ↑↓ chose it; otherwise the name typed stays.
                    now.suggestions.getOrNull(now.chosen)?.let(::write)
                    endNaming()
                    return true
                }
                Key.F2, Key.F6 -> {
                    // A rename starting ends the naming first, the name as it stands.
                    endNaming()
                    return false
                }
                Key.Escape -> {
                    endNaming()
                    return true
                }
            }
            return false
        }
        // Ctrl+Alt+V (Cmd+Alt+V on macOS), IntelliJ's, where the host's keymap does not have the command.
        val chord = event.key == Key.V && event.isAltPressed && !event.isShiftPressed && (event.isCtrlPressed != event.isMetaPressed)
        if (!chord || CodeEditor.INTRODUCE_VARIABLE in editor.keymapCommands) return false
        start()
        return true
    }

    /** A destructuring declaration's names: Tab or Enter goes to the next (past the last, ends), Shift+Tab back, Esc ends. */
    private fun partKey(event: KeyEvent, now: Naming): Boolean {
        val shift = event.isShiftPressed && !event.isAltPressed && !event.isCtrlPressed && !event.isMetaPressed
        val plain = !event.isShiftPressed && !event.isAltPressed && !event.isCtrlPressed && !event.isMetaPressed
        when {
            event.key == Key.Tab && shift -> if (now.part > 0) goToPart(now.part - 1)
            (event.key == Key.Tab || event.key == Key.Enter || event.key == Key.NumPadEnter) && plain ->
                if (now.part + 1 < now.parts) goToPart(now.part + 1) else endNaming()
            event.key == Key.Escape -> endNaming()
            event.key == Key.F2 || event.key == Key.F6 -> return false.also { endNaming() }
            else -> return false
        }
        return true
    }

    private fun goToPart(part: Int) {
        naming = naming?.copy(part = part) ?: return
        selectPart(part)
    }

    /** Declares the variable with `var`, or `val` again, as the step typing it would be; the choice kept for the next. */
    fun toggleVar() {
        val now = naming ?: return
        val isVar = now.isVar ?: return
        val start = starts.firstOrNull() ?: return
        if (currentName() == null || start.column < 4) return
        val from = Place(start.line, start.column - 4)
        if (editor.buffer.text(from, start) != (if (isVar) "var " else "val ")) return
        editor.change(EditKind.RENAME, listOf(CodeEditor.Replacement(from, Place(start.line, start.column - 1), if (isVar) "val" else "var")), editor.selections, title = "Declare with var".loc)
        naming = now.copy(isVar = !isVar)
        IntroduceVariableChoices.chooseVar(!isVar)
    }

    /** Writes the variable's type out, or takes it away, with the imports it needs, as one step; the choice kept for the next. */
    fun toggleType() {
        val now = naming ?: return
        val (there, back) = typeWays ?: return
        val name = currentName() ?: return
        val buffer = editor.buffer
        val start = starts.first()
        val nameEnd = buffer.offsetOf(Place(start.line, start.column + name.length))
        val shifts = listOfNotNull(there.before?.let { it to 0 }, there.after?.let { it to nameEnd })
        val replacements = shifts.map { (shift, base) -> CodeEditor.Replacement(buffer.placeOf(base + shift.start), buffer.placeOf(base + shift.end), shift.text) }
        // What each edit takes must be there still.
        if (shifts.zip(replacements).any { (shift, replacement) -> buffer.text(replacement.from, replacement.to) != shift.first.old }) return
        // The carets, where the edits leave them, the last edit first so that each is mapped in the text as it was.
        val changes = replacements.sortedByDescending { it.from }.map { ditto.ide.code.TextChange(it.from, buffer.text(it.from, it.to), it.text) }
        val moved = editor.selections.map { selection ->
            Selection(changes.fold(selection.anchor) { at, change -> change.map(at) }, changes.fold(selection.caret) { at, change -> change.map(at) })
        }
        editor.change(EditKind.RENAME, replacements, moved, title = "Specify type explicitly".loc)
        typeWays = back to there
        naming = now.copy(typeWritten = back.written)
        IntroduceVariableChoices.chooseType(back.written)
    }

    /** Takes the name suggested at [index] (a click on the list). */
    fun choose(index: Int) {
        val now = naming ?: return
        now.suggestions.getOrNull(index)?.let(::write)
        endNaming()
    }

    /** The list open, or the names suggested while the name is typed, under the line it is for; a list closes once that line scrolls out of sight. */
    @Composable
    fun Popup(layout: CodeLayoutInfo) {
        choice?.let { now ->
            val under = layout.caretRect(now.at)
            if (under.bottom < 0f || under.top > layout.visibleHeight) {
                androidx.compose.runtime.SideEffect { close() }
                return
            }
            EditorPopup(offset = IntOffset(under.left.toInt(), (under.bottom + 2).toInt())) {
                ChoiceList(now.title, now.items, now.chosen, onHover = { if (it != now.chosen) { choice = now.moved(it); preview() } }, onPick = ::pick)
            }
            return
        }
        val now = naming ?: return
        val suggestions = now.suggestions.size > 1
        if (!suggestions && now.isVar == null && now.typeWritten == null) return
        val at = starts.firstOrNull() ?: return
        val under = layout.caretRect(at)
        if (under.bottom < 0f || under.top > layout.visibleHeight) return
        val options = listOfNotNull(
            now.isVar?.let { Triple("Declare with var", "Alt+V", it) to ::toggleVar },
            now.typeWritten?.let { Triple("Specify type explicitly", "Alt+T", it) to ::toggleType },
        )
        // The choices above the declaration's line, as IntelliJ's balloon, so that they cover none of the uses; under
        // the names suggested where the line is at the top.
        val density = androidx.compose.ui.platform.LocalDensity.current
        val height = with(density) { (options.size * 24 + 8).dp.toPx() }
        val above = under.top - height - 2
        if (suggestions) EditorPopup(offset = IntOffset(under.left.toInt(), (under.bottom + 2).toInt())) {
            Column {
                ChoiceList(null, now.suggestions, now.chosen, onHover = {}, onPick = ::choose)
                if (options.isNotEmpty() && above < 0) Options(options, Modifier.padding(top = 3.dp))
            }
        }
        if (options.isNotEmpty() && (above >= 0 || !suggestions)) {
            val y = if (above >= 0) above else under.bottom + 2
            EditorPopup(offset = IntOffset(under.left.toInt(), y.toInt())) { Options(options, Modifier) }
        }
    }
}

/** The choices made while the name is typed, each ticked or not with its keys; a click toggles one. */
@Composable
private fun Options(options: List<Pair<Triple<String, String, Boolean>, () -> Unit>>, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(Metrics.radius)).background(Theme.colors.panelRaised)
            .border(1.dp, Theme.colors.borderStrong, RoundedCornerShape(Metrics.radius)).padding(vertical = 3.dp),
    ) {
        for ((option, toggle) in options) OptionRow(option.first, option.second, option.third, toggle)
    }
}

/**
 * The choices introducing a variable keeps for the next (IntelliJ's `INTRODUCE_DECLARE_WITH_VAR` and
 * `INTRODUCE_SPECIFY_TYPE_EXPLICITLY`): whether it is declared with `var`, and whether its type is written out. Off
 * unless chosen; set, they hold for this run alone, as a test sets them; the `choose` functions keep the choice.
 */
object IntroduceVariableChoices {
    private val preferences: toolkit.files.Preferences? get() = IdeSettings.store
    private const val VAR_KEY = "ide-introduce-variable-var"
    private const val TYPE_KEY = "ide-introduce-variable-type"

    var declareWithVar: Boolean by mutableStateOf(preferences?.read(VAR_KEY)?.trim() == "true")
    var specifyType: Boolean by mutableStateOf(preferences?.read(TYPE_KEY)?.trim() == "true")

    /** Reads the choices again from where they are kept now ([IdeSettings.store]). */
    fun reload() {
        declareWithVar = preferences?.read(VAR_KEY)?.trim() == "true"
        specifyType = preferences?.read(TYPE_KEY)?.trim() == "true"
    }

    fun chooseVar(value: Boolean) {
        declareWithVar = value
        preferences?.write(VAR_KEY, value.toString())
    }

    fun chooseType(value: Boolean) {
        specifyType = value
        preferences?.write(TYPE_KEY, value.toString())
    }
}

/** A choice made while the name is typed: ticked or not, its [keys] beside it; a click [onToggle]s it. */
@Composable
private fun OptionRow(label: String, keys: String, ticked: Boolean, onToggle: () -> Unit) {
    val colors = Theme.colors
    Row(
        Modifier.widthIn(min = 200.dp).height(24.dp).clickable { onToggle() }.padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        toolkit.ui.Checkbox(ticked, { onToggle() })
        Label(label, Modifier.padding(start = 6.dp), style = Theme.type.body, color = colors.text, maxLines = 1)
        Label(keys, Modifier.padding(start = 16.dp), style = Theme.type.small, color = colors.textMuted, maxLines = 1)
    }
}

/**
 * [items] under [title] (none above names suggested) and the [notes] that explain them, [chosen] marked; the pointer
 * over one calls [onHover], a click [onPick]. The refactorings' lists share it.
 */
@Composable
internal fun ChoiceList(title: String?, items: List<String>, chosen: Int, onHover: (Int) -> Unit, onPick: (Int) -> Unit, notes: List<String> = emptyList()) {
    val colors = Theme.colors
    Column(
        Modifier.widthIn(min = 200.dp, max = 560.dp).clip(RoundedCornerShape(Metrics.radius)).background(colors.panelRaised)
            .border(1.dp, colors.borderStrong, RoundedCornerShape(Metrics.radius)).padding(vertical = 3.dp),
    ) {
        if (title != null) Label(title, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = Theme.type.small, color = colors.textMuted, maxLines = 1)
        for (note in notes) Label(note, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = Theme.type.body, color = colors.text, maxLines = 3)
        for ((index, item) in items.withIndex()) {
            val hover = rememberHover()
            if (hover.hovered) androidx.compose.runtime.LaunchedEffect(Unit) { onHover(index) }
            Row(
                Modifier.fillMaxWidth().height(24.dp)
                    .background(if (index == chosen) colors.selection else if (hover.hovered) colors.hover else Color.Transparent)
                    .hoverable(hover.source)
                    .clickable(hover.source, indication = null) { onPick(index) }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Label(item, style = Theme.type.body, color = colors.text, maxLines = 1)
            }
        }
    }
}
