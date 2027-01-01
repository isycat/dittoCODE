package ditto.ide.code.kotlin

import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtWhenExpression

/**
 * Code written over several lines as the same code on one, for the interface editor's fields, which are one line
 * each, and the lines given back to what is typed in such a field. Worked out on the syntax tree: a line's end
 * between two statements becomes a semicolon, one before a dot nothing, and what comes out is read again and held
 * to the same words in the same order.
 */
object CodeLines {
    private const val INTO = "val linked = "

    /**
     * [code], an expression, on one line. [code] itself where it is on one already, and where it cannot be: it holds
     * a string or a comment of several lines, or does not read as one expression.
     */
    fun flat(code: String): String {
        if ('\n' !in code) return code
        val flat = KotlinParsing.parse("Lines.kt", "$INTO$code\n") { file ->
            val whole = whole(file.declarations.filterIsInstance<KtProperty>().firstOrNull()?.initializer, code) ?: return@parse null
            val out = StringBuilder()
            for (leaf in leaves(whole)) {
                val text = leaf.text
                when {
                    leaf is PsiWhiteSpace -> out.append(if ('\n' in text) between(leaf) else text)
                    leaf is PsiComment && leaf.node.elementType == KtTokens.EOL_COMMENT -> {
                        val said = text.removePrefix("//").trim()
                        if ("*/" in said) return@parse null
                        out.append("/* ").append(said).append(" */")
                    }
                    '\n' in text -> return@parse null
                    else -> out.append(text)
                }
            }
            Flat(out.toString(), words(whole))
        } ?: return code
        // Read again, it is the same code: one expression, of the same words but for the semicolons put in.
        val same = KotlinParsing.parse("Lines.kt", "$INTO${flat.code}\n") { file ->
            whole(file.declarations.filterIsInstance<KtProperty>().firstOrNull()?.initializer, flat.code)?.let(::words) == flat.words
        }
        return if (same) flat.code else code
    }

    private class Flat(val code: String, val words: List<String>)

    /** [initializer] where it is all of [code], read with no error. */
    private fun whole(initializer: KtExpression?, code: String): KtExpression? =
        initializer?.takeIf { it.textRange.endOffset - INTO.length == code.trimEnd().length && !PsiTreeUtil.hasErrorElements(it) }

    private fun leaves(of: PsiElement): Sequence<PsiElement> {
        val end = of.textRange.endOffset
        return generateSequence(PsiTreeUtil.firstChild(of)) { PsiTreeUtil.nextLeaf(it) }.takeWhile { it.textRange.startOffset < end }
    }

    /** What [of] says, word by word: all but its spaces, its comments and the semicolons between its statements. */
    private fun words(of: PsiElement): List<String> =
        leaves(of).filter { it !is PsiWhiteSpace && it !is PsiComment && it.node.elementType != KtTokens.SEMICOLON }.map { it.text }.toList()

    /** What stands on one line where [space], which holds a line's end, stands between two words. */
    private fun between(space: PsiWhiteSpace): String {
        val before = generateSequence(PsiTreeUtil.prevLeaf(space)) { PsiTreeUtil.prevLeaf(it) }.firstOrNull { it !is PsiWhiteSpace && it !is PsiComment }?.node?.elementType
        val after = generateSequence(PsiTreeUtil.nextLeaf(space)) { PsiTreeUtil.nextLeaf(it) }.firstOrNull { it !is PsiWhiteSpace && it !is PsiComment }?.node?.elementType
        return when {
            after == KtTokens.DOT || after == KtTokens.SAFE_ACCESS || before == KtTokens.DOT || before == KtTokens.SAFE_ACCESS -> ""
            before == KtTokens.LPAR || before == KtTokens.LBRACKET || after == KtTokens.RPAR || after == KtTokens.RBRACKET || after == KtTokens.COMMA -> ""
            before == KtTokens.LBRACE || after == KtTokens.RBRACE || before == KtTokens.SEMICOLON -> " "
            // After a comment that was a line's own: what parts the statements stands before the comment already.
            PsiTreeUtil.prevLeaf(space) is PsiComment -> " "
            // Two statements, or two branches of a `when`, which only their lines kept apart.
            space.parent is KtBlockExpression || space.parent is KtWhenExpression -> "; "
            else -> " "
        }
    }

    /** A chain's calls as written: what stands between each and what it is called on, and each from its name to its end. */
    private class Chain(val starts: List<Int>, val dots: List<Int>, val ends: List<Int>, val code: String) {
        fun separator(link: Int) = code.substring(starts[link], dots[link])
        fun call(link: Int) = code.substring(dots[link] + 1, ends[link])
    }

    private fun chain(code: String): Chain? = KotlinParsing.parse("Lines.kt", "$INTO$code\n") { file ->
        val whole = whole(file.declarations.filterIsInstance<KtProperty>().firstOrNull()?.initializer, code) ?: return@parse null
        val (root, links) = ModifierAligns.chain(whole)
        if (root !is KtNameReferenceExpression || links.isEmpty()) return@parse null
        val dotted = links.map { it.parent as? KtDotQualifiedExpression ?: return@parse null }
        Chain(
            dotted.map { it.receiverExpression.textRange.endOffset - INTO.length }, dotted.map { it.operationTokenNode.textRange.startOffset - INTO.length },
            links.map { it.textRange.endOffset - INTO.length }, code,
        )
    }

    /**
     * [typed], a chain of calls typed on one line where [like] stood on several, with [like]'s lines: each call
     * goes on a line of its own where the call at its place in [like] did (those past [like]'s last as its last),
     * and a call typed as [like] has it on one line ([flat]) is written as [like] wrote it. [typed] itself where
     * either is no chain of calls on a name, or [like] is on one line.
     */
    fun shaped(typed: String, like: String): String {
        if ('\n' !in like || '\n' in typed) return typed
        val was = chain(like) ?: return typed
        val now = chain(typed) ?: return typed
        val written = was.starts.indices.associate { flat(was.call(it)).trim() to was.call(it) }
        return buildString {
            append(typed, 0, now.starts[0])
            for (link in now.starts.indices) {
                append(was.separator(minOf(link, was.starts.lastIndex)))
                append('.')
                append(now.call(link).let { written[it.trim()] ?: it })
                append(typed, now.ends[link], now.starts.getOrElse(link + 1) { typed.length })
            }
        }
    }
}
