package ditto.ide.code

import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import toolkit.text.SourceText
import toolkit.text.loc
import toolkit.ui.model.Edit
import toolkit.ui.model.UndoStack
import ditto.ide.textmate.TextMateWarmup

/**
 * One selection: from its [anchor], where it was begun, to its [caret], where it ends and the caret blinks; empty where
 * they meet. [goal] is the column, counted as it is drawn (tabs to their stops), that moving up and down keeps to.
 */
data class Selection(val anchor: Place, val caret: Place, val goal: Int = -1) {
    constructor(at: Place) : this(at, at)

    val start: Place get() = minOf(anchor, caret)
    val end: Place get() = maxOf(anchor, caret)
    val empty: Boolean get() = anchor == caret
}

/** What a key or a command is doing to the text, which named undo steps are called by and typing runs fold by. */
enum class EditKind(val title: SourceText) {
    TYPING("Typing"),
    NEW_LINE("New line"),
    DELETE("Delete"),
    PASTE("Paste"),
    CUT("Cut"),
    INDENT("Indent lines"),
    OUTDENT("Outdent lines"),
    COMMENT("Comment lines"),
    UNCOMMENT("Uncomment lines"),
    DUPLICATE("Duplicate lines"),
    DELETE_LINES("Delete lines"),
    MOVE_LINES("Move lines"),
    COMPLETE("Complete"),
    REPLACE("Replace"),
    RELOAD("Change from elsewhere"),
    TASK("Tick task"),
    RENAME("Rename"),
    INTENTION("Intention"),
    REFORMAT("Reformat code"),
    OTHER("Edit"),
}

/** Encoded image bytes read from the clipboard, with its MIME type (e.g. `"image/png"`). */
class ClipboardImage(val mimeType: String, val bytes: ByteArray)

/** The text (and optionally an encoded image) a clipboard holds; the system's own unless a test gives another. */
interface CodeClipboard {
    var text: String?

    /** Whether the clipboard holds an image that [image] can read, checked cheaply before reading or encoding bytes. */
    fun hasImage(): Boolean = image() != null

    /** Encoded image bytes on the clipboard (e.g. PNG), or null where none is held. */
    fun image(): ClipboardImage? = null

    /** Whether what it holds is known only after [read], as in a browser, which shows a page the clipboard only when it is asked. */
    val asked: Boolean get() = false

    /** Runs [then] once [text] and [image] say what the clipboard holds now: at once, except where it must be asked for. */
    fun read(then: () -> Unit) = then()

    companion object {
        /** The system's clipboard, or nothing where there is none, as on a machine without a display. */
        val SYSTEM: CodeClipboard get() = systemClipboard
    }
}

/**
 * A text open in a code editor: its [buffer], its [language] and the [highlighter] that colours it, its selections, any
 * number of them as code editors give (Alt+click adds one), and its own named undo, each typed run, paste or command one
 * step ("Typing", "Paste", "Comment lines"). Every change the keys make goes through here, so a document can show it,
 * check it and save it; [onChange] is told once after each.
 *
 * Lives on the interface's thread. What it holds that the view draws is Compose state, so a change redraws.
 */
class CodeEditor(val buffer: TextBuffer, language: Language, val readOnly: Boolean = false, val undo: UndoStack = UndoStack()) : AutoCloseable {
    constructor(text: String, language: Language, readOnly: Boolean = false) : this(TextBuffer(text), language, readOnly)

    /** Its fold regions, as its language finds them, each collapsed or expanded. */
    val folds = Folds(buffer)

    var language: Language = language
        set(value) {
            if (field === value) return
            // Another language's regions are its own to find.
            folds.clear()
            field = value
            indent = CodeActions.guessIndent(buffer, value.indent)
            recolour(colouredFor)
        }

    /**
     * The indent the text is written with, guessed from it as it is read ([CodeActions.guessIndent]), the language's
     * own where it says nothing: what Tab puts in and Backspace takes back, and where the indent guides stand.
     */
    var indent: String = CodeActions.guessIndent(buffer, language.indent)
        private set

    /** How many columns one [indent] is. */
    val indentSize: Int get() = if (indent == "\t") CodeActions.TAB_SIZE else indent.length

    /** Whether long lines wrap at the view's width, as VS Code's word wrap does: the language's way at first; Alt+Z turns it. */
    var wrap: Boolean by mutableStateOf(language.wraps)

    /** How the view stands the lines in rows, which moving up and down goes by: one row a line until a view says. */
    var rows: RowMoves = LineRows(buffer)

    /** The rows the selections' vertical goals were measured in; goals from other rows are ignored. */
    internal var goalRows: RowMoves? = null

    /**
     * Whether the text shows plain while the lexer that colours it is made ready off the interface's thread, as a
     * TextMate grammar is the first time; it is looked for again as each is made ready. Compose state, so a view that
     * shows the text in its colours asks for the new ones once a language whose lexer is not ready is set.
     */
    var standingIn by mutableStateOf(false)
        private set

    /** The lexer that colours the text: the language's own unless one is given, as a VS Code theme's grammar is. */
    var highlighter: Highlighter = Highlighter(buffer, language.readyLexer() ?: PlainLexer.also { standingIn = true })
        private set

    /** The theme it was last coloured for, whose way of colouring it keeps. */
    private var colouredFor: CodeTheme? = null

    /**
     * Colours the text as [theme] colours code: through the language's TextMate grammar under a VS Code theme, where one
     * is known, else with the language's own lexer, whose kinds of text the theme styles. Where that lexer is not ready,
     * the text shows plain until it is: what is read here is Compose state, so the view asks again once it is.
     */
    fun colourFor(theme: CodeTheme) {
        if (colouredFor === theme) {
            // Standing in, it looks again each time a lexer is made ready; reading the count has the view ask then.
            val made = if (standingIn) TextMateWarmup.readyCount else seenReady
            if (made != seenReady) {
                seenReady = made
                if (lexerFor(theme) != null) recolour(theme)
            }
            return
        }
        val before = colouredFor
        colouredFor = theme
        if (before != null && before.textMate == null && theme.textMate == null && !standingIn) {
            styleRevision++
            return
        }
        recolour(before?.takeIf { it !== Themes.AWAITED })
    }

    /** The lexer [theme] colours the language with, or null where it is not ready yet. */
    private fun lexerFor(theme: CodeTheme?): Lexer? {
        CodeThemes.shows(language)
        if (theme === Themes.AWAITED) return null
        val textMate = theme?.textMate
        return if (textMate != null && textMate.colours(language)) textMate.readyLexer(language) else language.documentLexer(buffer) ?: language.readyLexer()
    }

    /**
     * [text], a piece of code in this editor's language, coloured as the editor colours its own: each coloured span, as
     * `[start, end, colour]` triples with the colour as ARGB, read line by line by the lexer of the theme it was last
     * coloured for, or the theme chosen where it has not been shown yet. None while that lexer is not ready.
     */
    fun coloured(text: String): IntArray {
        val theme = colouredFor ?: CodeThemes.current
        val textMate = theme.textMate
        val lexer = (if (textMate != null && textMate.colours(language)) textMate.readyLexer(language) else language.readyLexer()) ?: return IntArray(0)
        val out = ArrayList<Int>()
        val tokens = LineTokens()
        var state = lexer.start
        var from = 0
        for (line in text.split('\n')) {
            tokens.clear()
            state = lexer.line(line, state, tokens)
            val spans = tokens.toArray()
            var i = 0
            while (i + 2 < spans.size) {
                val style = (lexer as? StyledLexer)?.style(spans[i + 2]) ?: theme.style(spans[i + 2])
                style.foreground?.let { colour ->
                    out += from + spans[i]
                    out += from + spans[i + 1]
                    out += colour.toArgb()
                }
                i += 3
            }
            from += line.length + 1
        }
        return out.toIntArray()
    }

    // How many lexers were ready when the text last looked for its own.
    private var seenReady = -1

    // The language the highlighter reads as.
    private var highlightedAs: Language = language

    /** Colours the text anew for [colouredFor], where it showed in [before]'s colours till now; null where it showed in none. */
    private fun recolour(before: CodeTheme?) {
        seenReady = TextMateWarmup.readyCount
        val lexer = lexerFor(colouredFor)
        standingIn = lexer == null
        // Waiting on a theme's grammar, the text keeps the colours it had rather than show plain, as on a change of theme;
        // not at the first theme, before which it had none.
        if (lexer == null && before != null && highlightedAs === language && highlighter.lexer !== PlainLexer) {
            styleRevision++
            return
        }
        highlightedAs = language
        // An analysis' marks go over keys a theme styles, and its semantic tokens over a VS Code theme's own spans: they
        // move to the new highlighter where both colour by keys, or both style their own spans.
        val marks = if ((highlighter.lexer is StyledLexer) == (lexer is StyledLexer)) highlighter.marks().takeIf { lines -> lines.any { it != null } } else null
        highlighter.close()
        val overlaid = if (marks != null) highlighter.overlaid() else emptyMap()
        highlighter = Highlighter(buffer, lexer ?: PlainLexer)
        marks?.let(highlighter::mark)
        highlighter.overlay(overlaid)
        // The find bar's matches, marked anew in the new highlighter's keys (or not, where it does not colour by them).
        found?.takeIf { it.revision == revision }?.let { highlighter.searched(if (colouredByKeys) it.byLine(buffer) else emptyMap()) }
        styleRevision++
    }

    /**
     * Paints an analysis' [lines] of marks over the lexer's colours (see [Highlighter.mark]), where the text is coloured by
     * a theme's keys; they move with the text as it is edited.
     */
    fun mark(lines: List<IntArray?>) {
        if (!colouredByKeys) return
        highlighter.mark(lines)
        styleRevision++
    }

    /**
     * Lays an analysis' semantic tokens over the grammar's colours, styled as the theme styles them, where the theme's
     * grammar colours the text (a VS Code theme, as VS Code lays them): [lines] by line, `[start, end, class id]`
     * triples ([SemanticTokenClasses]). They move with the text as it is edited; whether any show, the theme says.
     */
    fun markSemantic(lines: List<IntArray?>) {
        if (highlighter.lexer !is StyledLexer) return
        highlighter.mark(lines)
        styleRevision++
    }

    /** Whether [markSemantic]'s tokens are laid over the text now: its lexer styles its own spans (a VS Code theme's grammar). */
    val takesSemantic: Boolean get() = highlighter.lexer is StyledLexer

    /** Paints [lines]' marks (as [mark]'s) over all the others until the next edit, as the uses of the name at the caret. */
    fun markOver(lines: Map<Int, IntArray>) {
        if (!colouredByKeys && lines.isNotEmpty()) return
        highlighter.overlay(lines)
        styleRevision++
    }

    /**
     * The uses of the name at the caret, as offsets of the text at their revision, which the view paints in the theme's word
     * highlight where the text is not coloured by keys (a VS Code theme's grammar colours it), as a theme's keys mark them
     * otherwise ([markOver]). Taken away by the next edit, as marks are. Null for none.
     */
    var uses: FoundMatches? by mutableStateOf(null)

    /** The find bar's matches the view paints, of the text as it stood at their [FoundMatches.revision]; null for none. */
    var found: FoundMatches? by mutableStateOf(null)
        private set

    /**
     * Shows [matches] (or none): painted by the view, and where the text is coloured by a theme's keys marked in its
     * search-result style too (`TEXT_SEARCH_RESULT_ATTRIBUTES`), as IntelliJ paints them, over every other mark.
     */
    fun showFound(matches: FoundMatches?) {
        found = matches
        highlighter.searched(if (matches != null && colouredByKeys) matches.byLine(buffer) else emptyMap())
        styleRevision++
    }

    /**
     * Whether the text is coloured by a theme's keys, as a JetBrains scheme colours it, so an analysis' marks show: not
     * under a theme whose grammar colours the language (a VS Code theme), even while that grammar is made ready.
     */
    val colouredByKeys: Boolean get() = highlighter.lexer !is StyledLexer && colouredFor?.textMate?.colours(language) != true

    /** The selections, in the order of the text, none overlapping; the last made is [primary]'s index. */
    var selections: List<Selection> by mutableStateOf(listOf(Selection(Place.START)))
        private set

    /** Which of [selections] was made last, whose caret the view keeps in sight. */
    var primaryIndex: Int by mutableStateOf(0)
        private set

    val primary: Selection get() = selections[primaryIndex.coerceIn(0, selections.lastIndex)]

    /** Counts the changes to the text, so what is drawn redraws as it changes. */
    var revision: Long by mutableLongStateOf(0)
        private set

    /** Counts the changes to how it is coloured. */
    var styleRevision: Long by mutableLongStateOf(0)
        private set

    /**
     * The lines its view shows, as the view last drew them: what reads the text around where the person looks (spelling)
     * reads there. Set only as it moves by many lines, so following it costs nothing a frame.
     */
    var inSight: IntRange by mutableStateOf(0..0)
        private set

    /** The view shows lines [first] to [last]: [inSight] moves where they left it by more than [SIGHT_STEP] lines. */
    fun shown(first: Int, last: Int) {
        val now = inSight
        if (abs(first - now.first) > SIGHT_STEP || abs(last - now.last) > SIGHT_STEP || (now.first == 0 && now.last == 0 && last > 0)) inSight = first..last
    }

    /** Where it is scrolled to, in pixels down and across, kept while its document is behind another. */
    var scrollY: Float by mutableFloatStateOf(0f)
    var scrollX: Float by mutableFloatStateOf(0f)

    /** Counts the asks to bring the primary caret into sight, as typing or a jump to a line does. */
    var reveals: Long by mutableLongStateOf(0)
        private set

    /** Asks the view to scroll the primary caret into sight; [centre] puts its line a third of the way down. */
    fun reveal(centre: Boolean = false) {
        revealCentre = centre
        reveals++
    }

    internal var revealCentre = false

    var clipboard: CodeClipboard = CodeClipboard.SYSTEM

    /** The file its text is; null for a text that has none (yet). */
    var file: () -> toolkit.files.FilePath? = { null }

    /**
     * The commands ([CUT] and its kin) whose keys the host's keymap answers, rebindable there: the editor's
     * own keys leave them, so a key taken from one no longer runs it. Empty where the editor stands alone.
     */
    var keymapCommands: Set<String> = emptySet()

    /**
     * Told once after each edit, undo and redo, however many changes it made (one at each of many carets, one for
     * each line indented), the text and selections as they then stand.
     */
    var onChange: (() -> Unit)? = null

    private var changing = false
    private var closed = false

    private val bufferSubscription = buffer.listen { change ->
        revision = buffer.revision
        hint = null
        if (textRevision != -1L) {
            joined = ""
            textRevision = -1L
        }
        // Another view editing the shared buffer moves this view's carets without pulling its scroll.
        if (!changing) {
            endRun()
            val moved = selections.map { Selection(change.map(it.anchor), change.map(it.caret)) }
            if (moved != selections) applySelections(moved, primaryIndex, keepRun = true, made = null, reveal = false)
        }
    }

    /** The whole text, as it stands; joined anew only after a change (uncached past [MAX_CACHED_TEXT_CHARS] to avoid pinning giant files). */
    val text: String
        get() {
            if (buffer.length > MAX_CACHED_TEXT_CHARS) {
                if (textRevision != -1L) {
                    joined = ""
                    textRevision = -1L
                }
                return buffer.text
            }
            if (textRevision != buffer.revision) {
                joined = buffer.text
                textRevision = buffer.revision
            }
            return joined
        }
    private var joined = ""
    private var textRevision = -1L

    // Typing runs fold into one undo step while nothing else happens between them.
    private var run: EditKind? = null
    /** The run's gesture of [undo], which a program sharing the stack may have followed with one of its own. */
    private var runGesture: Int? = null

    private var grouping = false

    /** Runs [edits], whatever changes they make, as one undo step named [title]. */
    fun <T> grouped(title: String, edits: () -> T): T {
        if (grouping) return edits()
        endRun()
        grouping = true
        try {
            return undo.group(title, edits)
        } finally {
            grouping = false
        }
    }

    /** Ends the run of typing that undo folds into one step, as moving the caret or any command does. */
    fun endRun() {
        if (run != null) undo.endGesture(runGesture)
        run = null
    }

    /**
     * When each of [selections] was made, a count that only rises, as IntelliJ keeps its carets in the order they were
     * added: the newest is the [primary] one, Escape keeps the oldest and Alt+Shift+J takes the newest away.
     */
    private var ages = longArrayOf(0)
    private var nextAge = 1L

    /** The index of the selection made first, the one Escape keeps. */
    val oldestIndex: Int get() = ages.indices.minBy { ages[it] }

    /** When [selections]' selection [index] was made, by the count [select] keeps. */
    internal fun ageOf(index: Int): Long = ages[index]

    /** Whether a drag or Shift and the arrows select a rectangle of columns, as IntelliJ's column selection mode (Alt+Shift+Insert). */
    var columnMode: Boolean by mutableStateOf(false)

    /** The rectangle of columns last selected, while the selections are still the ones it made. */
    internal var block: CodeCarets.Block? = null

    /** The caret action the last key made, which some ask for to carry on from, as IntelliJ's actions read the last action. */
    internal var lastAction: CodeCarets.Action? = null

    /** The caret action the key before this one made, while a key is handled. */
    internal var actionBefore: CodeCarets.Action? = null

    /** Ctrl pressed twice and held, which Up, Down, Left, Right, Home and End then act on, as IntelliJ's multi-caret keys. */
    internal val doubleCtrl = DoubleModifier()

    /** Clears held modifier gesture state when focus leaves the editor or window. */
    fun clearModifiers() {
        doubleCtrl.reset()
    }

    /** What Alt+J keeps between presses: whether it began from a caret, matching whole words, and whether it last found nothing. */
    internal var wholeWords = false
    internal var notFound = false

    /** Clones' rows away from the caret they were cloned from, and the columns they keep, by age, while cloning goes on. */
    internal val cloneLevels = HashMap<Long, Int>()
    internal val cloneColumns = HashMap<Long, IntArray>()

    /** The view of the editor that had the keyboard last, which commands run from a keymap scroll and page; null where none shows it. */
    var keyboardIn: KeyView? = null

    /** A short note shown under the primary caret, as IntelliJ's editor hints show, until the next key, click or change. */
    var hint: String? by mutableStateOf(null)

    /**
     * Sets the selections to [wanted], made valid: inside the text, in order, overlapping ones joined; [primary] is the
     * one made last. Each keeps when it was made, given in [made] or, where not, found by matching the selections as they
     * stood: the same selection, or the same index where there are as many; others are new.
     */
    fun select(wanted: List<Selection>, primary: Int = wanted.lastIndex, keepRun: Boolean = false, made: LongArray? = null) =
        applySelections(wanted, primary, keepRun, made, reveal = true)

    private fun applySelections(wanted: List<Selection>, primary: Int, keepRun: Boolean, made: LongArray?, reveal: Boolean) {
        if (!keepRun) endRun()
        val primaryCaret = wanted.getOrNull(primary)?.caret
        val born = made ?: agesOf(wanted)
        val clamped = wanted.mapIndexed { index, it -> Selection(buffer.clamp(it.anchor), buffer.clamp(it.caret), it.goal) to born[index] }
        val sorted = clamped.sortedBy { it.first.start }
        val merged = ArrayList<Selection>(sorted.size)
        val mergedAges = ArrayList<Long>(sorted.size)
        for ((selection, age) in sorted) {
            val last = merged.lastOrNull()
            if (last != null && (selection.start < last.end || (selection.start == last.end && (selection.empty || last.empty)))) {
                val start = minOf(last.start, selection.start)
                val end = maxOf(last.end, selection.end)
                val forward = selection.caret >= selection.anchor
                merged[merged.lastIndex] = if (forward) Selection(start, end) else Selection(end, start)
                mergedAges[mergedAges.lastIndex] = minOf(mergedAges.last(), age)
            } else {
                merged += selection
                mergedAges += age
            }
        }
        if (merged.isEmpty()) {
            merged += Selection(Place.START)
            mergedAges += nextAge++
        }
        selections = merged
        // A caret put inside a collapsed region shows it, as IntelliJ's does.
        if (reveal) for (selection in merged) folds.reveal(selection.caret)
        val first = merged.indexOfFirst { primaryCaret != null && it.start <= primaryCaret && primaryCaret <= it.end }.takeIf { it >= 0 } ?: merged.lastIndex
        // The primary selection is the newest.
        if (mergedAges[first] != mergedAges.max()) mergedAges[first] = nextAge++
        ages = mergedAges.toLongArray()
        primaryIndex = first
        // Wherever the caret goes, the view keeps it in sight, as moving by keys or dragging past an edge does.
        if (reveal) reveal()
    }

    /** When each of [wanted] was made: as the same selection was, or the one at its index where there are as many; else now. */
    private fun agesOf(wanted: List<Selection>): LongArray {
        val before = selections
        val used = BooleanArray(before.size)
        val sameCount = wanted.size == before.size
        return LongArray(wanted.size) { index ->
            val same = before.indices.firstOrNull { !used[it] && before[it] == wanted[index] }
                ?: index.takeIf { sameCount && !used[it] }
            if (same != null) {
                used[same] = true
                ages[same]
            } else {
                nextAge++
            }
        }
    }

    /** A new age, later than every selection's: for selections made together, in the order wanted. */
    internal fun newAge(): Long = nextAge++

    /** Puts a single caret at [place], or selects from it to [to]. */
    fun selectOne(place: Place, to: Place = place) = select(listOf(Selection(place, to)))

    /** The text a selection holds. */
    fun selected(selection: Selection): String = buffer.text(selection.start, selection.end)

    /**
     * Replaces what each selection holds by what [replace] gives for it: a [Replacement] of a range of the text, with
     * where its caret goes within what it puts in. Each is made from the last selection to the first, so the earlier
     * ones' places hold, and each selection's new caret moves with the changes made after it. One undo step named by
     * [title], or by [kind] where none is given, folding into the step before it while a typing run goes on.
     */
    fun replaceEach(kind: EditKind, title: String? = null, replace: (Selection) -> Replacement?): Boolean {
        if (readOnly) return false
        val before = selections
        val replacements = before.map { selection ->
            val asked = replace(selection)
            if (asked == null || kind !in FITTED) asked else rows.fitted(buffer, selection, asked, deletes = kind == EditKind.DELETE || kind == EditKind.CUT)
        }
        if (replacements.all { it == null }) return false
        val changes = ArrayList<TextChange>()
        val carets = arrayOfNulls<Selection>(before.size)
        changing = true
        try {
            for (index in before.indices.reversed()) {
                val replacement = replacements[index]
                if (replacement == null) {
                    carets[index] = before[index]
                    continue
                }
                val change = buffer.replace(replacement.from, replacement.to, replacement.text)
                changes += change
                // The carets already worked out lie after this change and move with it.
                for (later in index + 1 until before.size) carets[later] = carets[later]?.let { moved(it, change) }
                val start = change.start
                val caret = placeAfter(start, replacement.text, replacement.caretAt ?: replacement.text.length)
                val anchor = replacement.selectFrom?.let { placeAfter(start, replacement.text, it) } ?: caret
                carets[index] = Selection(anchor, caret)
            }
        } finally {
            changing = false
        }
        commit(kind, changes, before, carets.map { it!! }, title)
        return true
    }

    /**
     * Makes [replacements], ranges of the text as it stands that do not overlap, as one undo step named by [kind]; the
     * selections are then [after], given in the text as it will be.
     */
    fun change(kind: EditKind, replacements: List<Replacement>, after: List<Selection>, title: String? = null): Boolean {
        if (readOnly || replacements.isEmpty()) return false
        val before = selections
        val changes = withChanging { replacements.sortedByDescending { minOf(it.from, it.to) }.map { buffer.replace(it.from, it.to, it.text) } }
        commit(kind, changes, before, after, title)
        return true
    }

    /**
     * Makes [change], worked out on any thread from the text as it stood at [revision] ([TextBuffer.revision]) and
     * [TextChange.prepare]d there, as one undo step named by [kind]: a change of a whole large file (a table's rows
     * sorted) whose lines need no splitting or joining here. The selections are then [after]. False where the text
     * changed since [revision], or it is read-only, and nothing is made.
     */
    fun change(kind: EditKind, change: TextChange, revision: Long, after: List<Selection>, title: String? = null): Boolean {
        if (readOnly || buffer.revision != revision) return false
        val before = selections
        withChanging { buffer.apply(change) }
        commit(kind, listOf(change), before, after, title)
        return true
    }

    private inline fun <T> withChanging(block: () -> T): T {
        changing = true
        return try {
            block()
        } finally {
            changing = false
        }
    }

    /**
     * Puts [text] in place of the whole text, changing only what differs, as one undo step named by [kind]; the
     * carets move with the change, as when a file changes on disk.
     */
    fun setText(text: String, kind: EditKind) {
        if (readOnly) return
        // Read anew from its file, the text saves with the line breaks the file has now, and indents as it does.
        if (kind == EditKind.RELOAD) buffer.lineSeparator = TextBuffer.separatorOf(text)
        val clean = if ('\r' in text) text.replace("\r\n", "\n").replace('\r', '\n') else text
        val old = this.text
        if (old == clean) {
            if (kind == EditKind.RELOAD) indent = CodeActions.guessIndent(buffer, language.indent)
            return
        }
        val prefix = old.commonPrefixWith(clean).length
        var suffix = 0
        val most = minOf(old.length, clean.length) - prefix
        while (suffix < most && old[old.length - 1 - suffix] == clean[clean.length - 1 - suffix]) suffix++
        val from = buffer.placeOf(prefix)
        val to = buffer.placeOf(old.length - suffix)
        val inserted = clean.substring(prefix, clean.length - suffix)
        val change = TextChange(from, buffer.text(from, to), inserted)
        val after = selections.map { Selection(change.map(it.anchor), change.map(it.caret)) }
        change(kind, listOf(Replacement(from, to, inserted)), after)
        if (kind == EditKind.RELOAD) indent = CodeActions.guessIndent(buffer, language.indent)
    }

    /**
     * Puts [text] in place of the whole text, changing only what differs, as an undo step named [title]: a change made
     * to the text from outside it, as a dial beside the code sets a value in it. Such steps of the same [what], made
     * within one gesture of [undo] (a drag of the dial), fold into one; a gesture that leaves the text as it was (a drag
     * given up with Escape) leaves no step. The carets move with the change.
     */
    fun setText(text: String, title: String, what: Any) {
        if (readOnly) return
        val old = this.text
        if (old == text) return
        endRun()
        val prefix = old.commonPrefixWith(text).length
        var suffix = 0
        val most = minOf(old.length, text.length) - prefix
        while (suffix < most && old[old.length - 1 - suffix] == text[text.length - 1 - suffix]) suffix++
        val before = selections
        val put = text.substring(prefix, text.length - suffix)
        val net = NetChange(prefix, old.substring(prefix, old.length - suffix), put)
        val change = withChanging { buffer.replace(buffer.placeOf(prefix), buffer.placeOf(old.length - suffix), put) }
        select(before.map { Selection(change.map(it.anchor), change.map(it.caret)) }, primaryIndex, keepRun = true)
        undo.record(TextEdit(this, EditKind.OTHER, listOf(change), before, selections, title, what, net))
        onChange?.invoke()
    }

    /** Records [changes], made, as an undo step, folding it into a typing run's, and sets the selections to [after]. */
    private fun commit(kind: EditKind, changes: List<TextChange>, before: List<Selection>, after: List<Selection>, title: String? = null) {
        if (grouping) {
            select(after, primaryIndex, keepRun = true)
            undo.record(TextEdit(this, kind, changes, before, selections, title))
            reveal()
            onChange?.invoke()
            return
        }
        // With no gesture open, one made since on the same stack has ended the run's.
        val continuing = run == kind && kind in FOLDING && undo.openGesture != null
        if (!continuing) {
            endRun()
            undo.beginGesture()
            runGesture = undo.openGesture
            run = kind
        }
        select(after, primaryIndex, keepRun = true)
        undo.record(TextEdit(this, kind, changes, before, selections, title))
        if (kind !in FOLDING) endRun()
        reveal()
        onChange?.invoke()
    }

    /** Takes [change], one already made, through [selection]. */
    private fun moved(selection: Selection, change: TextChange): Selection =
        Selection(change.map(selection.anchor, after = true), change.map(selection.caret, after = true), -1)

    /** The place [offset] characters into [text], put at [start]. */
    private fun placeAfter(start: Place, text: String, offset: Int): Place = TextChange.endOf(start, text.substring(0, offset.coerceIn(0, text.length)))

    /** A change one selection asks for: [text] in place of [from] to [to], its caret [caretAt] into it, or selecting from [selectFrom]. */
    data class Replacement(val from: Place, val to: Place, val text: String, val caretAt: Int? = null, val selectFrom: Int? = null)

    /** Undoes or redoes changes it already made, restoring the selections as they were. */
    internal fun restore(changes: List<TextChange>, selections: List<Selection>) {
        withChanging { for (change in changes) buffer.apply(change) }
        if (!closed) select(selections, keepRun = true)
        onChange?.invoke()
    }

    override fun close() {
        closed = true
        bufferSubscription.close()
        joined = ""
        textRevision = -1L
        highlighter.close()
        folds.close()
    }

    companion object {
        /** Upper bound on caching a flat joined copy of [buffer] in [text]. */
        private const val MAX_CACHED_TEXT_CHARS = 1 shl 18

        /** The kinds of change a run of keys folds into one undo step. */
        private val FOLDING = setOf(EditKind.TYPING, EditKind.DELETE)

        /** The kinds of change a view fits to what it draws ([RowMoves.fitted]). */
        private val FITTED = setOf(EditKind.TYPING, EditKind.PASTE, EditKind.CUT, EditKind.DELETE)

        /** How many lines the view moves before [inSight] follows: a fraction of what reads around it ([SpellMarks.AROUND]). */
        const val SIGHT_STEP = 200

        /** The ids of the commands a host's keymap may answer in the editor's place ([keymapCommands]), as its keys page names them. */
        const val CUT = "cut"
        const val COPY = "copy"
        const val PASTE = "paste"
        const val SELECT_ALL = "select-all"
        const val GO_TO_DEFINITION = "go-to-definition"
        const val RENAME = "rename"
        const val FIND_USAGES = "find-usages"
        const val GO_TO_IMPLEMENTATION = "go-to-implementation"
        const val PARAMETER_INFO = "parameter-info"
        const val INSPECT = "inspect"
        const val GO_TO_SYMBOL = "go-to-symbol"
        const val FILE_STRUCTURE = "file-structure"
        const val INTRODUCE_VARIABLE = "introduce-variable"
        const val EXTRACT_FUNCTION = "extract-function"
        const val INLINE = "inline"
        const val FIND = "find"
        const val REPLACE = "replace"
        const val FIND_NEXT = "find-next"
        const val FIND_PREVIOUS = "find-previous"
        const val FIND_IN_FILES = "find-in-files"
        const val COMPLETE = "complete"
        const val SHOW_INTENTIONS = "show-intentions"
    }
}

/**
 * One undo step of a code editor's: the [changes] made, in order, and the selections before and after. A typing run's
 * keys fold into one, until a word ends: typing on after a space begins a new step, as VS Code's undo does.
 */
private class TextEdit(
    private val editor: CodeEditor,
    private val kind: EditKind,
    changes: List<TextChange>,
    private var before: List<Selection>,
    private var after: List<Selection>,
    /** The step's own name, where it has one (an intention's: "Convert to block body"); else its kind's. */
    private val title: String? = null,
    /** What a step made from outside the text changed, which only a step changing the same carries on. */
    private val what: Any? = null,
    /** What such a step changed all told, to tell a drag taken back; null for a step made in the text. */
    private var net: NetChange? = null,
) : Edit {
    private val changes = ArrayList(changes)

    override val name: String get() = title ?: kind.title.loc

    override val changesNothing: Boolean get() = net?.let { it.was == it.now } == true

    override fun apply() = editor.restore(changes, after)

    override fun revert() = editor.restore(changes.asReversed().map { it.inverse() }, before)

    override fun continues(next: Edit): Boolean {
        if (next !is TextEdit || next.editor !== editor || next.kind != kind || next.what != what) return false
        // A word typed after a space begins a step of its own.
        if (kind == EditKind.TYPING) {
            val last = changes.lastOrNull()?.inserted?.lastOrNull()
            val first = next.changes.firstOrNull()?.inserted?.firstOrNull()
            if (last != null && first != null && last.isWhitespace() && !first.isWhitespace()) return false
        }
        return true
    }

    override fun absorb(next: Edit): Boolean {
        if (!continues(next)) return false
        val later = next as TextEdit
        changes += later.changes
        after = later.after
        // [next] is made already, so the editor's buffer is as it left it.
        net = net?.let { first -> later.net?.let { first.then(it, editor.buffer) } }
        return true
    }
}

/** A change of the whole text as one stretch of it: [was], which began [start] characters in, is now [now]. */
private class NetChange(val start: Int, val was: String, val now: String) {
    /** This change and then [next], made to the text this one left, as one; [buffer] holds the text after both. */
    fun then(next: NetChange, buffer: TextBuffer): NetChange {
        val total = buffer.length
        val from = minOf(start, next.start)
        // How much of the end neither touched, counted in the text between the two and in the one after both.
        val between = total - next.now.length + next.was.length
        val end = minOf(between - start - now.length, total - next.start - next.now.length)
        val joined = buffer.text(buffer.placeOf(from), buffer.placeOf(total - end))
        // Taken back, the later change first, to the stretch as it was before either.
        val halfway = joined.replaceRange(next.start - from, next.start - from + next.now.length, next.was)
        val before = halfway.replaceRange(start - from, start - from + now.length, was)
        return NetChange(from, before, joined)
    }
}
