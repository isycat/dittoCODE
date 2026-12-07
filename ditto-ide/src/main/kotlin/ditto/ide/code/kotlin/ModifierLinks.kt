package ditto.ide.code.kotlin

import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtProperty

/**
 * A `Modifier` as the chain of calls it is written as, for the interface editor's fields: each call of it
 * (`size(180.dp)`, `padding(8.dp)`) found where it stands, one taken out, and one written at its end. Worked out on
 * the syntax tree, as [ModifierSizes] works a size out. A modifier that is no chain from `Modifier` or a name (one
 * an `if` chooses, a sum of two) has no links here, and is edited as code.
 */
object ModifierLinks {
    /** One call of a chain: [name] is what it calls, and it is the [length] characters from [offset] of the modifier's code, from its name to its last parenthesis or brace. */
    class Link(val name: String, val offset: Int, val length: Int)

    private const val INTO = "val linked = "

    /** The calls [modifier], the code of a `Modifier`, chains, the first written first; null where it is no chain of calls on `Modifier` or a name. */
    fun links(modifier: String): List<Link>? = KotlinParsing.parse("Linked.kt", "$INTO$modifier\n") { file ->
        val whole = file.declarations.filterIsInstance<KtProperty>().firstOrNull()?.initializer ?: return@parse null
        // Read as the code given, whole: what follows it on a line of its own is not part of it.
        if (whole.textRange.endOffset - INTO.length != modifier.trimEnd().length) return@parse null
        val (root, links) = ModifierAligns.chain(whole)
        if (root !is KtNameReferenceExpression) return@parse null
        links.map { Link(it.calleeExpression?.text.orEmpty(), it.textRange.startOffset - INTO.length, it.textLength) }
    }

    /**
     * The call [value], the code of something a call is given, is written as: one by its name (`RoundedCornerShape(8.dp)`)
     * or of names (`Arrangement.spacedBy(4.dp)`), found where it stands. Null for anything else: a name, a sum, a
     * chain of several calls.
     */
    fun called(value: String): Link? = KotlinParsing.parse("Linked.kt", "$INTO$value\n") { file ->
        val whole = file.declarations.filterIsInstance<KtProperty>().firstOrNull()?.initializer ?: return@parse null
        if (whole.textRange.endOffset - INTO.length != value.trimEnd().length) return@parse null
        val call = calls(whole)?.singleOrNull() ?: return@parse null
        Link(call.calleeExpression?.text.orEmpty(), call.textRange.startOffset - INTO.length, call.textLength)
    }

    /**
     * The calls [whole] is written as: the one it is, by its name, or those chained on a name or on names
     * (`Brush.linearGradient(colours)`), the first written first. Null where it is neither.
     */
    internal fun calls(whole: KtExpression): List<KtCallExpression>? {
        val (root, links) = ModifierAligns.chain(whole)
        return when {
            links.isEmpty() -> (root as? KtCallExpression)?.let(::listOf)
            names(root) -> links
            else -> null
        }
    }

    /** Whether [expression] is a name, or names one of another (`Icons.Filled`). */
    private fun names(expression: KtExpression): Boolean = when (expression) {
        is KtNameReferenceExpression -> true
        is KtDotQualifiedExpression -> names(expression.receiverExpression) && expression.selectorExpression is KtNameReferenceExpression
        else -> false
    }

    /**
     * [modifier] without the call number [link] of its chain ([links]): the call goes from the end of what it is
     * called on, its dot and a line of its own with it. Null where there is no such call.
     */
    fun unlinked(modifier: String, link: Int): String? = KotlinParsing.parse("Linked.kt", "$INTO$modifier\n") { file ->
        val whole = file.declarations.filterIsInstance<KtProperty>().firstOrNull()?.initializer ?: return@parse null
        val (root, links) = ModifierAligns.chain(whole)
        if (root !is KtNameReferenceExpression) return@parse null
        val call = links.getOrNull(link) ?: return@parse null
        val from = (call.parent as KtDotQualifiedExpression).receiverExpression.textRange.endOffset - INTO.length
        modifier.removeRange(from, call.textRange.endOffset - INTO.length)
    }

    /**
     * [modifier] with the call number [link] of its chain ([links]) moved to stand before the call that is number
     * [before] (as many as there are: after the last). The calls change places and the chain keeps its lines: what
     * stands between one call and the next (a line's end and its indent) stays where it is. Null where the modifier
     * is no chain or has no such call or place; the modifier as it is where the call stands there already.
     */
    fun moved(modifier: String, link: Int, before: Int): String? = KotlinParsing.parse("Linked.kt", "$INTO$modifier\n") { file ->
        val whole = file.declarations.filterIsInstance<KtProperty>().firstOrNull()?.initializer ?: return@parse null
        if (whole.textRange.endOffset - INTO.length != modifier.trimEnd().length) return@parse null
        val (root, links) = ModifierAligns.chain(whole)
        if (root !is KtNameReferenceExpression || link !in links.indices || before !in 0..links.size) return@parse null
        val order = links.indices.toMutableList()
        order.removeAt(link)
        order.add(if (before > link) before - 1 else before, link)
        // Each call from its dot to its end, written where the call that stood at its new place was.
        val starts = links.map { (it.parent as KtDotQualifiedExpression).operationTokenNode.textRange.startOffset - INTO.length }
        val ends = links.map { it.textRange.endOffset - INTO.length }
        buildString {
            append(modifier, 0, starts[0])
            for (place in links.indices) {
                append(modifier, starts[order[place]], ends[order[place]])
                append(modifier, ends[place], starts.getOrElse(place + 1) { modifier.length })
            }
        }
    }

    /**
     * [modifier] with [call] (`padding(8.dp)`) written at the end of its chain: on a line of its own where the
     * chain's last call is on one, and else straight after it. Null where the modifier is no chain ([links]).
     */
    fun linked(modifier: String, call: String): String? = KotlinParsing.parse("Linked.kt", "$INTO$modifier\n") { file ->
        val whole = file.declarations.filterIsInstance<KtProperty>().firstOrNull()?.initializer ?: return@parse null
        if (whole.textRange.endOffset - INTO.length != modifier.trimEnd().length) return@parse null
        val (root, links) = ModifierAligns.chain(whole)
        if (root !is KtNameReferenceExpression) return@parse null
        val last = links.lastOrNull()
        // What stands between the last call and what it is called on: nothing, or a line's end and its indent.
        val before = (last?.parent as? KtDotQualifiedExpression)?.let { dotted ->
            modifier.substring(dotted.receiverExpression.textRange.endOffset - INTO.length, dotted.operationTokenNode.textRange.startOffset - INTO.length)
        }.orEmpty()
        val end = modifier.trimEnd().length
        modifier.substring(0, end) + (if ('\n' in before && before.isBlank()) before else "") + "." + call + modifier.substring(end)
    }
}
