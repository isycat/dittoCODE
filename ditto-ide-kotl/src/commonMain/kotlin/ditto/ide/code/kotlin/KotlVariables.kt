package ditto.ide.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.model.ASTNode
import com.sunnychung.lib.multiplatform.kotlite.model.DestructuringDeclarationNode
import com.sunnychung.lib.multiplatform.kotlite.model.KotlinValueHolder
import com.sunnychung.lib.multiplatform.kotlite.model.NullValue
import com.sunnychung.lib.multiplatform.kotlite.model.PropertyDeclarationNode
import com.sunnychung.lib.multiplatform.kotlite.model.RuntimeValue
import com.sunnychung.lib.multiplatform.kotlite.model.StringValue
import com.sunnychung.lib.multiplatform.kotlite.model.SymbolTable
import ditto.ide.BlockVariable

/** The variables a script's statements declared, each with the type it was declared with or given, and what it holds now. */
internal object KotlVariables {
    /** Of a value's text, the most kept, and of a list's or a map's elements. */
    private const val CHARS = 200
    private const val ELEMENTS = 20

    /** The variables [statements] declared among [globals], the scope they ran in; called in the run, as a value's text may be the script's own. */
    fun of(statements: List<ASTNode>, globals: SymbolTable): List<BlockVariable> =
        statements.flatMap { if (it is DestructuringDeclarationNode) it.parts else listOfNotNull(it as? PropertyDeclarationNode) }
            // One with a getter or a delegate is code, which looking at it does not run.
            .filter { it.receiver == null && it.accessors == null && it.delegate == null && it.name != "_" }
            .mapNotNull { node ->
                runCatching {
                    val name = node.transformedRefName ?: node.name
                    val value = globals.read(name)
                    BlockVariable(node.name, globals.getPropertyType(name).first.type.descriptiveName, line(text(value, 0)))
                }.getOrNull()
            }

    private fun line(text: String): String = text.take(CHARS + 1).replace("\r", "").replace("\n", "\\n").let { if (it.length > CHARS) it.take(CHARS) + "…" else it }

    private fun text(value: Any?, depth: Int): String {
        val held = (value as? KotlinValueHolder<*>)?.value ?: value
        return when {
            value == null || value is NullValue -> "null"
            value is StringValue -> "\"" + value.value.take(CHARS + 1) + "\""
            held is Collection<*> && depth < 3 -> held.asSequence().joinToString(", ", "[", "]", ELEMENTS, "…") { text(it, depth + 1) }
            held is Map<*, *> && depth < 3 -> held.entries.asSequence().joinToString(", ", "{", "}", ELEMENTS, "…") { text(it.key, depth + 1) + "=" + text(it.value, depth + 1) }
            value is RuntimeValue -> value.convertToString()
            else -> value.toString()
        }
    }
}
