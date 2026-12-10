// Ported from Prettier 3.9.9 (src/document/builders, src/document/printer, src/document/utilities and
// src/utilities/get-string-width.js), MIT licence, Copyright James Long and contributors; with the tables of
// get-east-asian-width 1.6.0 and narrow-emojis 0.0.3 and the pattern of emoji-regex 10.6.0, all MIT licence.
// Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.yaml.format

/** A Prettier doc: the layout-independent output of a printer, laid out by [printDocToString]. */
internal sealed class Doc

internal class DText(val text: String) : Doc()

internal class DConcat(val parts: List<Doc>) : Doc()

/** What a group is known by, for an [DIfBreak] that asks whether that group broke. */
internal class GroupId

internal class DGroup(val contents: Doc, val id: GroupId? = null, val expandedStates: List<Doc>? = null) : Doc() {
    var broken = false
}

internal class DFill(val parts: List<Doc>, val printedLength: Int = 0) : Doc()

internal class DIfBreak(val breakContents: Doc, val flatContents: Doc, val groupId: GroupId? = null) : Doc()

/** How Prettier's align moves the indent: on by spaces, back a level, back to the root, or marking the root there. */
internal sealed interface AlignBy {
    class Spaces(val text: String) : AlignBy

    data object Dedent : AlignBy

    data object ToRoot : AlignBy

    data object MarkRoot : AlignBy
}

internal class DAlign(val by: AlignBy, val contents: Doc) : Doc()

internal class DLine(val soft: Boolean = false, val hard: Boolean = false, val literal: Boolean = false) : Doc()

internal class DLineSuffix(val contents: Doc) : Doc()

internal object DBreakParent : Doc()

internal object Docs {
    val EMPTY = DText("")
    val line = DLine()
    val softline = DLine(soft = true)
    private val hardlineWithoutBreakParent = DLine(hard = true)
    private val literallineWithoutBreakParent = DLine(hard = true, literal = true)
    val hardline = DConcat(listOf(hardlineWithoutBreakParent, DBreakParent))
    val literalline = DConcat(listOf(literallineWithoutBreakParent, DBreakParent))

    fun text(s: String): Doc = if (s.isEmpty()) EMPTY else DText(s)
    fun concat(vararg parts: Doc): Doc = DConcat(parts.toList())
    fun group(contents: Doc, id: GroupId? = null) = DGroup(contents, id)
    fun conditionalGroup(states: List<Doc>) = DGroup(states[0], expandedStates = states)
    fun fill(parts: List<Doc>) = DFill(parts)
    fun ifBreak(breakContents: Doc, flatContents: Doc = EMPTY, groupId: GroupId? = null) = DIfBreak(breakContents, flatContents, groupId)
    fun lineSuffix(contents: Doc) = DLineSuffix(contents)
    fun alignWithSpaces(width: Int, contents: Doc) = DAlign(AlignBy.Spaces(" ".repeat(width)), contents)
    fun dedent(contents: Doc) = DAlign(AlignBy.Dedent, contents)
    fun dedentToRoot(contents: Doc) = DAlign(AlignBy.ToRoot, contents)
    fun markAsRoot(contents: Doc) = DAlign(AlignBy.MarkRoot, contents)

    fun join(separator: Doc, docs: List<Doc>): Doc {
        val parts = ArrayList<Doc>(docs.size * 2)
        for ((i, d) in docs.withIndex()) {
            if (i > 0) parts.add(separator)
            parts.add(d)
        }
        return DConcat(parts)
    }

    fun replaceEndOfLine(text: String): Doc = join(literalline, text.split('\n').map { text(it) })
}

private fun Doc.isEmptyText() = this is DText && text.isEmpty()

/** Prettier's propagateBreaks: a hard break inside a group breaks it and every group around it. */
private fun propagateBreaks(doc: Doc) {
    val visited = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<DGroup, Boolean>())
    val groupStack = ArrayList<DGroup>()
    fun breakParentGroup() {
        val parent = groupStack.lastOrNull() ?: return
        if (parent.expandedStates == null && !parent.broken) parent.broken = true
    }
    // A null above a doc marks leaving it, as Prettier's traverseDoc marks its exits.
    val stack = ArrayList<Doc?>()
    stack.add(doc)
    while (stack.isNotEmpty()) {
        val d = stack.removeAt(stack.size - 1)
        if (d == null) {
            if (stack.removeAt(stack.size - 1) is DGroup) {
                val g = groupStack.removeAt(groupStack.size - 1)
                if (g.broken) breakParentGroup()
            }
            continue
        }
        stack.add(d)
        stack.add(null)
        if (d === DBreakParent) breakParentGroup()
        if (d is DGroup) {
            groupStack.add(d)
            if (!visited.add(d)) continue
        }
        when (d) {
            is DConcat -> for (i in d.parts.indices.reversed()) stack.add(d.parts[i])
            is DFill -> for (i in d.parts.indices.reversed()) stack.add(d.parts[i])
            is DIfBreak -> {
                stack.add(d.flatContents)
                stack.add(d.breakContents)
            }
            is DGroup -> if (d.expandedStates != null) {
                for (i in d.expandedStates.indices.reversed()) stack.add(d.expandedStates[i])
            } else {
                stack.add(d.contents)
            }
            is DAlign -> stack.add(d.contents)
            is DLineSuffix -> stack.add(d.contents)
            else -> {}
        }
    }
}

/** Prettier's indentation state; [queue] holds align strings, as the YAML printer only aligns with spaces. */
private class Indent(val value: String, val length: Int, val queue: List<String>, root: Indent?) {
    val root: Indent = root ?: this

    fun align(by: AlignBy): Indent = when (by) {
        is AlignBy.Spaces -> if (by.text.isEmpty()) this else withQueue(queue + by.text)
        AlignBy.MarkRoot -> Indent(value, length, queue, this)
        AlignBy.ToRoot -> root
        AlignBy.Dedent -> withQueue(queue.dropLast(1))
    }

    private fun withQueue(q: List<String>): Indent {
        val v = q.joinToString("")
        return Indent(v, v.length, q, root)
    }

    companion object {
        val ROOT = Indent("", 0, emptyList(), null)
    }
}

private class Command(val indent: Indent, val flat: Boolean, val doc: Doc)

/** Prettier's printDocToString with `\n` line endings and space indentation. */
internal fun printDocToString(doc: Doc, printWidth: Int): String {
    propagateBreaks(doc)
    val groupModes = java.util.IdentityHashMap<GroupId, Boolean>()
    var position = 0
    var shouldRemeasure = false
    val commands = ArrayList<Command>()
    commands.add(Command(Indent.ROOT, false, doc))
    val lineSuffix = ArrayList<Command>()
    val out = StringBuilder()

    fun trim(): Int {
        var n = 0
        while (out.isNotEmpty() && (out[out.length - 1] == ' ' || out[out.length - 1] == '\t')) {
            out.setLength(out.length - 1)
            n++
        }
        return n
    }

    while (commands.isNotEmpty()) {
        val command = commands.removeAt(commands.size - 1)
        val indent = command.indent
        val flat = command.flat
        val d = command.doc
        when (d) {
            is DText -> if (d.text.isNotEmpty()) {
                out.append(d.text)
                if (commands.isNotEmpty()) position += stringWidth(d.text)
            }
            is DConcat -> for (i in d.parts.indices.reversed()) commands.add(Command(indent, flat, d.parts[i]))
            is DAlign -> commands.add(Command(indent.align(d.by), flat, d.contents))
            is DGroup -> {
                val cmd = run {
                    if (flat && !shouldRemeasure) return@run Command(indent, !d.broken, d.contents)
                    shouldRemeasure = false
                    val remaining = printWidth - position
                    val hasLineSuffix = lineSuffix.isNotEmpty()
                    val flatCommand = Command(indent, true, d.contents)
                    if (!d.broken && fits(flatCommand, commands, remaining, hasLineSuffix, groupModes, false)) return@run flatCommand
                    val states = d.expandedStates ?: return@run Command(indent, false, d.contents)
                    if (!d.broken) {
                        for (i in 1 until states.size - 1) {
                            val c = Command(indent, true, states[i])
                            if (fits(c, commands, remaining, hasLineSuffix, groupModes, false)) return@run c
                        }
                    }
                    Command(indent, false, states.last())
                }
                commands.add(cmd)
                if (d.id != null) groupModes[d.id] = cmd.flat
            }
            is DFill -> {
                val remaining = printWidth - position
                val offset = d.printedLength
                val length = d.parts.size - offset
                if (length == 0) continue
                val content = d.parts[offset]
                val contentFlat = Command(indent, true, content)
                val contentBreak = Command(indent, false, content)
                val contentFits = fits(contentFlat, emptyList(), remaining, lineSuffix.isNotEmpty(), groupModes, true)
                if (length == 1) {
                    commands.add(if (contentFits) contentFlat else contentBreak)
                    continue
                }
                val whitespace = d.parts[offset + 1]
                val whitespaceFlat = Command(indent, true, whitespace)
                val whitespaceBreak = Command(indent, false, whitespace)
                if (length == 2) {
                    if (contentFits) {
                        commands.add(whitespaceFlat)
                        commands.add(contentFlat)
                    } else {
                        commands.add(whitespaceBreak)
                        commands.add(contentBreak)
                    }
                    continue
                }
                val secondContent = d.parts[offset + 2]
                val remainingCommand = Command(indent, flat, DFill(d.parts, offset + 2))
                val firstAndSecond = Command(indent, true, DConcat(listOf(content, whitespace, secondContent)))
                val firstAndSecondFits = fits(firstAndSecond, emptyList(), remaining, lineSuffix.isNotEmpty(), groupModes, true)
                commands.add(remainingCommand)
                when {
                    firstAndSecondFits -> {
                        commands.add(whitespaceFlat)
                        commands.add(contentFlat)
                    }
                    contentFits -> {
                        commands.add(whitespaceBreak)
                        commands.add(contentFlat)
                    }
                    else -> {
                        commands.add(whitespaceBreak)
                        commands.add(contentBreak)
                    }
                }
            }
            is DIfBreak -> {
                val groupFlat: Boolean? = if (d.groupId != null) groupModes[d.groupId] else flat
                if (groupFlat == false && !d.breakContents.isEmptyText()) commands.add(Command(indent, flat, d.breakContents))
                if (groupFlat == true && !d.flatContents.isEmptyText()) commands.add(Command(indent, flat, d.flatContents))
            }
            is DLineSuffix -> lineSuffix.add(Command(indent, flat, d.contents))
            is DLine -> {
                if (flat && !d.hard) {
                    if (!d.soft) {
                        out.append(' ')
                        position += 1
                    }
                } else {
                    if (flat) shouldRemeasure = true
                    if (lineSuffix.isNotEmpty()) {
                        commands.add(Command(indent, flat, d))
                        for (i in lineSuffix.indices.reversed()) commands.add(lineSuffix[i])
                        lineSuffix.clear()
                    } else if (d.literal) {
                        out.append('\n')
                        out.append(indent.root.value)
                        position = indent.root.length
                    } else {
                        trim()
                        out.append('\n').append(indent.value)
                        position = indent.length
                    }
                }
            }
            DBreakParent -> {}
        }
        if (commands.isEmpty() && lineSuffix.isNotEmpty()) {
            for (i in lineSuffix.indices.reversed()) commands.add(lineSuffix[i])
            lineSuffix.clear()
        }
    }
    return out.toString()
}

private fun fits(
    next: Command,
    restCommands: List<Command>,
    width: Int,
    hasLineSuffixIn: Boolean,
    groupModes: Map<GroupId, Boolean>,
    mustBeFlat: Boolean,
): Boolean {
    var remaining = width
    var hasLineSuffix = hasLineSuffixIn
    var restIndex = restCommands.size
    var hasPendingSpace = false
    val commands = ArrayList<Pair<Boolean, Doc>>()
    commands.add(next.flat to next.doc)
    while (remaining >= 0) {
        if (commands.isEmpty()) {
            if (restIndex == 0) return true
            val c = restCommands[--restIndex]
            commands.add(c.flat to c.doc)
            continue
        }
        val (flat, d) = commands.removeAt(commands.size - 1)
        when (d) {
            is DText -> if (d.text.isNotEmpty()) {
                if (hasPendingSpace) {
                    remaining -= 1
                    hasPendingSpace = false
                }
                remaining -= stringWidth(d.text)
            }
            is DConcat -> for (i in d.parts.indices.reversed()) commands.add(flat to d.parts[i])
            is DFill -> for (i in d.parts.size - 1 downTo d.printedLength) commands.add(flat to d.parts[i])
            is DAlign -> commands.add(flat to d.contents)
            is DGroup -> {
                if (mustBeFlat && d.broken) return false
                val groupFlat = if (d.broken) false else flat
                val contents = if (d.expandedStates != null && !groupFlat) d.expandedStates.last() else d.contents
                commands.add(groupFlat to contents)
            }
            is DIfBreak -> {
                val groupFlat = if (d.groupId != null) groupModes[d.groupId] ?: true else flat
                val contents = if (groupFlat) d.flatContents else d.breakContents
                if (!contents.isEmptyText()) commands.add(flat to contents)
            }
            is DLine -> {
                if (!flat || d.hard) return true
                if (!d.soft) hasPendingSpace = true
            }
            is DLineSuffix -> hasLineSuffix = true
            DBreakParent -> {}
        }
    }
    return false
}

/** Prettier's getStringWidth: emoji count 2 (1 if narrow), East Asian wide and fullwidth 2, controls and marks 0. */
internal fun stringWidth(text: String): Int {
    if (text.isEmpty()) return 0
    if (text.all { it in '\u0020'..'\u007F' }) return text.length
    var width = 0
    val input = EmojiWidth.toPatternInput(text)
    val matcher = EmojiWidth.pattern.matcher(input)
    val removed = StringBuilder()
    var last = 0
    while (matcher.find()) {
        removed.append(input, last, matcher.start())
        width += if (EmojiWidth.isNarrow(EmojiWidth.fromPatternInput(matcher.group()))) 1 else 2
        last = matcher.end()
    }
    removed.append(input, last, input.length)
    val rest = EmojiWidth.fromPatternInput(removed.toString())
    var i = 0
    while (i < rest.length) {
        val cp = rest.codePointAt(i)
        i += Character.charCount(cp)
        if (cp <= 0x1F || cp in 0x7F..0x9F || cp in 0x300..0x36F || cp in 0xFE00..0xFE0F) continue
        width += if (EmojiWidth.isWide(cp)) 2 else 1
    }
    return width
}

private object EmojiWidth {
    /**
     * emoji-regex is a JS pattern without the `u` flag, written over UTF-16 code units. Java matches code points, so
     * each surrogate unit, in the pattern and in the text, becomes a private-use code point (0xF0000 plus the unit).
     */
    val pattern: java.util.regex.Pattern by lazy {
        val source = checkNotNull(EmojiWidth::class.java.getResourceAsStream("/ditto/ide/yaml/emoji-regex.txt")) { "ditto-ide carries emoji-regex.txt" }
            .use { it.readAllBytes().decodeToString() }.trim()
        java.util.regex.Pattern.compile(Regex("\\\\u(D[89A-F][0-9A-F]{2})").replace(source) { "\\x{F${it.groupValues[1]}}" })
    }

    fun toPatternInput(text: String): String {
        if (text.none { it.isSurrogate() }) return text
        val sb = StringBuilder(text.length + 8)
        for (c in text) if (c.isSurrogate()) sb.appendCodePoint(0xF0000 + c.code) else sb.append(c)
        return sb.toString()
    }

    fun fromPatternInput(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (cp in 0xFD800..0xFDFFF) sb.append((cp - 0xF0000).toChar()) else sb.appendCodePoint(cp)
        }
        return sb.toString()
    }

    private val NARROW = intArrayOf(
        0xA9, 0xAE, 0x203C, 0x2049, 0x2122, 0x2139, 0x2194, 0x2195, 0x2196, 0x2197, 0x2198, 0x2199, 0x21A9, 0x21AA, 0x2328,
        0x23CF, 0x23ED, 0x23EE, 0x23EF, 0x23F1, 0x23F2, 0x23F8, 0x23F9, 0x23FA, 0x24C2, 0x25AA, 0x25AB, 0x25B6, 0x25C0,
        0x25FB, 0x25FC, 0x2600, 0x2601, 0x2602, 0x2603, 0x2604, 0x260E, 0x2611, 0x2618, 0x2620, 0x2622, 0x2623, 0x2626,
        0x262A, 0x262E, 0x262F, 0x2638, 0x2639, 0x263A, 0x2640, 0x2642, 0x265F, 0x2660, 0x2663, 0x2665, 0x2666, 0x2668,
        0x267B, 0x267E, 0x2692, 0x2694, 0x2695, 0x2696, 0x2697, 0x2699, 0x269B, 0x269C, 0x26A0, 0x26A7, 0x26B0, 0x26B1,
        0x26C8, 0x26CF, 0x26D1, 0x26D3, 0x26E9, 0x26F0, 0x26F1, 0x26F4, 0x26F7, 0x26F8, 0x2702, 0x2708, 0x2709, 0x270F,
        0x2712, 0x2714, 0x2716, 0x271D, 0x2721, 0x2733, 0x2734, 0x2744, 0x2747, 0x2763, 0x2764, 0x27A1, 0x2934, 0x2935,
        0x2B05, 0x2B06, 0x2B07, 0x1F170, 0x1F171, 0x1F17E, 0x1F17F, 0x1F321, 0x1F324, 0x1F325, 0x1F326, 0x1F327, 0x1F328,
        0x1F329, 0x1F32A, 0x1F32B, 0x1F32C, 0x1F336, 0x1F37D, 0x1F396, 0x1F397, 0x1F399, 0x1F39A, 0x1F39B, 0x1F39E,
        0x1F39F, 0x1F3CD, 0x1F3CE, 0x1F3D4, 0x1F3D5, 0x1F3D6, 0x1F3D7, 0x1F3D8, 0x1F3D9, 0x1F3DA, 0x1F3DB, 0x1F3DC,
        0x1F3DD, 0x1F3DE, 0x1F3DF, 0x1F3F3, 0x1F3F5, 0x1F3F7, 0x1F43F, 0x1F441, 0x1F4FD, 0x1F549, 0x1F54A, 0x1F56F,
        0x1F570, 0x1F573, 0x1F576, 0x1F577, 0x1F578, 0x1F579, 0x1F587, 0x1F58A, 0x1F58B, 0x1F58C, 0x1F58D, 0x1F5A5,
        0x1F5A8, 0x1F5B1, 0x1F5B2, 0x1F5BC, 0x1F5C2, 0x1F5C3, 0x1F5C4, 0x1F5D1, 0x1F5D2, 0x1F5D3, 0x1F5DC, 0x1F5DD,
        0x1F5DE, 0x1F5E1, 0x1F5E3, 0x1F5E8, 0x1F5EF, 0x1F5F3, 0x1F5FA, 0x1F6CB, 0x1F6CD, 0x1F6CE, 0x1F6CF, 0x1F6E0,
        0x1F6E1, 0x1F6E2, 0x1F6E3, 0x1F6E4, 0x1F6E5, 0x1F6E9, 0x1F6F0, 0x1F6F3,
    )

    /** Whether [emoji] is a single code point that narrow-emojis lists. */
    fun isNarrow(emoji: String): Boolean {
        if (emoji.isEmpty() || emoji.codePointCount(0, emoji.length) != 1) return false
        return NARROW.binarySearch(emoji.codePointAt(0)) >= 0
    }

    /** get-east-asian-width's fullwidth and wide ranges, merged, as inclusive pairs. */
    private val WIDE = intArrayOf(
        0x1100, 0x115F, 0x231A, 0x231B, 0x2329, 0x232A, 0x23E9, 0x23EC, 0x23F0, 0x23F0, 0x23F3, 0x23F3, 0x25FD, 0x25FE,
        0x2614, 0x2615, 0x2630, 0x2637, 0x2648, 0x2653, 0x267F, 0x267F, 0x268A, 0x268F, 0x2693, 0x2693, 0x26A1, 0x26A1,
        0x26AA, 0x26AB, 0x26BD, 0x26BE, 0x26C4, 0x26C5, 0x26CE, 0x26CE, 0x26D4, 0x26D4, 0x26EA, 0x26EA, 0x26F2, 0x26F3,
        0x26F5, 0x26F5, 0x26FA, 0x26FA, 0x26FD, 0x26FD, 0x2705, 0x2705, 0x270A, 0x270B, 0x2728, 0x2728, 0x274C, 0x274C,
        0x274E, 0x274E, 0x2753, 0x2755, 0x2757, 0x2757, 0x2795, 0x2797, 0x27B0, 0x27B0, 0x27BF, 0x27BF, 0x2B1B, 0x2B1C,
        0x2B50, 0x2B50, 0x2B55, 0x2B55, 0x2E80, 0x2E99, 0x2E9B, 0x2EF3, 0x2F00, 0x2FD5, 0x2FF0, 0x303E, 0x3041, 0x3096,
        0x3099, 0x30FF, 0x3105, 0x312F, 0x3131, 0x318E, 0x3190, 0x31E5, 0x31EF, 0x321E, 0x3220, 0x3247, 0x3250, 0xA48C,
        0xA490, 0xA4C6, 0xA960, 0xA97C, 0xAC00, 0xD7A3, 0xF900, 0xFAFF, 0xFE10, 0xFE19, 0xFE30, 0xFE52, 0xFE54, 0xFE66,
        0xFE68, 0xFE6B, 0xFF01, 0xFF60, 0xFFE0, 0xFFE6, 0x16FE0, 0x16FE4, 0x16FF0, 0x16FF6, 0x17000, 0x18CD5, 0x18CFF,
        0x18D1E, 0x18D80, 0x18DF2, 0x1AFF0, 0x1AFF3, 0x1AFF5, 0x1AFFB, 0x1AFFD, 0x1AFFE, 0x1B000, 0x1B122, 0x1B132, 0x1B132,
        0x1B150, 0x1B152, 0x1B155, 0x1B155, 0x1B164, 0x1B167, 0x1B170, 0x1B2FB, 0x1D300, 0x1D356, 0x1D360, 0x1D376, 0x1F004,
        0x1F004, 0x1F0CF, 0x1F0CF, 0x1F18E, 0x1F18E, 0x1F191, 0x1F19A, 0x1F200, 0x1F202, 0x1F210, 0x1F23B, 0x1F240, 0x1F248,
        0x1F250, 0x1F251, 0x1F260, 0x1F265, 0x1F300, 0x1F320, 0x1F32D, 0x1F335, 0x1F337, 0x1F37C, 0x1F37E, 0x1F393, 0x1F3A0,
        0x1F3CA, 0x1F3CF, 0x1F3D3, 0x1F3E0, 0x1F3F0, 0x1F3F4, 0x1F3F4, 0x1F3F8, 0x1F43E, 0x1F440, 0x1F440, 0x1F442, 0x1F4FC,
        0x1F4FF, 0x1F53D, 0x1F54B, 0x1F54E, 0x1F550, 0x1F567, 0x1F57A, 0x1F57A, 0x1F595, 0x1F596, 0x1F5A4, 0x1F5A4, 0x1F5FB,
        0x1F64F, 0x1F680, 0x1F6C5, 0x1F6CC, 0x1F6CC, 0x1F6D0, 0x1F6D2, 0x1F6D5, 0x1F6D8, 0x1F6DC, 0x1F6DF, 0x1F6EB, 0x1F6EC,
        0x1F6F4, 0x1F6FC, 0x1F7E0, 0x1F7EB, 0x1F7F0, 0x1F7F0, 0x1F90C, 0x1F93A, 0x1F93C, 0x1F945, 0x1F947, 0x1F9FF, 0x1FA70,
        0x1FA7C, 0x1FA80, 0x1FA8A, 0x1FA8E, 0x1FAC6, 0x1FAC8, 0x1FAC8, 0x1FACD, 0x1FADC, 0x1FADF, 0x1FAEA, 0x1FAEF, 0x1FAF8,
        0x20000, 0x2FFFD, 0x30000, 0x3FFFD,
    )

    fun isWide(cp: Int): Boolean {
        var low = 0
        var high = WIDE.size / 2 - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            when {
                cp < WIDE[mid * 2] -> high = mid - 1
                cp > WIDE[mid * 2 + 1] -> low = mid + 1
                else -> return true
            }
        }
        return false
    }
}
