// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.ext.task.list.items

import ditto.commonmark.Extension
import ditto.commonmark.node.AbstractVisitor
import ditto.commonmark.node.CustomNode
import ditto.commonmark.node.ListItem
import ditto.commonmark.node.Node
import ditto.commonmark.node.Paragraph
import ditto.commonmark.node.Text
import ditto.commonmark.parser.Parser
import ditto.commonmark.parser.PostProcessor

/** A marker node indicating that a list item contains a task. */
class TaskListItemMarker(val isChecked: Boolean) : CustomNode()

/**
 * Extension for adding task list items: a list item starting with `[ ]` or `[x]` gets a [TaskListItemMarker] as its
 * first child (GitHub Flavored Markdown, https://github.github.com/gfm/#task-list-items-extension-).
 */
class TaskListItemsExtension private constructor() : Parser.ParserExtension {
    override fun extend(parserBuilder: Parser.Builder) {
        parserBuilder.postProcessor(TaskListItemPostProcessor())
    }

    companion object {
        fun create(): Extension = TaskListItemsExtension()
    }
}

internal class TaskListItemPostProcessor : PostProcessor {
    override fun process(node: Node): Node {
        node.accept(TaskListItemVisitor())
        return node
    }

    private class TaskListItemVisitor : AbstractVisitor() {
        override fun visit(listItem: ListItem) {
            val child = listItem.firstChild
            if (child is Paragraph) {
                val node = child.firstChild
                if (node is Text) {
                    val match = REGEX_TASK_LIST_ITEM.matchEntire(node.literal)
                    if (match != null) {
                        val checked = match.groupValues[1]
                        val isChecked = checked == "X" || checked == "x"

                        // Add the task list item marker node as the first child of the list item.
                        listItem.prependChild(TaskListItemMarker(isChecked))

                        // Parse the node using the input after the task marker (in other words, group 2 from the
                        // matcher). (Note that the String has been trimmed, so we should add a space between the
                        // TaskListItemMarker and the text that follows it when we come to render it).
                        node.literal = match.groupValues[2]
                    }
                }
            }
            visitChildren(listItem)
        }
    }

    private companion object {
        val REGEX_TASK_LIST_ITEM = Regex("^\\[([xX\\s])]\\s+(.*)")
    }
}
