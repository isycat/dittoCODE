package ditto.ide.code.kotlin

import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtLambdaArgument
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtValueArgument

/**
 * Where an element stands in the layout that holds it, read from the code and changed as the interface editor's
 * fields choose a place: the `align` of its `Modifier`, which a `Box` gives what it holds both ways, a `Row` up and
 * down and a `Column` from side to side. Worked out on the syntax tree, as [ModifierSizes] works a size out.
 */
object ModifierAligns {
    /**
     * A layout of Compose's own that aligns what it holds: [across] and [down] are the ways it lets each element
     * choose, [parameter] the one that gives all it holds a place where they choose none, the call's argument
     * number [place] where it is not named, and [names] what `Alignment` calls the places, start (or top) first.
     */
    enum class Layout(val across: Boolean, val down: Boolean, val parameter: String, val place: Int, private val names: List<String>) {
        BOX(true, true, "contentAlignment", 1, listOf("TopStart", "TopCenter", "TopEnd", "CenterStart", "Center", "CenterEnd", "BottomStart", "BottomCenter", "BottomEnd")),
        ROW(false, true, "verticalAlignment", 2, listOf("Top", "CenterVertically", "Bottom")),
        COLUMN(true, false, "horizontalAlignment", 2, listOf("Start", "CenterHorizontally", "End"));

        /**
         * The code of the place [x] across and [y] down, each -1 (start, top), 0 (the middle) or 1 (end, bottom);
         * the way the layout does not align is not looked at.
         */
        fun code(x: Int, y: Int): String = "Alignment." + names[(if (down) (y + 1) * (if (across) 3 else 1) else 0) + (if (across) x + 1 else 0)]

        /** The place [code] names, across and down as [code] takes them: null where it is none of `Alignment`'s for this layout. */
        fun place(code: String): Pair<Int, Int>? {
            val written = code.trim()
            val name = written.substringAfterLast('.')
            if (written != name && written != "Alignment.$name" && written != "$ALIGNMENT.$name") return null
            val at = names.indexOf(name).takeIf { it >= 0 } ?: return null
            return when (this) {
                BOX -> at % 3 - 1 to at / 3 - 1
                ROW -> 0 to at - 1
                COLUMN -> at - 1 to 0
            }
        }

        /** Where the layout puts what it holds when nothing says: its top, its start. */
        val default: Pair<Int, Int> get() = (if (across) -1 else 0) to (if (down) -1 else 0)
    }

    /**
     * Where an element stands in its [layout]: [x] across and [y] down, each -1, 0 or 1, and 0 the way the layout
     * does not align; null where code works the place out. It is the element's [own] where its modifier says it,
     * and else what the layout gives all it holds.
     */
    class Aligned(val layout: Layout, val x: Int?, val y: Int?, val own: Boolean)

    /** A modifier once aligned: its [code], with the full names it needs to be [imports] of the file; or no code, and [why]. */
    class Written(val code: String?, val imports: List<String>, val why: String?)

    private const val INTO = "val aligned = "
    private const val ALIGNMENT = "androidx.compose.ui.Alignment"
    private const val MODIFIER = "androidx.compose.ui.Modifier"
    private const val LAYOUTS = "androidx.compose.foundation.layout"

    /**
     * The layout the call written as the [holderLength] characters from [holderStart] of [text] is, where it aligns
     * the call written as the [length] characters from [start]: a `Box`, `Row` or `Column` of Compose's own, with
     * that call written straight in its braces (inside an `if` or a `for` of theirs, but in no other call's). Null
     * otherwise, as an `align` written there would be another layout's, or none's.
     */
    fun layout(name: String, text: String, start: Int, length: Int, holderStart: Int, holderLength: Int): Layout? = KotlinParsing.parse(name, text) { file ->
        layout(file, start, length, holderStart, holderLength)?.first
    }

    private fun layout(file: KtFile, start: Int, length: Int, holderStart: Int, holderLength: Int): Pair<Layout, KtCallExpression>? {
        val call = InterfaceEdits.callAt(file, start, length) ?: return null
        val holder = InterfaceEdits.callAt(file, holderStart, holderLength) ?: return null
        // The nearest call whose braces it is written in is the holder: no other stands between.
        var at = call.parent
        while (at != null && at !is KtFile && at !is KtValueArgument) at = at.parent
        if ((at as? KtLambdaArgument)?.parent !== holder) return null
        val called = (holder.calleeExpression as? KtNameReferenceExpression)?.getReferencedName() ?: return null
        val layout = Layout.entries.firstOrNull { it.name.lowercase().replaceFirstChar(Char::uppercase) == called } ?: return null
        val imported = file.importDirectives.any { directive ->
            directive.aliasName == null && directive.importedFqName?.asString().let { if (directive.isAllUnder) it == LAYOUTS else it == "$LAYOUTS.$called" }
        }
        return if (imported) layout to holder else null
    }

    /**
     * Where the call written as the [length] characters from [start] stands in the layout that holds it, the call
     * written from [holderStart]; [index] is the argument that gives the call its modifier, -1 where none does.
     * Null where [layout] finds none.
     */
    fun aligned(name: String, text: String, start: Int, length: Int, index: Int, holderStart: Int, holderLength: Int): Aligned? = KotlinParsing.parse(name, text) { file ->
        val (layout, holder) = layout(file, start, length, holderStart, holderLength) ?: return@parse null
        val call = InterfaceEdits.callAt(file, start, length) ?: return@parse null
        val modifier = if (index < 0) null else call.valueArgumentList?.arguments?.getOrNull(index)?.getArgumentExpression()
        val own = modifier?.let { chain(it).second.firstOrNull { link -> link.calleeExpression?.text == "align" } }
        if (own != null) {
            val place = own.valueArguments.singleOrNull()?.getArgumentExpression()?.text?.let(layout::place)
            return@parse Aligned(layout, place?.first, place?.second, true)
        }
        // What the layout gives all it holds: by that name, or by its place among what is given unnamed.
        val given = holder.valueArguments.filter { it !is KtLambdaArgument }
        val all = (given.firstOrNull { it.getArgumentName()?.asName?.asString() == layout.parameter }
            ?: given.getOrNull(layout.place)?.takeIf { given.take(layout.place + 1).none { before -> before.isNamed() } })?.getArgumentExpression()
        val place = if (all == null) layout.default else layout.place(all.text)
        Aligned(layout, place?.first, place?.second, false)
    }

    /**
     * [modifier], the code of a `Modifier` (null: none is given yet), changed so that its element stands at [x]
     * across and [y] down of its [layout]; both null takes its own place away, leaving it where the layout puts
     * all it holds. An `align` the chain has is changed where it stands, and else one is written first in it.
     */
    fun align(modifier: String?, layout: Layout, x: Int?, y: Int?): Written {
        val place = if (x != null && y != null) layout.code(x, y) else null
        if (modifier == null) {
            return if (place == null) Written(null, emptyList(), null) else Written("Modifier.align($place)", listOf(MODIFIER, ALIGNMENT), null)
        }
        return KotlinParsing.parse("Aligned.kt", "$INTO$modifier\n") { file ->
            val whole = file.declarations.filterIsInstance<KtProperty>().firstOrNull()?.initializer
                ?: return@parse Written(null, emptyList(), "Its modifier is not code that can be read")
            val (root, links) = chain(whole)
            if (root !is KtNameReferenceExpression && root !is KtDotQualifiedExpression && root !is KtCallExpression && root !is KtParenthesizedExpression) {
                return@parse Written(null, emptyList(), "Its modifier is worked out in code: align it there")
            }
            val own = links.firstOrNull { it.calleeExpression?.text == "align" }
            val text = StringBuilder(modifier)
            when {
                own != null && place != null -> {
                    val list = own.valueArgumentList ?: return@parse Written(null, emptyList(), "Its modifier is not code that can be read")
                    text.replace(list.textRange.startOffset - INTO.length, list.textRange.endOffset - INTO.length, "($place)")
                }
                // Its link goes, from the end of what it is called on: the dot, and a line of its own, with it.
                own != null -> text.delete((own.parent as KtDotQualifiedExpression).receiverExpression.textRange.endOffset - INTO.length, own.textRange.endOffset - INTO.length)
                place != null -> text.insert(root.textRange.endOffset - INTO.length, ".align($place)")
            }
            Written(text.toString(), if (place == null) emptyList() else listOf(ALIGNMENT), null)
        }
    }

    /** The calls of the chain [whole] is, the first written first, and what they are called on. */
    internal fun chain(whole: KtExpression): Pair<KtExpression, List<KtCallExpression>> {
        val links = ArrayList<KtCallExpression>()
        var root: KtExpression = whole
        while (true) {
            val dotted = root as? KtDotQualifiedExpression ?: break
            val call = dotted.selectorExpression as? KtCallExpression ?: break
            links.add(0, call)
            root = dotted.receiverExpression
        }
        return root to links
    }
}
