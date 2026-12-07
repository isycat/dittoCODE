package ditto.ide.code.kotlin

import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassLiteralExpression
import org.jetbrains.kotlin.psi.KtLiteralStringTemplateEntry
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * The asset paths Universal Composition definitions name, a model (`+ Mesh::class("models/coin.glb")`) or a
 * component's asset (`assetAt("prefabs/Lamp.collision")`), kept naming their assets as the assets are renamed or
 * moved: read from the syntax tree, so a path is rewritten only where a Mesh entry or `assetAt` names it, never in a
 * comment, another call or a string that happens to read the same.
 */
object ModelPaths {
    /**
     * [text], of the file [name], with every Mesh entry's model path and `assetAt` path that [moves] has a new path for
     * (old path to new) naming the new one; null where it names none of them.
     */
    fun renamed(name: String, text: String, moves: Map<String, String>): String? {
        if (moves.keys.none { it in text }) return null
        val edits = KotlinParsing.parse(name, text) { file ->
            file.collectDescendantsOfType<KtCallExpression>().mapNotNull { call ->
                val type = (call.calleeExpression as? KtClassLiteralExpression)?.receiverExpression as? KtSimpleNameExpression
                val named = (call.calleeExpression as? KtSimpleNameExpression)?.getReferencedName()
                if (type?.getReferencedName() != "Mesh" && named != "assetAt") return@mapNotNull null
                val path = call.valueArguments.firstOrNull()?.getArgumentExpression() as? KtStringTemplateExpression ?: return@mapNotNull null
                val entry = path.entries.singleOrNull() as? KtLiteralStringTemplateEntry ?: return@mapNotNull null
                val to = moves[entry.text] ?: return@mapNotNull null
                Triple(entry.textRange.startOffset, entry.textRange.endOffset, to)
            }
        }
        if (edits.isEmpty()) return null
        val written = StringBuilder(text)
        for ((start, end, to) in edits.sortedByDescending { it.first }) written.replace(start, end, escaped(to))
        return written.toString()
    }

    /** [path] as a Kotlin string's contents. */
    private fun escaped(path: String) = path.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$")
}
