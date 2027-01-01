package ditto.ide.code.kotlin

import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtConstantExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtProperty
import kotlin.math.roundToInt

/**
 * The size an element is given by its `Modifier`, changed as the interface editor's handles drag it: the smallest
 * change of the modifier's code that does it, worked out on the syntax tree. A size the chain writes out as a
 * number (`size(180.dp)`, `width(96.dp)`) is changed where it stands; one that fills what holds it
 * (`fillMaxWidth()`) becomes a number; and where the chain gives none, one is written first in it, where it
 * decides the element's box. A size worked out in code is left to the code.
 */
object ModifierSizes {
    /**
     * A modifier once sized: its [code], with the full names it needs to be [imports] of the file; or no code, and
     * [why] it cannot be sized from here.
     */
    class Sized(val code: String?, val imports: List<String>, val why: String?)

    private const val INTO = "val sized = "
    private const val LAYOUT = "androidx.compose.foundation.layout."
    private const val DP = "androidx.compose.ui.unit.dp"
    private const val MODIFIER = "androidx.compose.ui.Modifier"

    /** One change of the modifier's text: [text] in place of what stands from [start] to [end]. */
    private class Edit(val start: Int, val end: Int, val text: String)

    /**
     * [modifier], the code of a `Modifier` (null: none is given yet), changed so that its element is [width] and
     * [height] dp, each null where that stays as it is. The element measures [widthNow] by [heightNow] dp as it
     * shows: a size written out in the chain is changed by as much as the element is to change, so that what
     * the chain adds round it (a padding before it) stays. [holder] is the name of the layout that holds the
     * element, which gives a `weight` its direction: along a `Row` or a `Column`, the weight is the size.
     */
    fun sized(modifier: String?, width: Int?, height: Int?, widthNow: Float, heightNow: Float, holder: String? = null): Sized {
        if (width == null && height == null) return Sized(modifier, emptyList(), null)
        if (modifier == null) return Sized("Modifier" + fresh(width, height), names(width, height) + listOf(MODIFIER, DP), null)
        return KotlinParsing.parse("Sized.kt", "$INTO$modifier\n") { file ->
            val whole = file.declarations.filterIsInstance<KtProperty>().firstOrNull()?.initializer
                ?: return@parse Sized(null, emptyList(), "Its modifier is not code that can be read")
            val (root, links) = ModifierAligns.chain(whole)
            if (root !is KtNameReferenceExpression && root !is KtDotQualifiedExpression && root !is KtCallExpression && root !is KtParenthesizedExpression) {
                return@parse Sized(null, emptyList(), "Its modifier is worked out in code: size it there")
            }
            fun named(link: KtCallExpression) = link.calleeExpression?.text.orEmpty()
            // A weight along what holds it is its size that way, whatever else the chain says.
            val weight = links.firstOrNull { named(it) == "weight" }
            if (weight != null && (holder == "Row" && width != null || holder == "Column" && height != null)) {
                val way = if (holder == "Row") "width" else "height"
                return@parse Sized(null, emptyList(), "Its $way is its share of the ${holder.lowercase()} (`${weight.text}`): change that in its fields")
            }
            val wide = links.firstOrNull { named(it) in WIDTHS }
            val high = links.firstOrNull { named(it) in HEIGHTS }
            val edits = ArrayList<Edit>()
            val imports = LinkedHashSet<String>()
            var problem: String? = null
            fun at(element: PsiElement) = element.textRange.startOffset - INTO.length

            /** The argument of [link] that gives its [dimension] ("width", "height"): by that name, or by its place, [place]. */
            fun argument(link: KtCallExpression, dimension: String, place: Int): KtExpression? {
                val given = link.valueArguments
                return (given.firstOrNull { it.getArgumentName()?.asName?.asString() == dimension } ?: given.getOrNull(place)?.takeIf { it.getArgumentName() == null })?.getArgumentExpression()
            }

            /** [written] changed by as much as the element is to change, from [now] to [wanted]; null, with the problem said, where it is no number of dp. */
            fun changed(written: KtExpression?, dimension: String, wanted: Int, now: Float): String? {
                val number = (written as? KtDotQualifiedExpression)?.takeIf { it.selectorExpression?.text == "dp" }?.receiverExpression as? KtConstantExpression
                val value = number?.text?.trimEnd('f', 'F')?.toDoubleOrNull()
                if (value == null) {
                    problem = "Its $dimension is worked out in code (`${written?.text.orEmpty()}`): change it there"
                    return null
                }
                return dp((value + (wanted - now).roundToInt()).coerceAtLeast(0.0))
            }

            /** [link], one that fills what holds the element, with its [dimension]s as numbers where they are to change. */
            fun filled(link: KtCallExpression) {
                val name = named(link)
                val given = link.valueArgumentList?.text ?: "()"
                val setsWidth = width != null && wide === link
                val setsHeight = height != null && high === link
                val text = when {
                    setsWidth && setsHeight -> fresh(width, height).removePrefix(".")
                    setsWidth && name == "fillMaxSize" -> "width(${dp(width!!.toDouble())}).fillMaxHeight$given"
                    setsHeight && name == "fillMaxSize" -> "fillMaxWidth$given.height(${dp(height!!.toDouble())})"
                    setsWidth -> "width(${dp(width!!.toDouble())})"
                    setsHeight -> "height(${dp(height!!.toDouble())})"
                    else -> return
                }
                edits += Edit(at(link), at(link) + link.textLength, text)
                for (written in Regex("[A-Za-z]+(?=\\()").findAll(text)) imports += LAYOUT + written.value
            }

            /** [link], which writes sizes out, with those that are to change changed. */
            fun written(link: KtCallExpression) {
                val name = named(link)
                val setsWidth = width != null && wide === link
                val setsHeight = height != null && high === link
                if (!setsWidth && !setsHeight) return
                val both = name == "size" || name == "requiredSize"
                if (both && link.valueArguments.size == 1) {
                    // One number for both: it stays one where both come to the same, and else each is written.
                    val one = argument(link, "size", 0)
                    val newWidth = if (setsWidth) changed(one, "width", width!!, widthNow) ?: return else one?.text.orEmpty()
                    val newHeight = if (setsHeight) changed(one, "height", height!!, heightNow) ?: return else one?.text.orEmpty()
                    val list = link.valueArgumentList ?: return
                    edits += Edit(at(list), at(list) + list.textLength, if (newWidth == newHeight) "($newWidth)" else "($newWidth, $newHeight)")
                    return
                }
                if (setsWidth) {
                    val given = argument(link, "width", 0)
                    val now = changed(given, "width", width!!, widthNow) ?: return
                    edits += Edit(at(given!!), at(given) + given.textLength, now)
                }
                if (setsHeight) {
                    val given = argument(link, "height", if (both) 1 else 0)
                    val now = changed(given, "height", height!!, heightNow) ?: return
                    edits += Edit(at(given!!), at(given) + given.textLength, now)
                }
            }
            for (link in listOfNotNull(wide, high).distinct()) if (named(link) in FILLS) filled(link) else written(link)
            problem?.let { return@parse Sized(null, emptyList(), it) }
            // What the chain says nothing of is written first in it, where it decides the element's box.
            val first = fresh(width.takeIf { wide == null }, height.takeIf { high == null })
            if (first.isNotEmpty()) {
                val end = at(root) + root.textLength
                edits += Edit(end, end, first)
                imports += names(width.takeIf { wide == null }, height.takeIf { high == null })
            }
            val text = StringBuilder(modifier)
            for (edit in edits.sortedByDescending { it.start }) text.replace(edit.start, edit.end, edit.text)
            Sized(text.toString(), imports.toList() + DP, null)
        }
    }

    /** The calls that give an element with no size of its own [width] and [height] dp, as a chain goes on: `.size(…)` for both, or the one. */
    private fun fresh(width: Int?, height: Int?): String = when {
        width != null && height != null -> if (width == height) ".size(${dp(width.toDouble())})" else ".size(${dp(width.toDouble())}, ${dp(height.toDouble())})"
        width != null -> ".width(${dp(width.toDouble())})"
        height != null -> ".height(${dp(height.toDouble())})"
        else -> ""
    }

    /** The full names of what [fresh] calls. */
    private fun names(width: Int?, height: Int?): List<String> = when {
        width != null && height != null -> listOf(LAYOUT + "size")
        width != null -> listOf(LAYOUT + "width")
        height != null -> listOf(LAYOUT + "height")
        else -> emptyList()
    }

    /** [value] dp as code writes it: whole where it is. */
    private fun dp(value: Double): String = (if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()) + ".dp"

    private val FILLS = setOf("fillMaxWidth", "fillMaxHeight", "fillMaxSize")
    private val WIDTHS = setOf("width", "requiredWidth", "size", "requiredSize", "fillMaxWidth", "fillMaxSize")
    private val HEIGHTS = setOf("height", "requiredHeight", "size", "requiredSize", "fillMaxHeight", "fillMaxSize")
}
