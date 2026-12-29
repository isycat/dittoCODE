package ditto.ide.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.Interpreter
import com.sunnychung.lib.multiplatform.kotlite.model.ClassInstance
import com.sunnychung.lib.multiplatform.kotlite.model.KotlinValueHolder
import com.sunnychung.lib.multiplatform.kotlite.model.NullValue
import com.sunnychung.lib.multiplatform.kotlite.model.ObjectType
import com.sunnychung.lib.multiplatform.kotlite.model.RuntimeValue
import com.sunnychung.lib.multiplatform.kotlite.model.VisibilityModifier
import ditto.ide.BlockValue

/**
 * What a kotl value is as a table: a list one, its columns the public properties of its element type, inherited ones
 * after its own, whatever more a subclass in it has; a list of pairs their two parts, a map its keys and values. Null
 * for anything else (a list of numbers or text), which its text says as well.
 */
internal object KotlTables {
    /** The most rows kept, and columns: what a list has more of is only counted, or left out. */
    private const val ROWS = 10_000
    private const val COLUMNS = 50

    /** [value] as a table, its properties read by [interpreter], in whose run this is called. */
    fun of(value: RuntimeValue, interpreter: Interpreter): BlockValue.Table? = when (val held = (value as? KotlinValueHolder<*>)?.value) {
        is Map<*, *> -> if (held.isEmpty()) null else table(listOf("Key", "Value"), held.size, held.entries.asSequence().map { listOf(it.key, it.value) })
        is Collection<*> -> ofAll(held, (value as? ClassInstance)?.typeArguments?.singleOrNull() as? ObjectType, interpreter)
        else -> null
    }

    private fun ofAll(all: Collection<*>, element: ObjectType?, interpreter: Interpreter): BlockValue.Table? {
        if (all.isNotEmpty() && all.all { (it as? KotlinValueHolder<*>)?.value is Pair<*, *> }) {
            return table(listOf("first", "second"), all.size, all.asSequence().map { ((it as KotlinValueHolder<*>).value as Pair<*, *>).toList() })
        }
        val clazz = element?.clazz ?: return null
        val names = clazz.getAllMemberProperties().keys
            .filter { name -> clazz.findMemberPropertyVisibility(name)?.first.let { it == null || it == VisibilityModifier.PUBLIC } }.take(COLUMNS)
        if (names.isEmpty()) return null
        return table(names, all.size, all.asSequence().map { item -> names.map { (item as? ClassInstance)?.findPropertyByDeclaredName(it, interpreter) } })
    }

    private fun table(columns: List<String>, size: Int, rows: Sequence<List<Any?>>) =
        BlockValue.Table(columns, rows.take(ROWS).map { row -> row.map(::text) }.toList(), (size - ROWS).coerceAtLeast(0))

    private fun text(value: Any?): String = when (value) {
        null, is NullValue -> ""
        is RuntimeValue -> value.convertToString()
        else -> value.toString()
    }
}
