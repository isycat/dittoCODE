package ditto.ide.code.kotlin

import org.jetbrains.kotlin.com.intellij.openapi.util.TextRange
import org.jetbrains.kotlin.kdoc.psi.api.KDoc
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtDeclarationWithBody
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.startOffset

/** A declaration as its popup shows it ([KotlinInspection]): its signature as written (annotations, body and initializer left out), and its KDoc. */
object KotlinDocumentation {
    /** [declaration] up to its body or initializer, its annotations and KDoc left out, its spaces folded. */
    fun signature(declaration: KtDeclaration): String {
        val start = declaration.startOffset
        val text = declaration.text
        val end = when (declaration) {
            is KtDeclarationWithBody -> (declaration.equalsToken ?: declaration.bodyExpression)?.startOffset
            is KtProperty -> (declaration.equalsToken ?: declaration.delegate ?: declaration.accessors.firstOrNull())?.startOffset
            is KtClassOrObject -> declaration.body?.startOffset
            else -> null
        }?.minus(start) ?: text.length
        val cut = ArrayList<TextRange>()
        declaration.docComment?.let { cut += it.textRange }
        declaration.collectDescendantsOfType<KtAnnotationEntry>().filter { it.textRange.endOffset - start <= end }.forEach { cut += it.textRange }
        return buildString {
            var at = 0
            for (range in cut.sortedBy { it.startOffset }) {
                val from = range.startOffset - start
                if (from >= end) break
                if (from > at) append(text, at, from)
                at = maxOf(at, range.endOffset - start)
            }
            if (at < end) append(text, at, end)
        }.replace(Regex("""\s+"""), " ").trim()
    }

    /** A KDoc's text: its markers taken off each line, its paragraphs kept. */
    fun kdoc(doc: KDoc?): String? {
        val text = doc?.text ?: return null
        return text.removePrefix("/**").removeSuffix("*/").lines()
            .map { it.trim().removePrefix("*").removePrefix(" ").trimEnd() }
            .dropWhile { it.isEmpty() }.dropLastWhile { it.isEmpty() }
            .joinToString("\n").ifEmpty { null }
    }
}
