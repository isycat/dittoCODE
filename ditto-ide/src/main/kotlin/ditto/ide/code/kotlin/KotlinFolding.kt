// Ported from IntelliJ IDEA's Kotlin plugin (KotlinFoldingBuilder) and platform (CustomFoldingBuilder), intellij-community
// idea/253.30387.90 (Apache License 2.0, Copyright 2000-2025 JetBrains s.r.o. and contributors). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.code.kotlin

import ditto.ide.code.FoldRegion
import ditto.ide.code.FoldingProvider
import org.jetbrains.kotlin.KtNodeTypes
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiFile
import org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace
import org.jetbrains.kotlin.kdoc.lexer.KDocTokens
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtWhenExpression
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.stubs.elements.KtFunctionElementType

/**
 * Kotlin's fold regions as IntelliJ IDEA finds them: a port of its `KotlinFoldingBuilder` (intellij-community, tag
 * idea/253.30387.90, Apache 2.0) over `CustomFoldingBuilder`'s region comments (`// region`, `<editor-fold>`), read from
 * the syntax tree alone. Imports and a comment heading the file start collapsed, as IntelliJ's defaults have them.
 */
object KotlinFolding : FoldingProvider {
    override fun regions(given: CharSequence): List<FoldRegion> = KotlinParsing.parse("Folding.kt", given.toString()) { file -> regions(file) }

    /** [file]'s regions, in the order IntelliJ builds them: region comments, the imports, then the tree's own. */
    fun regions(file: KtFile): List<FoldRegion> {
        val out = ArrayList<FoldRegion>()
        CustomRegions().collect(file.node, Stack(), out, 0)
        val imports = file.importList?.imports.orEmpty()
        val first = imports.firstOrNull()
        if (first != null && imports.size > 1) {
            val keyword = first.firstChild
            out += FoldRegion(keyword.textRange.endOffset + 1, file.importList!!.textRange.endOffset, "...", collapsedByDefault = true)
        }
        tree(file.node, out)
        return out
    }

    /** The tree's regions, parents before their children, walked without recursion, so deep code cannot overflow. */
    private fun tree(root: ASTNode, out: MutableList<FoldRegion>) {
        val stack = ArrayDeque<ASTNode>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            if (needsFolding(node)) {
                val (start, end) = rangeToFold(node)
                if (node.chars.subSequence(start - node.startOffset, end - node.startOffset).contains('\n')) {
                    out += FoldRegion(start, end, placeholder(node), collapsedByDefault = collapsedByDefault(node))
                }
            }
            // Children last first, so the first is taken next.
            var child = node.lastChildNode
            while (child != null) {
                stack.addLast(child)
                child = child.treePrev
            }
        }
    }

    private fun needsFolding(node: ASTNode): Boolean {
        val type = node.elementType
        val parentType = node.treeParent?.elementType
        if (type is KtFunctionElementType) {
            val body = (node.psi as? KtNamedFunction)?.bodyExpression
            if (body != null && body !is KtBlockExpression) return true
        }
        return type == KtNodeTypes.FUNCTION_LITERAL ||
            (type == KtNodeTypes.BLOCK && parentType != KtNodeTypes.FUNCTION_LITERAL && parentType != KtNodeTypes.SCRIPT) ||
            type == KtNodeTypes.CLASS_BODY || type == KtTokens.BLOCK_COMMENT || type == KDocTokens.KDOC ||
            type == KtNodeTypes.STRING_TEMPLATE || type == KtNodeTypes.PRIMARY_CONSTRUCTOR || type == KtNodeTypes.WHEN ||
            type == KtNodeTypes.ANNOTATION_ENTRY || foldsCall(node)
    }

    /** A call with two arguments or more written over more than one line. */
    private fun foldsCall(node: ASTNode): Boolean {
        val call = (node.psi as? KtCallExpression)?.takeUnless { it.valueArguments.size < 2 } ?: return false
        return '\n' in call.text
    }

    private fun rangeToFold(node: ASTNode): Pair<Int, Int> {
        val whole = node.startOffset to node.startOffset + node.textLength
        when (node.elementType) {
            is KtFunctionElementType -> {
                val function = node.psi as? KtNamedFunction
                val fun_ = function?.funKeyword
                val body = function?.bodyExpression
                if (fun_ != null && body != null && body !is KtBlockExpression) {
                    if (node.psi.containingFile.text.substring(fun_.textRange.startOffset, body.textRange.startOffset).contains('\n')) {
                        val lineBreak = generateSequence(body.prevSibling) { it.prevSibling }.firstOrNull { '\n' in it.text }
                        if (lineBreak != null) return lineBreak.textRange.startOffset to body.textRange.endOffset
                    }
                    return body.textRange.startOffset to body.textRange.endOffset
                }
            }
            KtNodeTypes.FUNCTION_LITERAL -> {
                val literal = node.psi as? KtFunctionLiteral
                val l = literal?.lBrace
                val r = literal?.rBrace
                if (l != null && r != null) return l.textRange.startOffset to r.textRange.endOffset
            }
            KtNodeTypes.CALL_EXPRESSION -> {
                val list = (node.psi as? KtCallExpression)?.valueArgumentList
                val l = list?.leftParenthesis
                val r = list?.rightParenthesis
                if (l != null && r != null) return l.textRange.startOffset to r.textRange.endOffset
            }
            KtNodeTypes.WHEN -> {
                val expression = node.psi as? KtWhenExpression
                val open = expression?.openBrace
                val close = expression?.closeBrace
                if (open != null && close != null) return open.textRange.startOffset to close.textRange.endOffset
            }
            KtNodeTypes.ANNOTATION_ENTRY -> {
                (node.psi as? KtAnnotationEntry)?.valueArgumentList?.let { return it.textRange.startOffset to it.textRange.endOffset }
            }
        }
        return whole
    }

    private fun placeholder(node: ASTNode): String = when {
        node.elementType == KtTokens.BLOCK_COMMENT -> "/${firstLineOfComment(node)}.../"
        node.elementType == KDocTokens.KDOC -> "/**${firstLineOfComment(node)}...*/"
        node.elementType == KtNodeTypes.STRING_TEMPLATE -> "\"\"\"${trimmedFirstLineOfString(node).spaced()}...\"\"\""
        node.elementType == KtNodeTypes.PRIMARY_CONSTRUCTOR || node.elementType == KtNodeTypes.CALL_EXPRESSION -> "(...)"
        else -> "{...}"
    }

    private fun trimmedFirstLineOfString(node: ASTNode): String =
        node.text.split("\n").asSequence().map { it.replace("\"\"\"", "").trim() }.firstOrNull(String::isNotEmpty) ?: ""

    private fun String.spaced(): String = if (isEmpty() || endsWith(" ")) this else "$this "

    private fun firstLineOfComment(node: ASTNode): String {
        val line = node.text.split("\n").firstOrNull { commentContents(it).isNotEmpty() } ?: return ""
        return " ${commentContents(line)} "
    }

    private fun commentContents(line: String): String = line.trim().removePrefix("/**").removePrefix("/*").removePrefix("*/").removePrefix("*").trim()

    /** IntelliJ's defaults (`JavaCodeFoldingSettings`): a comment heading the file starts collapsed, as imports do. */
    private fun collapsedByDefault(node: ASTNode): Boolean {
        val type = node.elementType
        if (type == KtTokens.BLOCK_COMMENT || type == KDocTokens.KDOC) {
            val parent = node.psi.parent
            if (parent is PsiFile) return parent.children.firstOrNull { it.textLength != 0 && it !is PsiWhiteSpace } === node.psi
        }
        return false
    }

    private class Stack : ArrayList<ASTNode>()

    /**
     * `CustomFoldingBuilder`'s region comments: `// region name` ... `// endregion` (Visual Studio's) or `<editor-fold
     * desc="name">` ... `</editor-fold>` (NetBeans'), in the style the first such comment of the file uses; each block
     * and class body keeps its own regions, nesting by its comments' order, and a file's comments outside them none.
     */
    private class CustomRegions {
        private var style: Style? = null

        fun collect(node: ASTNode, stack: Stack, out: MutableList<FoldRegion>, depth: Int) {
            val local = if (node.elementType == KtNodeTypes.BLOCK || node.elementType == KtNodeTypes.CLASS_BODY) Stack() else stack
            var child = node.firstChildNode
            while (child != null) {
                if (isStart(child)) {
                    local += child
                } else if (isEnd(child)) {
                    if (local.isNotEmpty()) {
                        val start = local.removeAt(local.lastIndex)
                        val text = start.text
                        out += FoldRegion(start.startOffset, child.startOffset + child.textLength, style!!.placeholder(text), style!!.collapsed(text))
                    }
                } else if (depth < MAX_DEPTH) {
                    collect(child, local, out, depth + 1)
                }
                child = child.treeNext
            }
        }

        private fun isStart(node: ASTNode): Boolean = node.psi is PsiComment && styleFor(node.text)?.isStart(node.text) == true
        private fun isEnd(node: ASTNode): Boolean = node.psi is PsiComment && styleFor(node.text)?.isEnd(node.text) == true

        /** `getDefaultProvider`: the style found first decides the file's; the last of those a comment matches. */
        private fun styleFor(text: String): Style? {
            if (style == null) for (each in Style.entries) if (each.isStart(text) || each.isEnd(text)) style = each
            return style
        }
    }

    private enum class Style {
        NET_BEANS {
            override fun isStart(text: String) = "<editor-fold" in text
            override fun isEnd(text: String) = "</editor-fold" in text
            override fun placeholder(text: String) = text.replaceFirst(Regex(".*desc\\s*=\\s*\"([^\"]*)\".*", RegexOption.DOT_MATCHES_ALL), "$1").trim().ifEmpty { "..." }
            override fun collapsed(text: String) = Regex(".*defaultstate\\s*=\\s*\"collapsed\".*").matches(text)
        },
        VISUAL_STUDIO {
            override fun isStart(text: String) = "region" in text && Regex("[/*#-]*\\s*region.*").matches(text)
            override fun isEnd(text: String) = "endregion" in text && Regex("[/*#-]*\\s*endregion.*").matches(text)
            override fun placeholder(text: String): String {
                val after = text.replaceFirst(Regex("[/*#-]*\\s*region(.*)"), "$1")
                return (if (text.startsWith("/*")) after.removeSuffix("*/").trim() else after.trim()).ifEmpty { "..." }
            }
        };

        abstract fun isStart(text: String): Boolean
        abstract fun isEnd(text: String): Boolean
        abstract fun placeholder(text: String): String
        open fun collapsed(text: String) = false
    }

    /** IntelliJ's `custom.folding.max.lookup.depth`. */
    private const val MAX_DEPTH = 50
}
