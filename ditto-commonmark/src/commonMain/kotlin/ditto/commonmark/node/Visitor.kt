// Ported line for line from commonmark-java 0.32.0 (BSD 2-Clause, Copyright (c) 2015, Robin Stocker).
// Notices: ditto/commonmark/THIRD-PARTY.txt.

package ditto.commonmark.node

/** Visits each kind of node. */
interface Visitor {
    fun visit(blockQuote: BlockQuote)
    fun visit(bulletList: BulletList)
    fun visit(code: Code)
    fun visit(document: Document)
    fun visit(emphasis: Emphasis)
    fun visit(fencedCodeBlock: FencedCodeBlock)
    fun visit(hardLineBreak: HardLineBreak)
    fun visit(heading: Heading)
    fun visit(thematicBreak: ThematicBreak)
    fun visit(htmlInline: HtmlInline)
    fun visit(htmlBlock: HtmlBlock)
    fun visit(image: Image)
    fun visit(indentedCodeBlock: IndentedCodeBlock)
    fun visit(link: Link)
    fun visit(listItem: ListItem)
    fun visit(orderedList: OrderedList)
    fun visit(paragraph: Paragraph)
    fun visit(softLineBreak: SoftLineBreak)
    fun visit(strongEmphasis: StrongEmphasis)
    fun visit(text: Text)
    fun visit(linkReferenceDefinition: LinkReferenceDefinition)
    fun visit(customBlock: CustomBlock)
    fun visit(customNode: CustomNode)
}

/** A visitor that visits every node's children; override what to do with a kind of node. */
abstract class AbstractVisitor : Visitor {
    override fun visit(blockQuote: BlockQuote) = visitChildren(blockQuote)
    override fun visit(bulletList: BulletList) = visitChildren(bulletList)
    override fun visit(code: Code) = visitChildren(code)
    override fun visit(document: Document) = visitChildren(document)
    override fun visit(emphasis: Emphasis) = visitChildren(emphasis)
    override fun visit(fencedCodeBlock: FencedCodeBlock) = visitChildren(fencedCodeBlock)
    override fun visit(hardLineBreak: HardLineBreak) = visitChildren(hardLineBreak)
    override fun visit(heading: Heading) = visitChildren(heading)
    override fun visit(thematicBreak: ThematicBreak) = visitChildren(thematicBreak)
    override fun visit(htmlInline: HtmlInline) = visitChildren(htmlInline)
    override fun visit(htmlBlock: HtmlBlock) = visitChildren(htmlBlock)
    override fun visit(image: Image) = visitChildren(image)
    override fun visit(indentedCodeBlock: IndentedCodeBlock) = visitChildren(indentedCodeBlock)
    override fun visit(link: Link) = visitChildren(link)
    override fun visit(listItem: ListItem) = visitChildren(listItem)
    override fun visit(orderedList: OrderedList) = visitChildren(orderedList)
    override fun visit(paragraph: Paragraph) = visitChildren(paragraph)
    override fun visit(softLineBreak: SoftLineBreak) = visitChildren(softLineBreak)
    override fun visit(strongEmphasis: StrongEmphasis) = visitChildren(strongEmphasis)
    override fun visit(text: Text) = visitChildren(text)
    override fun visit(linkReferenceDefinition: LinkReferenceDefinition) = visitChildren(linkReferenceDefinition)
    override fun visit(customBlock: CustomBlock) = visitChildren(customBlock)
    override fun visit(customNode: CustomNode) = visitChildren(customNode)

    protected open fun visitChildren(parent: Node) {
        var node = parent.firstChild
        while (node != null) {
            val next = node.next
            node.accept(this)
            node = next
        }
    }
}
