package ditto.ide.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.PathParser
import ditto.commonmark.node.BlockQuote
import ditto.commonmark.node.Document
import ditto.commonmark.node.HardLineBreak
import ditto.commonmark.node.HtmlBlock
import ditto.commonmark.node.Node
import ditto.commonmark.node.Paragraph
import ditto.commonmark.node.SoftLineBreak
import ditto.commonmark.node.Text
import ditto.commonmark.parser.Parser
import ditto.commonmark.parser.PostProcessor

/**
 * GitHub's alerts, each a quote whose first line is its marker alone (`> [!NOTE]`): the [title] GitHub writes over it,
 * the octicon before that ([path], 16 px, MIT), and the VS Code colours that give its own ([colours], the first a theme
 * has).
 */
enum class AlertKind(val title: String, val colours: List<String>, val dark: AlertColours, val light: AlertColours, private val path: String) {
    NOTE(
        "Note", listOf("markdownAlert.note.foreground", "editorInfo.foreground"),
        dark = AlertColours(Color(0xFF1F6FEB), Color(0xFF4493F8)), light = AlertColours(Color(0xFF0969DA), Color(0xFF0969DA)),
        "M0 8a8 8 0 1 1 16 0A8 8 0 0 1 0 8Zm8-6.5a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13ZM6.5 7.75A.75.75 0 0 1 7.25 7h1a.75.75 0 0 1 .75.75v2.75h.25a.75.75 0 0 1 0 1.5h-2a.75.75 0 0 1 0-1.5h.25v-2h-.25a.75.75 0 0 1-.75-.75ZM8 6a1 1 0 1 1 0-2 1 1 0 0 1 0 2Z",
    ),
    TIP(
        "Tip", listOf("markdownAlert.tip.foreground", "charts.green"),
        dark = AlertColours(Color(0xFF238636), Color(0xFF3FB950)), light = AlertColours(Color(0xFF1A7F37), Color(0xFF1A7F37)),
        "M8 1.5c-2.363 0-4 1.69-4 3.75 0 .984.424 1.625.984 2.304l.214.253c.223.264.47.556.673.848.284.411.537.896.621 1.49a.75.75 0 0 1-1.484.211c-.04-.282-.163-.547-.37-.847a8.456 8.456 0 0 0-.542-.68c-.084-.1-.173-.205-.268-.32C3.201 7.75 2.5 6.766 2.5 5.25 2.5 2.31 4.863 0 8 0s5.5 2.31 5.5 5.25c0 1.516-.701 2.5-1.328 3.259-.095.115-.184.22-.268.319-.207.245-.383.453-.541.681-.208.3-.33.565-.37.847a.751.751 0 0 1-1.485-.212c.084-.593.337-1.078.621-1.489.203-.292.45-.584.673-.848.075-.088.147-.173.213-.253.561-.679.985-1.32.985-2.304 0-2.06-1.637-3.75-4-3.75ZM5.75 12h4.5a.75.75 0 0 1 0 1.5h-4.5a.75.75 0 0 1 0-1.5ZM6 15.25a.75.75 0 0 1 .75-.75h2.5a.75.75 0 0 1 0 1.5h-2.5a.75.75 0 0 1-.75-.75Z",
    ),
    IMPORTANT(
        "Important", listOf("markdownAlert.important.foreground", "charts.purple"),
        dark = AlertColours(Color(0xFF8957E5), Color(0xFFAB7DF8)), light = AlertColours(Color(0xFF8250DF), Color(0xFF8250DF)),
        "M0 1.75C0 .784.784 0 1.75 0h12.5C15.216 0 16 .784 16 1.75v9.5A1.75 1.75 0 0 1 14.25 13H8.06l-2.573 2.573A1.458 1.458 0 0 1 3 14.543V13H1.75A1.75 1.75 0 0 1 0 11.25Zm1.75-.25a.25.25 0 0 0-.25.25v9.5c0 .138.112.25.25.25h2a.75.75 0 0 1 .75.75v2.19l2.72-2.72a.749.749 0 0 1 .53-.22h6.5a.25.25 0 0 0 .25-.25v-9.5a.25.25 0 0 0-.25-.25Zm7 2.25v2.5a.75.75 0 0 1-1.5 0v-2.5a.75.75 0 0 1 1.5 0ZM9 9a1 1 0 1 1-2 0 1 1 0 0 1 2 0Z",
    ),
    WARNING(
        "Warning", listOf("markdownAlert.warning.foreground", "editorWarning.foreground"),
        dark = AlertColours(Color(0xFF9E6A03), Color(0xFFD29922)), light = AlertColours(Color(0xFF9A6700), Color(0xFF9A6700)),
        "M6.457 1.047c.659-1.234 2.427-1.234 3.086 0l6.082 11.378A1.75 1.75 0 0 1 14.082 15H1.918a1.75 1.75 0 0 1-1.543-2.575Zm1.763.707a.25.25 0 0 0-.44 0L1.698 13.132a.25.25 0 0 0 .22.368h12.164a.25.25 0 0 0 .22-.368Zm.53 3.996v2.5a.75.75 0 0 1-1.5 0v-2.5a.75.75 0 0 1 1.5 0ZM9 11a1 1 0 1 1-2 0 1 1 0 0 1 2 0Z",
    ),
    CAUTION(
        "Caution", listOf("markdownAlert.caution.foreground", "editorError.foreground"),
        dark = AlertColours(Color(0xFFDA3633), Color(0xFFF85149)), light = AlertColours(Color(0xFFCF222E), Color(0xFFD1242F)),
        "M4.47.22A.749.749 0 0 1 5 0h6c.199 0 .389.079.53.22l4.25 4.25c.141.14.22.331.22.53v6a.749.749 0 0 1-.22.53l-4.25 4.25A.749.749 0 0 1 11 16H5a.749.749 0 0 1-.53-.22L.22 11.53A.749.749 0 0 1 0 11V5c0-.199.079-.389.22-.53Zm.84 1.28L1.5 5.31v5.38l3.81 3.81h5.38l3.81-3.81V5.31L10.69 1.5ZM8 4a.75.75 0 0 1 .75.75v3.5a.75.75 0 0 1-1.5 0v-3.5A.75.75 0 0 1 8 4Zm0 8a1 1 0 1 1 0-2 1 1 0 0 1 0 2Z",
    );

    internal val icon: Path by lazy { PathParser().parsePathString(path).toPath() }

    companion object {
        private val MARKER = Regex("\\[!([A-Za-z]+)]")

        /** The kind [line] marks, where it is an alert's marker and no more; in either case, as GitHub reads it. */
        internal fun of(line: String): AlertKind? = MARKER.matchEntire(line.trim())?.let { match -> entries.firstOrNull { it.name.equals(match.groupValues[1], ignoreCase = true) } }
    }
}

/** An alert's colours: the line down its left, and its title with its icon. */
class AlertColours(val line: Color, val title: Color)

/**
 * The first line of a quote where it is an alert's marker, apart from the paragraph it began. The quote is drawn as an
 * alert where something follows it, and as any quote where nothing does, as GitHub draws both.
 */
internal class AlertTitle(val kind: AlertKind) : Paragraph()

/** Sets each alert's marker apart as its [AlertTitle]: a quote's of the document itself, not of a list, a quote or an HTML table in it, as on GitHub. */
internal class AlertsExtension : Parser.ParserExtension {
    override fun extend(parserBuilder: Parser.Builder) {
        parserBuilder.postProcessor(AlertPostProcessor)
    }
}

private object AlertPostProcessor : PostProcessor {
    override fun process(node: Node): Node {
        if (node !is Document) return node
        var tables = 0
        var child = node.firstChild
        while (child != null) {
            if (child is HtmlBlock) tables = (tables + HtmlTables.depth(child.literal)).coerceAtLeast(0)
            if (child is BlockQuote && tables == 0) (child.firstChild as? Paragraph)?.let(::split)
            child = child.next
        }
        return node
    }

    private fun split(paragraph: Paragraph) {
        val marker = ArrayList<Text>()
        var end = paragraph.firstChild
        while (end is Text) {
            marker += end
            end = end.next
        }
        if (end != null && end !is SoftLineBreak && end !is HardLineBreak) return
        val kind = AlertKind.of(marker.joinToString("") { it.literal }) ?: return
        val title = AlertTitle(kind)
        for (text in marker) title.appendChild(text)
        end?.unlink()
        // A paragraph has a span for each of its lines.
        val spans = paragraph.sourceSpans
        title.sourceSpans = spans.take(1)
        paragraph.sourceSpans = spans.drop(1)
        paragraph.insertBefore(title)
        if (paragraph.firstChild == null) paragraph.unlink()
    }
}
