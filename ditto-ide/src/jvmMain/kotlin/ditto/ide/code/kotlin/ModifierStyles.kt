package ditto.ide.code.kotlin

import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtLambdaArgument
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtValueArgument

/**
 * What an element's `Modifier` says of its box and its look, as the interface editor's inspector shows it in fields of
 * a designer's: its width and height (hugging what it holds, a number, or filling what holds it), the room inside
 * it, how far it is moved, how seen-through it is, its fill, its corners, its border and whether it cuts what it holds
 * to its shape. Each is changed by the smallest change of the modifier's code that does it, worked out on the syntax
 * tree as [ModifierSizes] works a size out: a call the chain has is changed where it stands, and one added goes where
 * Compose's order of a modifier gives it its meaning, a padding after the fill and the border, inside them.
 */
object ModifierStyles {
    /** How a width or a height is decided: by what the element holds, a number, what holds it, or code these do not read. */
    enum class Sizing { HUG, FIXED, FILL, CODE }

    /** A width or a height: how it is decided, and for a number, its code (`120.dp`). */
    class Size(val sizing: Sizing, val value: String?)

    /**
     * What the modifier says, as code: [width] and [height]; the room inside it, [padding], start, top, end and
     * bottom (`0.dp` where none), null where the chain writes it in a way these do not read; how far it is moved,
     * [offset] across and down, the same; its [alpha] (null: none, wholly seen); its [fill] colour (null: none); the
     * radius of its [corners] (`0.dp`: square), null where its shape is another; its border's [borderWidth] and
     * [borderColour] (both null: none); and whether it is [clipped] to its shape. [links] are the calls of the chain
     * these say, by their place in it: the others are shown as they are written.
     */
    class Style(
        val width: Size, val height: Size, val padding: List<String>?, val offset: List<String>?, val alpha: String?, val fill: String?,
        val corners: String?, val borderWidth: String?, val borderColour: String?, val clipped: Boolean, val links: Set<Int>,
    )

    /** What one field of the inspector changes. */
    enum class Property { WIDTH, HEIGHT, PADDING_START, PADDING_TOP, PADDING_END, PADDING_BOTTOM, OFFSET_X, OFFSET_Y, ALPHA, FILL, CORNERS, BORDER_WIDTH, BORDER_COLOUR, CLIP }

    /** A modifier once changed: its [code], with the full names it needs to be [imports] of the file; or no code, and [why]. */
    class Written(val code: String?, val imports: List<String>, val why: String?)

    /** What [Property.WIDTH] and [Property.HEIGHT] are given to hug what the element holds, or fill what holds it; anything else is a size's code. */
    const val HUG = "hug"
    const val FILL = "fill"

    private const val INTO = "val styled = "
    private const val MODIFIER = "androidx.compose.ui.Modifier"
    private const val LAYOUT = "androidx.compose.foundation.layout."
    private const val DP = "androidx.compose.ui.unit.dp"
    private const val COLOR = "androidx.compose.ui.graphics.Color"
    private const val ROUNDED = "androidx.compose.foundation.shape.RoundedCornerShape"
    private const val RECTANGLE = "androidx.compose.ui.graphics.RectangleShape"
    private const val NONE = "0.dp"

    /**
     * What [modifier] says, the code of a `Modifier` (null: none is given yet); [holder] is the name of the layout
     * that holds its element, along which a `weight` fills. Null where the modifier is no chain of calls on a name,
     * as one an `if` chooses.
     */
    fun style(modifier: String?, holder: String? = null): Style? = read(modifier ?: "Modifier") { chain -> chain.style(holder) }

    /**
     * [modifier] (null: none is given yet) changed so that its [property] is [value]: a size's [HUG], [FILL] or code,
     * a length's or a number's code, a colour's code, `true` for [Property.CLIP]; null takes the property away (no
     * fill, no border, no clip, no alpha). A modifier left with no call is `Modifier`.
     */
    fun restyle(modifier: String?, property: Property, value: String?, holder: String? = null): Written {
        val imports = LinkedHashSet<String>()
        if (modifier == null) imports += MODIFIER
        return read(modifier ?: "Modifier") { chain ->
            val code = chain.restyle(property, value, holder, imports) ?: return@read Written(null, emptyList(), chain.why)
            Written(code, imports.toList(), null)
        } ?: Written(null, emptyList(), "Its modifier is worked out in code: change it there")
    }

    private fun <T> read(modifier: String, with: (Chain) -> T): T? = KotlinParsing.parse("Styled.kt", "$INTO$modifier\n") { file ->
        val whole = file.declarations.filterIsInstance<KtProperty>().firstOrNull()?.initializer ?: return@parse null
        if (whole.textRange.endOffset - INTO.length != modifier.trimEnd().length) return@parse null
        val (root, links) = ModifierAligns.chain(whole)
        if (!named(root)) return@parse null
        with(Chain(modifier, root, links))
    }

    /** Whether [expression] is a name, or names one of another (`theme.card`): what a chain the inspector edits is called on. */
    private fun named(expression: KtExpression): Boolean = when (expression) {
        is KtNameReferenceExpression -> true
        is KtDotQualifiedExpression -> named(expression.receiverExpression) && expression.selectorExpression is KtNameReferenceExpression
        else -> false
    }

    /** One change of the modifier's text: [text] in place of what stands from [start] to [end]. */
    private class Edit(val start: Int, val end: Int, val text: String)

    /** The chain of [links] on [root] that [code] is written as, read and changed. */
    private class Chain(val code: String, val root: KtExpression, val links: List<KtCallExpression>) {
        var why: String? = null
        val names = links.map { it.calleeExpression?.text.orEmpty() }

        fun at(element: PsiElement) = element.textRange.startOffset - INTO.length
        fun end(element: PsiElement) = element.textRange.endOffset - INTO.length

        /** The arguments of [link] that are not braces after it, each by the parameter it gives, [parameters] by their places. */
        fun arguments(link: KtCallExpression, parameters: List<String>): Map<String, KtExpression>? {
            val given = link.valueArguments.filter { it !is KtLambdaArgument }
            if (given.size < link.valueArguments.size) return null
            val read = HashMap<String, KtExpression>()
            var place = 0
            for (argument in given) {
                val name = (argument as KtValueArgument).getArgumentName()?.asName?.asString() ?: parameters.getOrNull(place++) ?: return null
                read[name] = argument.getArgumentExpression() ?: return null
            }
            return read
        }

        fun index(vararg names: String): Int = this.names.indexOfFirst { it in names }

        /** The calls that decide the width: the first of them decides it. */
        fun widthAt(holder: String?) = names.indexOfFirst { it in WIDTHS || it == "weight" && holder == "Row" }
        fun heightAt(holder: String?) = names.indexOfFirst { it in HEIGHTS || it == "weight" && holder == "Column" }

        /** The padding inside the element: one after every call that sizes it, fills it or draws its border. */
        fun paddingAt(): Int {
            val last = names.lastIndexOf("padding")
            if (last < 0) return -1
            val inner = names.withIndex().none { (i, name) -> i > last && (name in WIDTHS || name in HEIGHTS || name == "background" || name == "border") }
            return if (inner) last else -1
        }

        fun size(at: Int, width: Boolean): Size {
            if (at < 0) return Size(Sizing.HUG, null)
            val link = links[at]
            return when (val name = names[at]) {
                "weight", "fillMaxWidth", "fillMaxHeight", "fillMaxSize" -> Size(Sizing.FILL, null)
                "width", "height", "requiredWidth", "requiredHeight" -> arguments(link, listOf(name.removePrefix("required").lowercase()))?.values?.singleOrNull()
                    ?.let { Size(Sizing.FIXED, it.text) } ?: Size(Sizing.CODE, link.text)
                else -> {
                    val given = arguments(link, listOf("width", "height")) ?: return Size(Sizing.CODE, link.text)
                    val one = given["size"] ?: given["width"]?.takeIf { given.size == 1 && link.valueArguments.single().getArgumentName() == null }
                    val value = one ?: given[if (width) "width" else "height"]
                    value?.let { Size(Sizing.FIXED, it.text) } ?: Size(Sizing.CODE, link.text)
                }
            }
        }

        /** The padding [link] gives, start, top, end and bottom; null where it is written otherwise (a `PaddingValues`). */
        fun sides(link: KtCallExpression): List<String>? {
            val given = link.valueArguments.filter { it !is KtLambdaArgument }
            val named = given.all { (it as KtValueArgument).getArgumentName() != null }
            val read = when {
                given.size == 1 && !named -> arguments(link, listOf("all"))
                given.size == 2 && !named -> arguments(link, listOf("horizontal", "vertical"))
                else -> arguments(link, listOf("start", "top", "end", "bottom"))
            } ?: return null
            fun of(name: String) = read[name]?.text
            if (read.keys.any { it !in PADDINGS }) return null
            val all = of("all")
            if (all != null && !dp(all)) return null
            return listOf(
                of("start") ?: of("horizontal") ?: all ?: NONE, of("top") ?: of("vertical") ?: all ?: NONE,
                of("end") ?: of("horizontal") ?: all ?: NONE, of("bottom") ?: of("vertical") ?: all ?: NONE,
            )
        }

        /** The shape [link] is given, of those that take one: what cuts it, fills it or draws its border; null where it is given none. */
        fun shapeOf(link: Int): KtExpression? = when (names[link]) {
            "background" -> arguments(links[link], listOf("color", "shape"))?.get("shape")
            "border" -> arguments(links[link], listOf("width", "color", "shape"))?.get("shape")
            "clip", "dropShadow" -> arguments(links[link], listOf("shape"))?.get("shape")
            else -> null
        }

        /** The radius a shape's code gives each corner: `0.dp` for a square one; null for any other. */
        fun radius(shape: KtExpression?): String? {
            if (shape == null || shape.text == "RectangleShape") return NONE
            val call = shape as? KtCallExpression ?: return null
            if (call.calleeExpression?.text != "RoundedCornerShape") return null
            return call.valueArguments.singleOrNull()?.takeIf { it.getArgumentName() == null }?.getArgumentExpression()?.text?.takeIf(::dp)
        }

        fun style(holder: String?): Style {
            val covered = HashSet<Int>()
            val wide = widthAt(holder)
            val high = heightAt(holder)
            val width = size(wide, true)
            val height = size(high, false)
            if (width.sizing != Sizing.CODE && wide >= 0) covered += wide
            if (height.sizing != Sizing.CODE && high >= 0) covered += high
            val padded = paddingAt()
            val padding = if (padded < 0) listOf(NONE, NONE, NONE, NONE) else sides(links[padded])
            if (padded >= 0 && padding != null) covered += padded
            val moved = index("offset")
            val offset = if (moved < 0) listOf(NONE, NONE) else arguments(links[moved], listOf("x", "y"))?.let { listOf(it["x"]?.text ?: NONE, it["y"]?.text ?: NONE) }
            if (moved >= 0 && offset != null) covered += moved
            val seen = index("alpha")
            val alpha = if (seen < 0) null else arguments(links[seen], listOf("alpha"))?.get("alpha")?.text
            if (seen >= 0 && alpha != null) covered += seen
            val filled = index("background")
            val fill = if (filled < 0) null else arguments(links[filled], listOf("color", "shape"))?.get("color")?.text
            // A brush written out (a gradient) has fields of its own, its colours among them: its call is seen in them too.
            if (filled >= 0 && fill != null && !fill.startsWith("Brush.") && !fill.startsWith("SolidColor(")) covered += filled
            val bordered = index("border")
            val border = if (bordered < 0) null else arguments(links[bordered], listOf("width", "color", "shape"))?.takeIf { it["width"]?.text?.let(::dp) == true && it["color"] != null }
            if (border != null) covered += bordered
            val clip = index("clip", "clipToBounds")
            if (clip >= 0) covered += clip
            val shaped = listOf(filled, bordered, clip, index("dropShadow")).filter { it >= 0 && names[it] != "clipToBounds" }.minOrNull()
            val corners = if (shaped == null) NONE else radius(shapeOf(shaped))
            // A shape the corners do not say (a circle) is seen in the calls' own fields.
            if (corners == null) covered.removeAll(setOf(filled, bordered, clip))
            return Style(width, height, padding, offset, alpha, fill, corners, border?.get("width")?.text, border?.get("color")?.text, clip >= 0, covered)
        }

        /** The text from where the call number [link] begins, its dot and the line before it with it, to its end: what takes it out. */
        fun span(link: Int): Pair<Int, Int> = end((links[link].parent as KtDotQualifiedExpression).receiverExpression) to end(links[link])

        /** An edit that writes [call] as a call of its own, where a call of [rank] stands in the chain. */
        fun insert(call: String, rank: Int, ranks: List<Int?>): Edit {
            val before = ranks.indexOfFirst { it != null && it > rank }
            // What stands between a call and what it is called on: nothing, or a line's end and its indent, which one added keeps.
            fun between(link: KtCallExpression): String {
                val dotted = link.parent as KtDotQualifiedExpression
                return code.substring(end(dotted.receiverExpression), dotted.operationTokenNode.textRange.startOffset - INTO.length).takeIf { '\n' in it && it.isBlank() }.orEmpty()
            }
            if (before < 0) {
                val at = code.trimEnd().length
                return Edit(at, at, links.lastOrNull()?.let(::between).orEmpty() + ".$call")
            }
            val dot = (links[before].parent as KtDotQualifiedExpression).operationTokenNode.textRange.startOffset - INTO.length
            return Edit(dot, dot, ".$call" + between(links[before]))
        }

        /** Where each call stands in the order Compose's modifier gives meaning, as calls added keep it; null for one of no place in it. */
        fun ranks(): List<Int?> {
            val padded = paddingAt()
            return names.mapIndexed { i, name ->
                when (name) {
                    "padding" -> if (i == padded) RANK_PADDING else RANK_MARGIN
                    else -> RANKS[name]
                }
            }
        }

        fun restyle(property: Property, value: String?, holder: String?, imports: MutableSet<String>): String? {
            val edits = ArrayList<Edit>()
            val ranks = ranks()
            fun add(call: String, rank: Int, vararg needs: String) {
                edits += insert(call, rank, ranks)
                imports += needs
            }
            fun remove(link: Int) = span(link).let { (from, to) -> edits += Edit(from, to, "") }
            fun replace(link: Int, call: String, vararg needs: String) {
                edits += Edit(at(links[link]), end(links[link]), call)
                imports += needs
            }
            fun argument(link: Int, parameters: List<String>, name: String, written: String, vararg needs: String) {
                val given = arguments(links[link], parameters) ?: run {
                    why = "Its ${names[link]} is written in a way these fields do not read: change it in its code"
                    return
                }
                imports += needs
                val there = given[name]
                if (there != null) {
                    edits += Edit(at(there), end(there), written)
                    return
                }
                // After what it is given: by its place where all are given by their places and it is next, else by name.
                val list = links[link].valueArgumentList ?: return
                val positional = list.arguments.none { it.getArgumentName() != null } && parameters.indexOf(name) == list.arguments.size
                val text = if (positional) written else "$name = $written"
                val close = end(list) - 1
                edits += Edit(close, close, (if (list.arguments.isEmpty()) "" else ", ") + text)
            }
            when (property) {
                Property.WIDTH, Property.HEIGHT -> size(property == Property.WIDTH, value ?: HUG, holder, ::add, ::remove, ::replace) ?: return null
                Property.PADDING_START, Property.PADDING_TOP, Property.PADDING_END, Property.PADDING_BOTTOM -> {
                    val padded = paddingAt()
                    val sides = (if (padded < 0) listOf(NONE, NONE, NONE, NONE) else sides(links[padded]))?.toMutableList() ?: run {
                        why = "Its padding is written in a way these fields do not read: change it in its code"
                        return null
                    }
                    sides[property.ordinal - Property.PADDING_START.ordinal] = value ?: NONE
                    val call = padding(sides)
                    when {
                        padded >= 0 && call == null -> remove(padded)
                        padded >= 0 -> replace(padded, call!!, LAYOUT + "padding", DP)
                        call != null -> add(call, RANK_PADDING, LAYOUT + "padding", DP)
                    }
                }
                Property.OFFSET_X, Property.OFFSET_Y -> {
                    val moved = index("offset")
                    val now = if (moved < 0) listOf(NONE, NONE) else arguments(links[moved], listOf("x", "y"))?.let { listOf(it["x"]?.text ?: NONE, it["y"]?.text ?: NONE) } ?: run {
                        why = "It is moved in code: change it there"
                        return null
                    }
                    val x = if (property == Property.OFFSET_X) value ?: NONE else now[0]
                    val y = if (property == Property.OFFSET_Y) value ?: NONE else now[1]
                    val call = when {
                        zero(x) && zero(y) -> null
                        zero(y) -> "offset(x = $x)"
                        zero(x) -> "offset(y = $y)"
                        else -> "offset($x, $y)"
                    }
                    when {
                        moved >= 0 && call == null -> remove(moved)
                        moved >= 0 -> replace(moved, call!!, LAYOUT + "offset", DP)
                        call != null -> add(call, RANK_OFFSET, LAYOUT + "offset", DP)
                    }
                }
                Property.ALPHA -> {
                    val seen = index("alpha")
                    val whole = value == null || value.trim().trimEnd('f', 'F').toDoubleOrNull() == 1.0
                    when {
                        seen >= 0 && whole -> remove(seen)
                        seen >= 0 -> replace(seen, "alpha($value)", "androidx.compose.ui.draw.alpha")
                        !whole -> add("alpha($value)", RANK_ALPHA, "androidx.compose.ui.draw.alpha")
                    }
                }
                Property.FILL -> {
                    val filled = index("background")
                    when {
                        filled >= 0 && value == null -> remove(filled)
                        filled >= 0 -> argument(filled, listOf("color", "shape"), "color", value!!, COLOR)
                        value != null -> add("background($value${shaped()})", RANK_FILL, "androidx.compose.foundation.background", COLOR, *shapeNeeds())
                    }
                }
                Property.BORDER_WIDTH, Property.BORDER_COLOUR -> {
                    val bordered = index("border")
                    when {
                        bordered >= 0 && value == null -> remove(bordered)
                        bordered >= 0 && property == Property.BORDER_WIDTH -> argument(bordered, listOf("width", "color", "shape"), "width", value!!, DP)
                        bordered >= 0 -> argument(bordered, listOf("width", "color", "shape"), "color", value!!, COLOR)
                        value != null -> {
                            val width = if (property == Property.BORDER_WIDTH) value else "1.dp"
                            val colour = if (property == Property.BORDER_COLOUR) value else "Color(0xFFFFFFFF)"
                            add("border($width, $colour${shaped()})", RANK_BORDER, "androidx.compose.foundation.border", DP, COLOR, *shapeNeeds())
                        }
                    }
                }
                Property.CLIP -> {
                    val clip = index("clip", "clipToBounds")
                    when {
                        clip >= 0 && value == null -> remove(clip)
                        clip < 0 && value != null -> add("clip(${corners()?.takeIf { !zero(it) }?.let { "RoundedCornerShape($it)" } ?: "RectangleShape"})", RANK_CLIP, "androidx.compose.ui.draw.clip", *shapeNeeds(always = true))
                    }
                }
                Property.CORNERS -> {
                    val radius = value ?: NONE
                    val square = zero(radius)
                    val shape = if (square) "RectangleShape" else "RoundedCornerShape($radius)"
                    val shaped = listOf("background", "border", "clip", "dropShadow").map { index(it) }.filter { it >= 0 }
                    for (link in shaped) {
                        val parameters = when (names[link]) {
                            "background" -> listOf("color", "shape")
                            "border" -> listOf("width", "color", "shape")
                            else -> listOf("shape")
                        }
                        val there = shapeOf(link)
                        when {
                            // Square is what a fill and a border are where they are given no shape.
                            square && there != null && names[link] in DEFAULTS_SQUARE -> {
                                val argument = there.parent as KtValueArgument
                                val list = links[link].valueArgumentList ?: continue
                                val index = list.arguments.indexOf(argument)
                                val from = if (index > 0) end(list.arguments[index - 1]) else at(argument)
                                val to = if (index > 0) end(argument) else list.arguments.getOrNull(1)?.let(::at) ?: end(argument)
                                edits += Edit(from, to, "")
                            }
                            square && there == null && names[link] in DEFAULTS_SQUARE -> Unit
                            else -> argument(link, parameters, "shape", shape, *(if (square) arrayOf(RECTANGLE) else arrayOf(ROUNDED, DP)))
                        }
                    }
                    if (shaped.isEmpty() && !square) add("clip($shape)", RANK_CLIP, "androidx.compose.ui.draw.clip", ROUNDED, DP)
                }
            }
            if (why != null) return null
            val text = StringBuilder(code)
            for (edit in edits.sortedByDescending { it.start }) text.replace(edit.start, edit.end, edit.text)
            return text.toString()
        }

        /** The corners' radius as the chain has it now. */
        fun corners(): String? {
            val shaped = listOf(index("background"), index("border"), index("clip"), index("dropShadow")).filter { it >= 0 }.minOrNull() ?: return NONE
            return radius(shapeOf(shaped))
        }

        /** The shape a fill or a border added is given, after what it is given before it: that of its corners, none where they are square. */
        fun shaped(): String = corners()?.takeIf { !zero(it) }?.let { ", RoundedCornerShape($it)" }.orEmpty()

        fun shapeNeeds(always: Boolean = false): Array<String> = when {
            corners()?.let(::zero) == false -> arrayOf(ROUNDED, DP)
            always -> arrayOf(RECTANGLE)
            else -> emptyArray()
        }

        /**
         * Writes the width ([wide]) or the height as [value]: [HUG], [FILL] or a size's code. The call that decides it
         * is written again as one that decides it so, the other way kept as that call has it; where none does, one is
         * added where sizes go.
         */
        fun size(
            wide: Boolean, value: String, holder: String?, add: (String, Int, Array<out String>) -> Unit, remove: (Int) -> Unit,
            replace: (Int, String, Array<out String>) -> Unit,
        ): Unit? {
            val at = if (wide) widthAt(holder) else heightAt(holder)
            val way = if (wide) "Width" else "Height"
            val other = if (wide) "height" else "width"
            val along = holder == (if (wide) "Row" else "Column")
            val fills = if (along) "weight(1f)" else "fillMax$way()"
            val fillNeeds = if (along) emptyArray() else arrayOf(LAYOUT + "fillMax$way")
            if (at < 0) {
                when (value) {
                    HUG -> Unit
                    FILL -> add(fills, RANK_SIZE, fillNeeds)
                    else -> add("${way.lowercase()}($value)", RANK_SIZE, arrayOf(LAYOUT + way.lowercase(), DP))
                }
                return Unit
            }
            val name = names[at]
            val link = links[at]
            val size = size(at, wide)
            if (value == FILL && size.sizing == Sizing.FILL) return Unit
            if (size.sizing == Sizing.CODE) {
                why = "Its ${way.lowercase()} is worked out in code (`${link.text}`): change it there"
                return null
            }
            // What the call says of the other way, where it says both: kept as it is.
            val kept: String? = when (name) {
                "size", "requiredSize" -> size(at, !wide).value
                "fillMaxSize" -> FILL
                else -> null
            }
            val required = name.startsWith("required")
            fun fixed(of: String, written: String) = (if (required) "required" + of.replaceFirstChar(Char::uppercase) else of) + "($written)"
            val keep = when (kept) {
                null -> null
                FILL -> "fillMax${other.replaceFirstChar(Char::uppercase)}()"
                else -> fixed(other, kept)
            }
            val keepNeeds = when (kept) {
                null -> emptyArray()
                FILL -> arrayOf(LAYOUT + "fillMax${other.replaceFirstChar(Char::uppercase)}")
                else -> arrayOf(LAYOUT + if (required) "required${other.replaceFirstChar(Char::uppercase)}" else other, DP)
            }
            val made = when (value) {
                HUG -> null
                FILL -> fills
                else -> if (kept != null && kept != FILL) {
                    val both = if (required) "requiredSize" else "size"
                    if (kept == value) "$both($value)" else if (wide) "$both($value, $kept)" else "$both($kept, $value)"
                } else fixed(way.lowercase(), value)
            }
            if (made != null && made.startsWith("size") || made?.startsWith("requiredSize") == true) {
                replace(at, made, arrayOf(LAYOUT + made.substringBefore('('), DP))
                return Unit
            }
            val madeNeeds = when (value) {
                HUG -> emptyArray()
                FILL -> fillNeeds
                else -> arrayOf(LAYOUT + (if (required) "required$way" else way.lowercase()), DP)
            }
            val calls = listOfNotNull(made, keep)
            if (calls.isEmpty()) remove(at) else replace(at, calls.joinToString("."), arrayOf(*madeNeeds, *keepNeeds))
            return Unit
        }
    }

    /** Whether [code] is a length of nothing. */
    private fun zero(code: String): Boolean = code.trim().removeSuffix(".dp").toDoubleOrNull() == 0.0

    /** Whether [code] is a length written out (`8.dp`) or one read of a name, as a padding given alone takes it. */
    private fun dp(code: String): Boolean = code.trim().endsWith(".dp")

    /** The padding call for [sides], start, top, end and bottom, as briefly as Compose writes it; null where there is none. */
    private fun padding(sides: List<String>): String? {
        val (start, top, end, bottom) = sides.map { it.trim() }
        fun same(a: String, b: String) = a == b || zero(a) && zero(b)
        return when {
            sides.all(::zero) -> null
            same(start, top) && same(start, end) && same(start, bottom) -> "padding($start)"
            same(start, end) && same(top, bottom) -> listOfNotNull(
                start.takeIf { !zero(it) }?.let { "horizontal = $it" }, top.takeIf { !zero(it) }?.let { "vertical = $it" },
            ).joinToString(", ", "padding(", ")")
            else -> listOf("start" to start, "top" to top, "end" to end, "bottom" to bottom).filter { !zero(it.second) }
                .joinToString(", ", "padding(", ")") { "${it.first} = ${it.second}" }
        }
    }

    private val PADDINGS = setOf("all", "horizontal", "vertical", "start", "top", "end", "bottom")
    private val WIDTHS = setOf("width", "requiredWidth", "size", "requiredSize", "fillMaxWidth", "fillMaxSize")
    private val HEIGHTS = setOf("height", "requiredHeight", "size", "requiredSize", "fillMaxHeight", "fillMaxSize")
    private val DEFAULTS_SQUARE = setOf("background", "border")

    private const val RANK_PLACE = 0
    private const val RANK_OFFSET = 1
    private const val RANK_MARGIN = 2
    private const val RANK_SIZE = 3
    private const val RANK_ALPHA = 4
    private const val RANK_SHADOW = 5
    private const val RANK_CLIP = 6
    private const val RANK_FILL = 7
    private const val RANK_BORDER = 8
    private const val RANK_PADDING = 9

    /** Where each call Compose's modifiers are made of stands in the order that gives them their meaning, as calls added keep it. */
    private val RANKS: Map<String, Int> = buildMap {
        for (name in listOf("align", "weight", "zIndex")) put(name, RANK_PLACE)
        put("offset", RANK_OFFSET)
        for (name in WIDTHS + HEIGHTS + listOf("widthIn", "heightIn", "sizeIn", "defaultMinSize", "wrapContentSize", "wrapContentWidth", "wrapContentHeight")) put(name, RANK_SIZE)
        for (name in listOf("alpha", "scale", "rotate", "graphicsLayer")) put(name, RANK_ALPHA)
        for (name in listOf("dropShadow", "shadow")) put(name, RANK_SHADOW)
        for (name in listOf("clip", "clipToBounds")) put(name, RANK_CLIP)
        put("background", RANK_FILL)
        put("border", RANK_BORDER)
    }
}
