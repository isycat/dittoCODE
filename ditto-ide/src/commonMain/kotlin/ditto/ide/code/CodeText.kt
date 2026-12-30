@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package ditto.ide.code

import kotlinx.atomicfu.locks.synchronized
import kotlinx.atomicfu.locks.SynchronizedObject
import ditto.ide.Bundled
import kotlin.concurrent.Volatile
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontEdging
import org.jetbrains.skia.FontFeature
import org.jetbrains.skia.FontHinting
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Typeface
import org.jetbrains.skia.shaper.ShapingOptions
import kotlinx.atomicfu.locks.withLock
import kotlin.concurrent.atomics.AtomicArray
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.decrementAndFetch
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.concurrent.atomics.atomicArrayOfNulls

/**
 * The faces code is drawn in, at one size in pixels: regular, bold, italic and both, each the family's own where it has
 * one and made from the regular where it has none, as IDEs do; with the measures lines are laid out by.
 */
class CodeFaces private constructor(found: Found, val sizePx: Float, val ligatures: Boolean, lineSpacing: Float, lineHeightPixels: Float?, cellOf: String) : AutoCloseable {
    constructor(families: List<String>, sizePx: Float, ligatures: Boolean, lineSpacing: Float, lineHeightPixels: Float?) :
        this(find(families), sizePx, ligatures, lineSpacing, lineHeightPixels, " ")

    /** The family drawn with: the first of those asked for that is installed. */
    val family: String = found.family

    /** The regular face, for a field that is typed in as these draw. */
    val typeface: Typeface = found.regular

    private val regular: Font
    private val bold: Font
    private val italic: Font
    private val boldItalic: Font

    /** How far a line's text reaches above and below its baseline, and the line's height with its spacing. */
    val ascent: Float
    val descent: Float
    val lineHeight: Float

    /** Where the baseline sits below a line's top, the spacing shared above and below as IDEs share it. */
    val baseline: Float

    /** How wide one character cell is: a space's advance, or a digit's in the interface's letters ([interfaceLetters]). */
    val cell: Float

    private val shaping: ShapingOptions = ShapingOptions.DEFAULT.withFeatures(if (ligatures) emptyArray() else NO_LIGATURES)
    private val shaper = CodeShaper()

    init {
        fun font(style: FontStyle, typeface: Typeface?): Font = Font(typeface ?: found.regular, sizePx).apply {
            edging = FontEdging.SUBPIXEL_ANTI_ALIAS
            hinting = FontHinting.SLIGHT
            isSubpixel = true
            if (typeface == null && style.weight > FontStyle.NORMAL.weight) isEmboldened = true
            if (typeface == null && style.slant != FontStyle.NORMAL.slant) skewX = -0.2f
        }
        regular = font(FontStyle.NORMAL, found.regular)
        bold = font(FontStyle.BOLD, found.bold)
        italic = font(FontStyle.ITALIC, found.italic)
        boldItalic = font(FontStyle.BOLD_ITALIC, found.boldItalic)
        val metrics = regular.metrics
        ascent = -metrics.ascent
        descent = metrics.descent
        val natural = ascent + descent + metrics.leading
        lineHeight = lineHeightPixels ?: kotlin.math.ceil(natural * lineSpacing)
        baseline = kotlin.math.round((lineHeight - (ascent + descent)) / 2f + ascent)
        cell = shaper.shape(cellOf, regular, shaping).use { it.width }
    }

    fun font(bold: Boolean, italic: Boolean): Font = when {
        bold && italic -> boldItalic
        bold -> this.bold
        italic -> this.italic
        else -> regular
    }

    /** [text] shaped in the face [bold] and [italic] say, its ligatures as asked. */
    fun shape(text: String, bold: Boolean, italic: Boolean, cuts: IntArray? = null): ShapedText = shaper.shape(text, font(bold, italic), shaping, cuts)

    /** Lets go of the fonts, once no long line's thread is shaping with them; any that asks after is refused ([FacesClosedException]). */
    override fun close() = shaper.close {
        regular.close()
        bold.close()
        italic.close()
        boldItalic.close()
    }

    /**
     * A family's faces as code is drawn in them: [regular], and its own [bold], [italic] and [boldItalic] where it has
     * them (null where it has none, made from the regular).
     */
    class Found internal constructor(val family: String, val regular: Typeface, val bold: Typeface?, val italic: Typeface?, val boldItalic: Typeface?)

    companion object {
        /**
         * The faces each list of families asked for gives, found once a process. Finding them asks the system's fonts
         * (fontconfig, DirectWrite, Core Text), which took 15% of the IDE's first screen on AWT's event thread (12-02);
         * [find] on another thread first, as the code theme is made ready (CodeThemes), takes that off the start, and
         * every view after the first finds its faces at once.
         */
        private val found = SharedMap<List<String>, Found>()

        /** The faces [families] give: the first installed or carried by the IDE, else the fallbacks, else the first the IDE carries. Any thread; one finds, the others wait for it. */
        fun find(families: List<String>): Found {
            val asked = families.toList()
            // Finding none is not kept: a page may be given the IDE's files after code was first measured.
            return found.getOrPut(asked, ::look).also { if (it.family.isEmpty()) found.remove(asked) }
        }

        private fun look(families: List<String>): Found {
            val system = FontMgr.default
            // Each family asked for, installed or else carried by the IDE; then the fallbacks.
            val (family, face, manager) = families.firstNotNullOfOrNull { name ->
                system.matchFamilyStyle(name, FontStyle.NORMAL)?.takeIf { it.familyName.equals(name, ignoreCase = true) }?.let { Triple(name, it, system) }
                    ?: BundledFonts.manager(name)?.let { bundled -> bundled.matchFamilyStyle(name, FontStyle.NORMAL)?.let { Triple(name, it, bundled) } }
            }
                ?: FALLBACK.firstNotNullOfOrNull { name -> system.matchFamilyStyle(name, FontStyle.NORMAL)?.let { Triple(name, it, system) } }
                // A system with no monospaced font of those (a browser's page has no system fonts at all): one the IDE carries.
                ?: BundledFonts.families.firstNotNullOfOrNull { name ->
                    BundledFonts.manager(name)?.let { bundled -> bundled.matchFamilyStyle(name, FontStyle.NORMAL)?.let { Triple(name, it, bundled) } }
                }
                ?: Triple("", system.legacyMakeTypeface("", FontStyle.NORMAL) ?: Typeface.makeEmpty(), system)
            fun styled(style: FontStyle): Typeface? = manager.matchFamilyStyle(family, style)
                ?.takeIf { it.fontStyle.weight.value >= style.weight.value - 100 && (it.fontStyle.slant != FontStyle.NORMAL.slant) == (style.slant != FontStyle.NORMAL.slant) }
            return Found(family, face, styled(FontStyle.BOLD), styled(FontStyle.ITALIC), styled(FontStyle.BOLD_ITALIC))
        }

        /** The ditto design standard's letters, semibold for bold: the font its parts write in; the system's where a program carries none. */
        private val letters: Found by lazy {
            val flex = Bundled.bytes("ditto-fonts/roboto-flex.ttf")?.let { FontMgr.default.makeFromData(org.jetbrains.skia.Data.makeFromBytes(it)) }
            if (flex == null) find(emptyList())
            else Found(flex.familyName, flex, flex.makeClone(org.jetbrains.skia.FontVariation("wght", 600f)), null, null)
        }

        /** What a table's cells are drawn in: the interface's letters, [sizePx] large. */
        fun interfaceLetters(sizePx: Float) = CodeFaces(letters, sizePx, ligatures = true, lineSpacing = 1f, lineHeightPixels = null, cellOf = "0")

        /** The monospaced families tried when none asked for is installed, as Compose's own monospace finds one. */
        val FALLBACK = listOf("JetBrains Mono", "Cascadia Mono", "Consolas", "Menlo", "SF Mono", "DejaVu Sans Mono", "Liberation Mono", "Courier New")

        private val NO_LIGATURES: Array<FontFeature> = FontFeature.parse("-liga -calt -dlig")
    }
}

/**
 * The code fonts the IDE carries, used where one is asked for and not installed: Source Code Pro (Adobe) and the five
 * Monaspace families (GitHub Next), each regular, italic, bold and bold italic, under the SIL Open Font License 1.1
 * (licences beside them in `fonts/`). A family's files are read the first time it is asked for.
 */
object BundledFonts : SynchronizedObject() {
    private val files = mapOf(
        "Source Code Pro" to listOf("SourceCodePro-Regular.ttf", "SourceCodePro-It.ttf", "SourceCodePro-Bold.ttf", "SourceCodePro-BoldIt.ttf"),
    ) + listOf("Neon", "Argon", "Xenon", "Radon", "Krypton").associate { kind ->
        "Monaspace $kind" to listOf("Regular", "Italic", "Bold", "BoldItalic").map { "Monaspace$kind-$it.otf" }
    }

    /** The families carried, by name. */
    val families: List<String> = files.keys.toList()

    private val provider = org.jetbrains.skia.paragraph.TypefaceFontProvider()
    private val read = HashSet<String>()

    /** What finds [family]'s faces, its files read on first use; null where the IDE does not carry it. */
    fun manager(family: String): FontMgr? = synchronized(this) {
        val name = files.keys.firstOrNull { it.equals(family, ignoreCase = true) } ?: return null
        if (name !in read) {
            val faces = files.getValue(name).mapNotNull { Bundled.bytes("fonts/$it") }
            // Asked for again where its files are not there yet, as in a page before they are fetched.
            if (faces.isNotEmpty()) read += name
            for (bytes in faces) FontMgr.default.makeFromData(org.jetbrains.skia.Data.makeFromBytes(bytes))?.let { provider.registerTypeface(it, name) }
        }
        provider
    }

    /** The bytes of [family]'s face, [bold] and [italic] as said, for a text layout that takes fonts as files; null where the IDE does not carry it. */
    fun bytes(family: String, bold: Boolean, italic: Boolean): ByteArray? {
        val name = files.keys.firstOrNull { it.equals(family, ignoreCase = true) } ?: return null
        // Regular, italic, bold, bold italic, as each family's files are listed.
        return Bundled.bytes("fonts/" + files.getValue(name)[(if (bold) 2 else 0) + (if (italic) 1 else 0)])
    }
}

/** A hint drawn in a line before the text at [column]: a parameter's name before its argument. */
data class LineHint(val column: Int, val text: String) {
    /** The cells it takes in wrapping: its text and a cell for its padding and gap. */
    val cells: Int get() = text.length + 1
}

/**
 * One line laid out: its spans, each shaped once, from where it is drawn across; tabs reach their next stop. A line's
 * layout is kept while its text and colours stand, so drawing it again only draws.
 *
 * A line longer than [LONG_LINE] characters (a minified file's one line, a log's) is cut into pieces of about [PIECE]
 * characters, after a space where there is one, as browsers shape text word by word. Its pieces are shaped as they come
 * into view ([showing], [showingColumns]) and, all of them in order, on a thread of their own, so neither opening nor
 * scrolling it waits for the whole: until a piece is shaped it takes a cell a character, and once it is, the pieces
 * after it move to where it ends ([adopt]). The view asks for what it shows before it draws, so what shows is always
 * shaped.
 */
class LaidLine(
    val text: String, val tokens: IntArray, val runs: Array<Run>, width: Float, val hints: List<LineHint> = emptyList(),
    private val faces: CodeFaces? = null,
    private val styles: Map<Int, TokenStyle> = emptyMap(),
) : AutoCloseable {
    /** Where a piece of several spans is cut between them, as offsets in it, so each draws in its colour; null for one span. */
    private fun cutsOf(run: Run): IntArray? {
        if (run.firstToken < 0) return null
        var count = 0
        parts(run) { _, _, _ -> count++ }
        val cuts = IntArray(count - 1)
        var k = 0
        parts(run) { start, _, _ -> if (start > run.start) cuts[k++] = start - run.start }
        return cuts
    }

    /**
     * [run], a piece of several spans, shaped with each span's glyphs apart ([ShapedText.parts]), so each draws in its
     * colour: made as it is first drawn and kept with the line, as only what shows needs it. Null for a run of one span.
     */
    fun coloured(run: Run): ShapedText? {
        if (run.firstToken < 0) return null
        run.shaped?.takeIf { it.parts != null }?.let { return it }
        run.coloured?.let { return it }
        if (closed) return null
        return LongLines.forView { faces!!.shape(text.substring(run.start, run.end), run.style.bold, run.style.italic, cutsOf(run)) }.also { run.coloured = it }
    }

    /** The style a key of a piece's spans draws in ([parts]). */
    fun styleOf(key: Int): TokenStyle = styles[key] ?: TokenStyle.PLAIN

    /**
     * Each part of [run] drawn in one style, in order: the run itself, or for a long line's piece of several spans, each
     * span and each stretch between them (plain, key -1), read from the line's tokens where they are.
     */
    internal inline fun parts(run: Run, part: (start: Int, end: Int, key: Int) -> Unit) {
        var t = run.firstToken
        if (t < 0) return part(run.start, run.end, run.key)
        var at = run.start
        while (at < run.end) {
            if (t >= tokens.size || tokens[t] >= run.end) {
                part(at, run.end, -1)
                return
            }
            val start = tokens[t].coerceIn(at, run.end)
            val end = tokens[t + 1].coerceIn(start, run.end)
            if (start > at) part(at, start, -1)
            if (end > start) part(start, end, tokens[t + 2])
            at = end
            t += 3
        }
    }

    /** How far across column [column], inside [run], is drawn: as [x], without looking for the run. */
    fun xIn(run: Run, column: Int): Float {
        val shaped = run.shaped ?: return if (column <= run.start) run.x else if (run.tab) run.x + run.width else run.x + (column - run.start) * run.width / (run.end - run.start)
        return run.x + shaped.coordAt(column - run.start)
    }

    /**
     * A span of the line from [start] to just before [end], drawn from [x] and [width] across in [style], the style of
     * its token's [key] (-1 for plain text); a tab's span has no [shaped] text, nor has a long line's piece not shaped yet.
     */
    class Run(
        val start: Int, val end: Int, x: Float, width: Float, val style: TokenStyle, shaped: ShapedText?, val key: Int = -1,
        /** A hint's span: no text of the line (it stands at [start], [end] the same), its [shaped] text drawn [inset] in from [x]. */
        val hint: Boolean = false, val inset: Float = 0f,
        /** How far past its end the next span begins: a hint's gap. */
        internal val gap: Float = 0f,
        /** Whether it is a tab's span, which reaches the next stop. */
        internal val tab: Boolean = false,
        /**
         * Where a long line's piece holds several tokens' spans, all in one face ([style]'s bold and italic), the index
         * in the line's tokens of the first of them: each draws in its key's style ([LaidLine.parts]). -1 where the run
         * is one span, in [style].
         */
        internal val firstToken: Int = -1,
    ) {
        var x: Float = x
            internal set
        var width: Float = width
            internal set
        var shaped: ShapedText? = shaped
            internal set

        // A piece of several spans shaped again with its glyphs apart by span, as it is drawn ([LaidLine.coloured]).
        internal var coloured: ShapedText? = null

        /** This span, [delta] columns along, from [x] and [width] across, not shaped: for another line's layout to shape. */
        internal fun unshaped(delta: Int, x: Float, width: Float) =
            Run(start + delta, end + delta, x, width, style, null, key, hint, inset, gap, tab, firstToken)
    }

    /** How wide the line is. */
    var width: Float = width
        private set

    /** A long line's pieces shaped on the thread of their own, by span, for the view to take ([adopt]). */
    private val done = if (faces == null) null else atomicArrayOfNulls<ShapedText>(runs.size)
    private val produced = AtomicInt(0)

    // The first and last spans shaped since the view last took them, kept under [lock]: what it takes is looked for
    // between them alone, not through the rest of a line of a million spans each time.
    private var lowest = Int.MAX_VALUE
    private var highest = -1
    private var adopted = 0
    private var unshaped = if (faces == null) 0 else runs.count { it.shaped == null && !it.tab }
    @Volatile private var closed = false
    private val lock = fairLock()

    /** Whether some of its pieces are not shaped yet (a long line, as it opens). */
    val pending: Boolean get() = unshaped > 0

    /** Index of the span column [column] is in: the first whose end is past it, or the count of spans. */
    private fun runAt(column: Int): Int {
        var lo = 0
        var hi = runs.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (runs[mid].end > column) hi = mid else lo = mid + 1
        }
        return lo
    }

    /** Index of the first span reaching past [x], or the count of spans: where drawing from [x] across begins. */
    fun runFrom(x: Float): Int {
        var lo = 0
        var hi = runs.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (runs[mid].x + runs[mid].width > x) hi = mid else lo = mid + 1
        }
        return lo
    }

    /** How far across column [column] is drawn. */
    fun x(column: Int): Float {
        if (runs.isEmpty() || column <= 0) return 0f
        val i = runAt(column)
        if (i == runs.size) return width
        val run = runs[i]
        val shaped = run.shaped ?: return if (column <= run.start) run.x else if (run.tab) run.x + run.width else run.x + (column - run.start) * run.width / (run.end - run.start)
        return run.x + shaped.coordAt(column - run.start)
    }

    /** Where column [column]'s text begins with the hints before it: a wrapped row that begins there begins with them. */
    fun xStart(column: Int): Float {
        // The spans reaching column, the hints standing at it among them.
        var i = runAt(column - 1)
        while (i < runs.size && runs[i].start <= column) {
            if (runs[i].hint && runs[i].start == column) return runs[i].x
            i++
        }
        return x(column)
    }

    /** The column nearest to [x], as a click there puts the caret. */
    fun column(x: Float): Int {
        if (x <= 0f || runs.isEmpty()) return 0
        val i = runFrom(x)
        if (i == runs.size) return text.length
        val run = runs[i]
        val shaped = run.shaped ?: return if (run.tab) (if (x - run.x < run.width / 2) run.start else run.end)
        // A piece not shaped yet: the column its cell a character puts there.
        else run.start + kotlin.math.round((x - run.x) / run.width * (run.end - run.start)).toInt().coerceIn(0, run.end - run.start)
        return run.start + shaped.offsetAt(x - run.x).coerceIn(0, run.end - run.start)
    }

    // The spans the view last showed, kept to [SHOWN] at most: what [giveShapes] gives, as what else the line holds is
    // shaped again on the line's own thread, not on the view's.
    @Volatile private var shownFrom = 0
    @Volatile private var shownTo = -1

    private fun shown(from: Int, to: Int) {
        if (done == null || to < from) return
        var a = from
        var b = to
        // Rows drawn one after another join; elsewhere the view has moved, and what it showed before is let go.
        if (from <= shownTo + 1 && to >= shownFrom - 1) {
            a = kotlin.math.min(from, shownFrom)
            b = kotlin.math.max(to, shownTo)
            if (b - a >= SHOWN) if (to >= shownTo) a = b - SHOWN + 1 else b = a + SHOWN - 1
        }
        shownFrom = a
        shownTo = b
    }

    /** Shapes the pieces between [fromX] and [toX] across that are not shaped yet, so they draw as they are. */
    fun showing(fromX: Float, toX: Float) {
        if (done != null) shown(runFrom(fromX), runFrom(toX))
        if (unshaped == 0) return
        LongLines.forView { showingNow(fromX, toX) }
    }

    private fun showingNow(fromX: Float, toX: Float) {
        // Shaping a piece moves those after it, so what lies in the range is looked at again until all of it is shaped:
        // each pass shapes one more at least, so it ends.
        while (true) {
            var shapedAny = false
            var i = runFrom(fromX)
            while (i < runs.size && runs[i].x < toX) {
                if (shape(i)) shapedAny = true
                i++
            }
            if (!shapedAny) return
            adopt()
        }
    }

    /** Shapes the pieces holding columns [from] to [to] that are not shaped yet; whether that moved any span. */
    fun showingColumns(from: Int, to: Int): Boolean {
        if (done != null) shown(runAt(from - 1), runAt(to))
        if (unshaped == 0) return false
        return LongLines.forView { showingColumnsNow(from, to) }
    }

    private fun showingColumnsNow(from: Int, to: Int): Boolean {
        var i = runAt(from - 1)
        var shapedAny = false
        while (i < runs.size && runs[i].start <= to) {
            if (shape(i)) shapedAny = true
            i++
        }
        return shapedAny && adopt()
    }

    /** Shapes span [i] here and now, where it is a piece not shaped yet; whether it did. */
    private fun shape(i: Int): Boolean {
        val run = runs[i]
        if (run.shaped != null || run.tab || done == null || done.loadAt(i) != null) return false
        // Shaped to be drawn now: a piece of several spans with its glyphs apart by span, as [coloured] would have it.
        return shapeInto(done, i, cut = true)
    }

    /**
     * Shapes span [i] into [done] where nothing has yet, on whichever thread asks; false once the line is closed. It
     * shapes and keeps under the line's [lock], so [close] never frees what is being made or misses what was. The lock
     * is fair: the view waits for at most the piece being shaped, never for the line's thread to finish the line.
     */
    private fun shapeInto(done: AtomicArray<ShapedText?>, i: Int, cut: Boolean = false): Boolean = lock.withLock {
        if (closed) return false
        if (done.loadAt(i) != null) return true
        val run = runs[i]
        val shaped = try {
            faces!!.shape(text.substring(run.start, run.end), run.style.bold, run.style.italic, if (cut) cutsOf(run) else null)
        } catch (_: FacesClosedException) {
            // The view let go of the faces before the line: the line is going too, so its shaping stops.
            return false
        }
        done.storeAt(i, shaped)
        if (i < lowest) lowest = i
        if (i > highest) highest = i
        produced.incrementAndFetch()
        true
    }

    /**
     * Takes the pieces shaped since it last did into the line, the spans after each moved to where it now ends; whether
     * anything moved. The view calls it as it reads the line, on its own thread, so the spans change only there.
     */
    fun adopt(): Boolean {
        val done = done ?: return false
        val now = produced.load()
        if (now == adopted) return false
        adopted = now
        // The first span whose width came out other than the cell a character it was taken at: those after it move.
        var first = -1
        var from = 0
        var to = 0
        lock.withLock {
            from = lowest
            to = highest + 1
            lowest = Int.MAX_VALUE
            highest = -1
        }
        for (i in from until to) {
            val run = runs[i]
            if (run.shaped != null || run.tab) continue
            val shaped = done.loadAt(i) ?: continue
            run.shaped = shaped
            if (first < 0 && shaped.width != run.width) first = i
            run.width = shaped.width
            unshaped--
        }
        if (first < 0) return false
        // Every span from there begins where the one before it ends; a tab reaches its next stop.
        val tabStop = faces!!.cell * CodeActions.TAB_SIZE
        var x = runs[first].x
        for (i in first until runs.size) {
            val run = runs[i]
            run.x = x
            if (run.tab) run.width = (kotlin.math.floor(x / tabStop + 1e-3f) + 1) * tabStop - x
            x += run.width + run.gap
        }
        width = x
        return true
    }

    /**
     * This long line's layout made over for [text]: this line's text with the [removed] characters from [column] put in
     * place of by [inserted] ones, as a key does. The pieces before the edit stand as they are and those after it move
     * along with it, each with its shaped text, which this layout gives up (it shapes them again where it is drawn
     * again); only those the edit touched are cut again, and shaped as they show. A pass over the pieces and the tokens, not
     * over the text. Their colours and underlines move with the text they were read for until it is read again. Null where that
     * cannot be done: a line with hints, or an edit by a tab or between faces.
     */
    internal fun edited(text: String, column: Int, removed: Int, inserted: Int, progress: (() -> Unit)?): LaidLine? {
        val faces = faces ?: return null
        if (hints.isNotEmpty() || runs.isEmpty() || text.length <= LONG_LINE || this.text.length - removed + inserted != text.length) return null
        val delta = inserted - removed
        val a = runAt(column - 1).coerceAtMost(runs.size - 1)
        val b = runAt(column + removed).coerceAtMost(runs.size - 1)
        val face = runs[a].style
        for (i in a..b) {
            val run = runs[i]
            if (run.tab || run.hint || run.style.bold != face.bold || run.style.italic != face.italic) return null
        }
        var first = -1
        for (i in a..b) if (runs[i].firstToken >= 0) { first = runs[i].firstToken; break }
        val out = ArrayList<Run>(runs.size + 2)
        var x = runs[a].x
        lock.lock()
        try {
            if (closed) return null
            for (i in 0 until a) out += given(i, 0, runs[i].x, runs[i].width)
            // The pieces the edit touched, cut again, a cell a character until they are shaped.
            var at = runs[a].start
            val to = runs[b].end + delta
            while (at < to) {
                val end = pieceEnd(text, at, to)
                val width = (end - at) * faces.cell
                out += Run(at, end, x, width, if (first < 0) runs[a].style else face, null, if (first < 0) runs[a].key else -1, firstToken = first)
                x += width
                at = end
            }
            // Those after it, moved along: a tab to its next stop from where it now begins.
            val tabStop = faces.cell * CodeActions.TAB_SIZE
            for (i in b + 1 until runs.size) {
                val run = runs[i]
                val width = if (run.tab) (kotlin.math.floor(x / tabStop + 1e-3f) + 1) * tabStop - x else run.width
                out += given(i, delta, x, width)
                x += width + run.gap
            }
        } finally {
            lock.unlock()
        }
        return LaidLine(text, movedSpans(tokens, column, column + removed, column + inserted), out.toTypedArray(), x, hints, faces, styles).also { it.shapeAway(progress) }
    }

    /**
     * Gives [to], this line's text laid out in other colours, the pieces this layout has shaped that stand in it as they
     * stand here (the same characters, in the same face, cut between its spans at the same places), so what was drawn
     * is not shaped again for the colours to change; it moves them into place as it does what its own thread shapes.
     * This layout shapes them again where it is drawn again.
     */
    internal fun giveShapes(to: LaidLine) {
        if (to.text !== text || to.done == null || done == null) return
        lock.withLock {
            if (closed) return
            to.lock.withLock {
                if (to.closed) return
                for (i in kotlin.math.max(0, shownFrom)..kotlin.math.min(runs.size - 1, shownTo)) {
                    val run = runs[i]
                    val shaped = run.shaped ?: continue
                    if (run.tab || run.hint) continue
                    val j = to.runAt(run.start)
                    if (j >= to.runs.size) continue
                    val other = to.runs[j]
                    if (other.start != run.start || other.end != run.end || other.tab || other.shaped != null || to.done.loadAt(j) != null) continue
                    if (other.style.bold != run.style.bold || other.style.italic != run.style.italic) continue
                    // Shaped apart by span, it is drawn in the new colours only where they part the piece as the old did.
                    val sameCuts = cutsOf(run).contentEquals(to.cutsOf(other))
                    if (shaped.parts != null && !sameCuts) continue
                    to.done.storeAt(j, shaped)
                    if (sameCuts) other.coloured = run.coloured else run.coloured?.close()
                    if (j < to.lowest) to.lowest = j
                    if (j > to.highest) to.highest = j
                    to.produced.incrementAndFetch()
                    run.shaped = null
                    run.coloured = null
                    done.storeAt(i, null)
                    unshaped++
                }
            }
        }
    }

    /**
     * Span [i] for another layout, [delta] columns along, from [x] and [width] across, with what it was shaped as, which
     * this layout no longer holds: it is shaped again where this layout is drawn again. Under [lock].
     */
    private fun given(i: Int, delta: Int, x: Float, width: Float): Run {
        val run = runs[i]
        val out = run.unshaped(delta, x, width)
        val adopted = run.shaped != null
        val shaped = run.shaped ?: done?.loadAt(i)
        if (shaped != null && !run.tab && width == shaped.width) {
            out.shaped = shaped
            out.coloured = run.coloured
            run.shaped = null
            run.coloured = null
            done?.storeAt(i, null)
            if (adopted) unshaped++
        }
        return out
    }

    /** Shapes its pieces in order on [LongLines]' thread, telling [progress] now and then, as long as it is open. */
    private fun shapeAway(progress: (() -> Unit)?) {
        val done = done ?: return
        LongLines.worker.execute {
            var told = nanoTime()
            for (i in runs.indices) {
                if (closed) return@execute
                val run = runs[i]
                if (run.tab || run.shaped != null || done.loadAt(i) != null) continue
                while (LongLines.viewShaping.load() > 0 && !closed) restNanos(VIEW_WAIT_NANOS)
                if (!shapeInto(done, i)) return@execute
                if (nanoTime() - told > PROGRESS_NANOS) {
                    told = nanoTime()
                    progress?.invoke()
                }
            }
            progress?.invoke()
        }
    }

    override fun close() {
        lock.withLock {
            if (closed) return
            closed = true
            if (done != null) for (i in runs.indices) if (runs[i].shaped == null) done.exchangeAt(i, null)?.close()
        }
        for (run in runs) {
            run.shaped?.close()
            run.coloured?.close()
        }
    }

    companion object {
        /** A hint's side padding and the gap after it, in cells. */
        const val HINT_PADDING = 0.3f
        const val HINT_GAP = 0.15f

        /** The length past which a line is shaped in pieces as it shows, not whole as it opens. */
        const val LONG_LINE = 10_000

        /** About how many characters a long line's piece holds. */
        const val PIECE = 256

        /** At most how many of a long line's pieces it keeps as last shown: more than a screen of them wrapped. */
        private const val SHOWN = 512

        // Keys whose styles a long line's layout holds in an array, by key; any past them in a map.
        private const val STYLES_HELD = 4096

        /**
         * Where the face changes along a line coloured by [tokens], [n] characters long: each stretch's start into
         * [cuts] and the style it is shaped in into [faces], each key's face looked up once. Its own method, kept small,
         * as a pass over a million spans has to compile to be quick.
         */
        private fun faceStretches(tokens: IntArray, n: Int, plain: TokenStyle, styleOf: (Int) -> TokenStyle, cuts: ArrayList<Int>, faces: ArrayList<TokenStyle>) {
            val faceOf = ByteArray(STYLES_HELD)
            val plainFace = faceCode(plain)
            var face = -1
            var at = 0
            var i = 0
            while (i < tokens.size) {
                val start = tokens[i].coerceIn(at, n)
                val end = tokens[i + 1].coerceIn(start, n)
                if (start > at && face != plainFace) {
                    cuts += at
                    faces += plain
                    face = plainFace
                }
                if (end > start) {
                    val key = tokens[i + 2]
                    var f = if (key in 0 until STYLES_HELD) faceOf[key].toInt() else 0
                    if (f == 0) {
                        f = faceCode(styleOf(key))
                        if (key in 0 until STYLES_HELD) faceOf[key] = f.toByte()
                    }
                    if (f != face) {
                        cuts += start
                        faces += styleOf(key)
                        face = f
                    }
                }
                at = end
                i += 3
            }
            if (at < n && face != plainFace) {
                cuts += at
                faces += plain
            }
        }

        /** The index from [token] on of the first of [tokens] reaching past [column]. */
        private fun passed(tokens: IntArray, token: Int, column: Int): Int {
            var t = token
            while (t < tokens.size && tokens[t + 1] <= column) t += 3
            return t
        }

        /** A style's face as a code from 1: regular, bold, italic, bold italic. */
        private fun faceCode(style: TokenStyle): Int = 1 + (if (style.bold) 1 else 0) + (if (style.italic) 2 else 0)

        /** How often the thread shaping a long line tells the view it has more, in nanoseconds. */
        private const val PROGRESS_NANOS = 30_000_000L

        // How long the shaping thread waits between looks while a view shapes what it shows.
        private const val VIEW_WAIT_NANOS = 200_000L

        /**
         * Where a long line's piece from [from] ends, short of [end]: after a space where one lies in its last half, else
         * between two letters or digits (where no font joins glyphs), else at the first boundary that splits no character
         * or cluster mark.
         */
        internal fun pieceEnd(text: String, from: Int, end: Int): Int {
            if (end - from <= PIECE) return end
            val limit = from + PIECE
            val least = from + PIECE / 2
            for (i in limit downTo least) if (text[i - 1] == ' ') return i
            for (i in limit downTo least) if (text[i - 1].isLetterOrDigit() && text[i].isLetterOrDigit()) return i
            for (i in limit until end) if (splits(text, i)) return i
            return end
        }

        /** Whether a cut before [i] leaves every character and the marks, joiners and selectors on it whole. */
        private fun splits(text: String, i: Int): Boolean {
            val c = text[i]
            if (c.isLowSurrogate() || c == '\u200D' || text[i - 1] == '\u200D' || c in '\uFE00'..'\uFE0F') return false
            return !Unicode.isMark(codePointAt(text, i))
        }

        /**
         * [text] laid out in [faces], coloured as [tokens] say through [style]. A long line's pieces are shaped as it
         * shows them and on a thread of their own, which tells [progress] as it shapes more.
         */
        fun lay(
            text: String, tokens: IntArray, faces: CodeFaces, style: (Int) -> TokenStyle, plain: TokenStyle, hints: List<LineHint> = emptyList(),
            progress: (() -> Unit)? = null,
        ): LaidLine {
            val long = text.length > LONG_LINE
            val runs = ArrayList<Run>()
            var x = 0f
            var nextHint = 0
            val tabStop = faces.cell * CodeActions.TAB_SIZE
            // The first tab at or after where the spans have come to, looked for again only once passed: spans come in
            // order, so a line with no tab is looked through once, not once a span.
            var nextTab = -1
            // A long line is laid out by stretches of spans in one face, each cut into pieces across its spans, a piece
            // pointing at its first token ([Run.firstToken]) rather than a run made a span: the index of the first token
            // reaching past where the pieces have come to.
            var stretched = false
            var token = 0
            // The token the piece or tab [from, to) begins in, after the spans before it: -1 where it is all one span
            // (its key then the second), else the first token's index.
            var pieceKey = -1
            fun pieceFirst(from: Int, to: Int): Int {
                token = passed(tokens, token, from)
                if (token >= tokens.size || tokens[token] >= to) {
                    pieceKey = -1
                    return -1
                }
                if (tokens[token] <= from && tokens[token + 1] >= to) {
                    pieceKey = tokens[token + 2]
                    return -1
                }
                pieceKey = if (tokens[token] <= from) tokens[token + 2] else -1
                return token
            }
            // Each key's style, looked up once a key rather than once a span.
            val known = arrayOfNulls<TokenStyle>(STYLES_HELD)
            val styles = HashMap<Int, TokenStyle>()
            fun styleOf(key: Int): TokenStyle {
                if (key < 0) return plain
                if (key < STYLES_HELD) known[key]?.let { return it }
                return styles.getOrPut(key) { style(key) }.also { if (key < STYLES_HELD) known[key] = it }
            }
            fun add(start: Int, end: Int, runStyle: TokenStyle, key: Int) {
                var from = start
                while (from < end) {
                    if (nextTab in 0 until from) nextTab = -1
                    if (nextTab == -1) nextTab = text.indexOf('\t', from).let { if (it < 0) text.length else it }
                    val tab = if (nextTab >= end) end else nextTab
                    if (tab > from) {
                        if (long) {
                            // Pieces not shaped yet, a cell a character until they are.
                            var at = from
                            while (at < tab) {
                                val to = pieceEnd(text, at, tab)
                                val width = (to - at) * faces.cell
                                if (stretched) {
                                    val first = pieceFirst(at, to)
                                    runs += Run(at, to, x, width, if (first < 0) styleOf(pieceKey) else runStyle, null, pieceKey, firstToken = first)
                                } else {
                                    runs += Run(at, to, x, width, runStyle, null, key)
                                }
                                x += width
                                at = to
                            }
                        } else {
                            val shaped = faces.shape(text.substring(from, tab), runStyle.bold, runStyle.italic)
                            runs += Run(from, tab, x, shaped.width, runStyle, shaped, key)
                            x += shaped.width
                        }
                    }
                    if (tab < end) {
                        val next = (kotlin.math.floor(x / tabStop + 1e-3f) + 1) * tabStop
                        if (stretched) pieceFirst(tab, tab + 1)
                        val tabKey = if (stretched) pieceKey else key
                        runs += Run(tab, tab + 1, x, next - x, if (stretched) styleOf(tabKey) else runStyle, null, tabKey, tab = true)
                        x = next
                        from = tab + 1
                    } else {
                        from = end
                    }
                }
            }
            // A hint stands before the text at its column, in no column of its own: the text after it is drawn further across.
            fun hint(hint: LineHint) {
                val shaped = faces.shape(hint.text, bold = false, italic = false)
                val pad = faces.cell * HINT_PADDING
                val width = shaped.width + 2 * pad
                val gap = faces.cell * HINT_GAP
                runs += Run(hint.column, hint.column, x, width, plain, shaped, hint = true, inset = pad, gap = gap)
                x += width + gap
            }
            // [add] over [start, end), split where hints go and with them before the text at their columns.
            fun addWithHints(start: Int, end: Int, runStyle: TokenStyle, key: Int) {
                var from = start
                while (true) {
                    while (nextHint < hints.size && hints[nextHint].column <= from) hint(hints[nextHint++])
                    val cut = if (nextHint < hints.size && hints[nextHint].column < end) hints[nextHint].column else end
                    if (from < cut) add(from, cut, runStyle, key)
                    from = cut
                    if (from >= end) break
                }
            }
            if (long) {
                // A long line laid out by stretches of spans in one face, its pieces across their spans: a piece a few
                // hundred characters, not a run a token, as a minified file's line has a million of those.
                stretched = true
                // Where the face changes, found in one pass over the tokens with each key's face looked up once: the
                // stretches, as `[from, to)` pairs, and the style each is shaped in.
                val n = text.length
                val cuts = ArrayList<Int>()
                val stretchStyles = ArrayList<TokenStyle>()
                faceStretches(tokens, n, plain, ::styleOf, cuts, stretchStyles)
                for (k in cuts.indices) addWithHints(cuts[k], if (k + 1 < cuts.size) cuts[k + 1] else n, stretchStyles[k], -1)
            } else {
                var at = 0
                var i = 0
                while (i < tokens.size) {
                    val start = tokens[i].coerceIn(at, text.length)
                    val end = tokens[i + 1].coerceIn(start, text.length)
                    if (start > at) addWithHints(at, start, plain, -1)
                    addWithHints(start, end, style(tokens[i + 2]), tokens[i + 2])
                    at = end
                    i += 3
                }
                if (at < text.length) addWithHints(at, text.length, plain, -1)
            }
            while (nextHint < hints.size) hint(hints[nextHint++])
            return LaidLine(text, tokens, runs.toTypedArray(), x, hints, if (long) faces else null, if (long) styles + (-1 to plain) else emptyMap())
                .also { if (long) it.shapeAway(progress) }
        }
    }
}

/** The threads long lines are shaped, read and wrapped on, away from the view's. */
internal object LongLines {
    /** Shapes the pieces of long lines not drawn yet. */
    val worker = WorkThread("ditto long lines")

    /** Reads long lines' colours ([Highlighter]), apart from shaping, so a line's colours never wait on another's shaping. */
    val reader = WorkThread("ditto long lines reading")

    /** Wraps long lines into rows ([WrapRows]). */
    val wrapper = WorkThread("ditto long lines wrapping")

    /** Lays long lines out again in their new colours ([LineLayouts]), so their tokens are not gone through on the view's. */
    val layer = WorkThread("ditto long lines laying out")

    /**
     * How many views are shaping what they show: the shaping thread waits while any is, so the view takes the shaper
     * between none of its pieces, rather than once a piece, as a frame shapes tens of them.
     */
    val viewShaping = AtomicInt(0)

    /** Runs [block], a view shaping what it shows, ahead of the shaping thread. */
    inline fun <T> forView(block: () -> T): T {
        viewShaping.incrementAndFetch()
        try {
            return block()
        } finally {
            viewShaping.decrementAndFetch()
        }
    }
}

/**
 * The lines laid out lately, by their text, so a line scrolled back into view or a line like another (`    }`) is shaped
 * once. What has not been drawn for a while is let go once there are many.
 *
 * A long line ([LaidLine.LONG_LINE]) is looked for by the very text and tokens it was laid out with, never by hashing
 * or comparing its text, and never laid out on the view's thread after its first: typed into, its layout follows the
 * edit ([LaidLine.edited]); given new colours, it is laid out in them on [LongLines.layer], the layout it had drawn
 * until then, and [progress] told when the new one stands.
 */
class LineLayouts : AutoCloseable {
    // Counts the layouts given, so the long line's layout given last is known from one laid out since but not yet drawn.
    private var given = 0L

    /** Told, on a long line's thread, when a long line laid out in new colours stands, for the view to draw it. */
    @Volatile
    var progress: (() -> Unit)? = null

    private class Entry(val laid: LaidLine, var used: Long) {
        var givenAt = 0L

        // A long line's layout whose shapes a layout of it in newer colours took: it goes, and nothing is made from it.
        var superseded = false
    }

    private val entries = HashMap<String, ArrayList<Entry>>()
    private var size = 0

    // Long lines' layouts, which go as soon as they are not drawn: each holds a line's worth of shaped text and its
    // thread's work, so a long line typed into leaves nothing behind.
    private val long = ArrayList<Entry>()
    private var frame = 0L

    // Long lines being laid out in new colours on their thread, by the text and tokens, and those laid out, to take.
    private class Laying(val text: String, val tokens: IntArray, val generation: Int)
    private val laying = ArrayList<Laying>()
    private val laidAway = SharedQueue<Pair<Laying, LaidLine>>()
    @Volatile
    private var generation = 0

    /** Counts the lines shaped, for tests and measures. */
    var shaped = 0L
        private set

    /** How many layouts it holds, for tests. */
    internal val held: Int get() = size + long.size

    /** Begins a frame: what was not used for some frames may go. */
    fun frame() {
        frame++
        if (long.isNotEmpty()) long.removeAll { entry -> (frame - entry.used > 2).also { gone -> if (gone) entry.laid.close() } }
        if (size > LIMIT) {
            val iterator = entries.entries.iterator()
            while (iterator.hasNext()) {
                val list = iterator.next().value
                list.removeAll { entry -> (frame - entry.used > 2).also { gone -> if (gone) { entry.laid.close(); size-- } } }
                if (list.isEmpty()) iterator.remove()
            }
        }
    }

    /** Cached layout for a non-long [text] with [tokens] and [hints], or null on miss: lets callers skip closure creation on hits. */
    fun find(text: String, tokens: IntArray, hints: List<LineHint> = emptyList()): LaidLine? {
        if (text.length > LaidLine.LONG_LINE) return null
        val list = entries[text] ?: return null
        for (i in list.indices) {
            val entry = list[i]
            if ((entry.laid.tokens === tokens || entry.laid.tokens.contentEquals(tokens)) && entry.laid.hints == hints) {
                entry.used = frame
                return entry.laid
            }
        }
        return null
    }

    /** [text] laid out with [tokens] and [hints], from what was laid out before where it can be. */
    fun get(text: String, tokens: IntArray, hints: List<LineHint> = emptyList(), lay: () -> LaidLine): LaidLine {
        if (text.length > LaidLine.LONG_LINE) return long(text, tokens, hints, null, lay)
        val list = entries.getOrPut(text) { ArrayList(1) }
        for (i in list.indices) {
            val entry = list[i]
            if ((entry.laid.tokens === tokens || entry.laid.tokens.contentEquals(tokens)) && entry.laid.hints == hints) {
                entry.used = frame
                return entry.laid
            }
        }
        val laid = lay()
        shaped++
        list += Entry(laid, frame)
        size++
        return laid
    }

    /** The layout of long line [text] drawn last, by that very text: for its next layout to follow an edit from. */
    fun longLaid(text: String): LaidLine? {
        var best: Entry? = null
        for (entry in long) if (entry.laid.text === text && !entry.superseded && (best == null || entry.givenAt > best.givenAt)) best = entry
        return best?.laid
    }

    /**
     * Long line [text]'s layout with [tokens] and [hints]: as laid out before with them; else, where it was laid out in
     * other colours, that layout while it is laid out again in these away from the view ([lay] there); else as
     * [edited] makes it from the line's last layout, where it can; else, only as a line first shows, [lay] here.
     */
    fun long(text: String, tokens: IntArray, hints: List<LineHint>, edited: (() -> LaidLine?)?, lay: () -> LaidLine): LaidLine {
        takeLaidAway()
        fun same(a: IntArray) = a === tokens || (a.isEmpty() && tokens.isEmpty())
        long.firstOrNull { it.laid.text === text && !it.superseded && same(it.laid.tokens) && it.laid.hints == hints }?.let {
            it.used = frame
            it.givenAt = ++given
            return it.laid
        }
        val before = long.filter { it.laid.text === text && !it.superseded && it.laid.hints == hints }.maxByOrNull { it.givenAt }
        if (before != null) {
            before.used = frame
            before.givenAt = ++given
            if (laying.none { it.text === text && it.tokens === tokens }) {
                // Colours asked for before these are of no more use: what they come to goes.
                laying.removeAll { it.text === text }
                val job = Laying(text, tokens, generation)
                laying += job
                LongLines.layer.execute {
                    val laid = runCatching(lay).getOrNull() ?: return@execute
                    // Let go of at once where the layouts were let go of meanwhile.
                    if (job.generation != generation) return@execute laid.close()
                    laidAway.add(job to laid)
                    progress?.invoke()
                }
            }
            return before.laid
        }
        val laid = edited?.invoke() ?: lay()
        shaped++
        long += Entry(laid, frame).also { it.givenAt = ++given }
        return laid
    }

    /** Takes the long lines laid out away since: those of a text still drawn stand, the others go. */
    private fun takeLaidAway() {
        while (true) {
            val (job, laid) = laidAway.poll() ?: return
            // Only the colours last asked for of a text still drawn stand.
            val wanted = laying.remove(job)
            val drawn = long.filter { it.laid.text === job.text && !it.superseded }.maxByOrNull { it.givenAt }
            if (!wanted || job.generation != generation || drawn == null) {
                laid.close()
                continue
            }
            // What the layout drawn so far has shaped, the new one takes, so only what the colours changed is shaped
            // again; it is the line's layout from now on.
            drawn.laid.giveShapes(laid)
            drawn.superseded = true
            shaped++
            long += Entry(laid, frame).also { it.givenAt = ++given }
        }
    }

    /** Lets go of every layout, as when the font or colours change. */
    fun clear() {
        for (list in entries.values) for (entry in list) entry.laid.close()
        for (entry in long) entry.laid.close()
        entries.clear()
        long.clear()
        laying.clear()
        generation++
        while (true) laidAway.poll()?.second?.close() ?: break
        size = 0
    }

    override fun close() = clear()

    private companion object {
        const val LIMIT = 2048
    }
}
