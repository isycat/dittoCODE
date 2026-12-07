package ditto.ide.code.kotlin

import org.jetbrains.kotlin.com.intellij.openapi.util.TextRange
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.kdoc.psi.api.KDoc
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtDeclarationWithBody
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.startOffset

/**
 * What a name's documentation says, as IntelliJ's quick documentation does when the pointer rests on it: the
 * declaration's signature as written (annotations, body and initializer left out; a variable's inferred type added),
 * where it is declared, and its KDoc. A shader intrinsic's KDoc names the Slang it is (`normalize(v)`).
 */
object KotlinDocumentation {
    /** The documentation of [declaration], in [file] of package [packageName], for [symbol], which it declares. */
    fun of(declaration: KtDeclaration, symbol: FirBasedSymbol<*>, file: String, packageName: String): String {
        val lines = ArrayList<String>()
        lines += signature(declaration, symbol)
        lines += listOf(packageName, file).filter { it.isNotEmpty() }.joinToString(" · ")
        kdoc(declaration.docComment)?.let { lines += ""; lines += it }
        return lines.joinToString("\n")
    }

    /** [declaration] up to its body or initializer, its annotations and KDoc left out, its spaces folded. */
    fun signature(declaration: KtDeclaration, symbol: FirBasedSymbol<*>? = null): String {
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
        val written = buildString {
            var at = 0
            for (range in cut.sortedBy { it.startOffset }) {
                val from = range.startOffset - start
                if (from >= end) break
                if (from > at) append(text, at, from)
                at = maxOf(at, range.endOffset - start)
            }
            if (at < end) append(text, at, end)
        }.replace(Regex("""\s+"""), " ").trim()
        // A variable without a written type: the type the compiler inferred.
        val inferred = (symbol as? FirVariableSymbol<*>)?.takeIf { (declaration as? KtCallableDeclaration)?.typeReference == null && declaration !is KtClassOrObject }
            ?.let { runCatching { LibrarySources.shown(it.resolvedReturnType) }.getOrNull() }
        return if (inferred != null) "$written: $inferred" else written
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
