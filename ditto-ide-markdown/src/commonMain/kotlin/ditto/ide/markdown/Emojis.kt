package ditto.ide.markdown

import ditto.commonmark.node.CustomNode
import ditto.commonmark.node.Image
import ditto.commonmark.node.Node
import ditto.commonmark.node.SoftLineBreak
import ditto.commonmark.node.SourceSpan
import ditto.commonmark.node.Text

/** An emoji written by its GitHub name, `:tada:`: the [characters] it is drawn as. */
internal class Emoji(val characters: String) : CustomNode()

/** GitHub's emoji codes in Markdown's text, each made an [Emoji] where GitHub makes it one. */
internal object Emojis {
    /** Each name's characters. Read once, when a text first holds a code. */
    private val named: Map<String, String> by lazy {
        HashMap<String, String>().apply {
            for (entry in EMOJI_NAMES.split(' ', '\n')) if (entry.isNotEmpty()) {
                val characters = entry.substringBeforeLast('=')
                for (name in entry.substringAfterLast('=').split(',')) put(name, characters)
            }
        }
    }

    private fun inName(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '+' || c == '-'

    /** The end of the code at [at] in [text], past its second colon; -1 where none is there. */
    private fun codeEnd(text: CharSequence, at: Int): Int {
        if (text[at] != ':') return -1
        var end = at + 1
        while (end < text.length && inName(text[end])) end++
        return if (end > at + 1 && end < text.length && text[end] == ':') end + 1 else -1
    }

    /** Splits the texts under [node], read from [source] (null where its nodes stand nowhere in one), at their codes. */
    fun split(node: Node, source: CharSequence?) {
        if (source != null && source.indices.none { codeEnd(source, it) > 0 } && '&' !in source && '\\' !in source) return
        visit(node, source)
    }

    private fun visit(node: Node, source: CharSequence?) {
        // Whether the run of text the child is in (soft line breaks with it, as one HTML text) has begun a code yet.
        var run = Run.NONE
        var child = node.firstChild
        while (child != null) {
            val next = child.next
            when (child) {
                is Text -> {
                    if (run == Run.NONE) run = opening(child)
                    if (run == Run.READ) split(child, source)
                }
                is SoftLineBreak -> Unit
                else -> {
                    run = Run.NONE
                    // A picture's words are read out, not drawn.
                    if (child !is Image) visit(child, source)
                }
            }
            child = next
        }
    }

    private enum class Run { NONE, READ, KEPT }

    /**
     * What GitHub makes of a run of text by what is first in [text] that has a code's form, known or not: it reads the
     * run's codes, wherever they stand, where that one follows a space or nothing, and leaves them all where not
     * (`x:tada:`, `10:30:45`).
     */
    private fun opening(text: Text): Run {
        val literal = text.literal
        val at = literal.indices.firstOrNull { codeEnd(literal, it) > 0 } ?: return Run.NONE
        val before = if (at > 0) literal[at - 1] else (text.previous as? Text)?.literal?.lastOrNull()
        val open = before == null || before.isWhitespace()
        return if (open) Run.READ else Run.KEPT
    }

    /** [text] split at the known codes in it, each piece knowing where in [source] it stands. */
    private fun split(text: Text, source: CharSequence?) {
        val literal = text.literal
        val codes = ArrayList<Triple<Int, Int, String>>()
        var at = 0
        while (at < literal.length) {
            val end = codeEnd(literal, at)
            val characters = if (end > 0) named[literal.substring(at + 1, end - 1)] else null
            if (characters != null) {
                codes += Triple(at, end, characters)
                at = end
            } else at++
        }
        if (codes.isEmpty()) return
        val span = text.sourceSpans.firstOrNull()
        val from = startOf(text)
        val to = endOf(text)
        val map = if (source != null && span != null && from != null && to != null) SourceMap().apply { addText(0, literal, source, from, to) } else null
        fun piece(node: Node, start: Int, end: Int) {
            if (map != null && end >= start) node.sourceSpans = listOf(SourceSpan.of(span!!.lineIndex, span.columnIndex + start - span.inputIndex, start, end - start))
            text.insertBefore(node)
        }
        var shown = 0
        var written = from ?: 0
        for ((start, end, characters) in codes) {
            val codeFrom = map?.toSource(start, after = true) ?: 0
            val codeTo = map?.toSource(end) ?: 0
            // What is before it: its text, and what of the source that does not show (a task's box, a backslash).
            if (start > shown || codeFrom > written) piece(Text(literal.substring(shown, start)), written, codeFrom)
            piece(Emoji(characters), codeFrom, codeTo)
            shown = end
            written = codeTo
        }
        if (shown < literal.length || to != null && to > written) piece(Text(literal.substring(shown)), written, to ?: 0)
        text.unlink()
    }
}
