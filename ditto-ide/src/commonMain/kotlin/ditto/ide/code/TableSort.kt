package ditto.ide.code

import kotlin.concurrent.Volatile

/** One column's part of a table's sort: by [column], [descending] or not. Rows sort by a list of these, the first deciding first. */
data class TableSort(val column: Int, val descending: Boolean)

/**
 * This sort after a click on [column]'s arrow: up, down, then as written. Where [adding] (Shift held), the column joins
 * the columns sorted by, after them, or turns or leaves where it is one, as Excel and IntelliJ's tables sort by several
 * columns.
 */
fun List<TableSort>.clicked(column: Int, adding: Boolean = false): List<TableSort> {
    val at = indexOfFirst { it.column == column }
    val now = getOrNull(at)
    return when {
        !adding && (now == null || size > 1) -> listOf(TableSort(column, descending = false))
        !adding -> if (now!!.descending) emptyList() else listOf(TableSort(column, descending = true))
        now == null -> this + TableSort(column, descending = false)
        !now.descending -> toMutableList().also { it[at] = TableSort(column, descending = true) }
        else -> filterIndexed { i, _ -> i != at }
    }
}

/**
 * One sorted column's values for [size] rows, [descending] or not: numbers sort as numbers where every value that is not
 * empty is one; text sorts with its runs of digits as numbers, case ignored. Empty values sort last either way. Rows may
 * be [put] from several threads, each its own; they are compared once all are.
 */
class SortKey(size: Int, descending: Boolean) {
    private val sign = if (descending) -1 else 1
    private val text = arrayOfNulls<String>(size)
    private val numbers = DoubleArray(size)

    @Volatile
    private var numeric = true

    fun put(row: Int, value: String) {
        if (value.isEmpty()) return
        text[row] = value
        if (!numeric) return
        val number = value.trim().toDoubleOrNull()
        if (number == null) numeric = false else numbers[row] = number
    }

    fun compare(a: Int, b: Int): Int {
        val ka = text[a]
        val kb = text[b]
        return when {
            ka == null || kb == null -> (if (ka == null) 1 else 0) - (if (kb == null) 1 else 0)
            numeric -> sign * numbers[a].compareTo(numbers[b])
            else -> sign * naturalCompare(ka, kb)
        }
    }
}

/** Compares rows [a] and [b] by these keys in turn; those equal in every one stay in the order they are written. */
fun List<SortKey>.compare(a: Int, b: Int): Int {
    for (key in this) {
        val order = key.compare(a, b)
        if (order != 0) return order
    }
    return a.compareTo(b)
}

/** Compares [a] and [b] as people read them: case ignored, runs of digits by their value ("row 9" before "row 10"). */
fun naturalCompare(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        val ca = a[i]
        val cb = b[j]
        if (ca.isDigit() && cb.isDigit()) {
            var ei = i
            while (ei < a.length && a[ei].isDigit()) ei++
            var ej = j
            while (ej < b.length && b[ej].isDigit()) ej++
            // Leading zeros aside, the longer run is the larger number.
            var si = i
            while (si < ei - 1 && a[si] == '0') si++
            var sj = j
            while (sj < ej - 1 && b[sj] == '0') sj++
            val lengths = (ei - si).compareTo(ej - sj)
            if (lengths != 0) return lengths
            for (k in 0 until ei - si) {
                val d = a[si + k].compareTo(b[sj + k])
                if (d != 0) return d
            }
            i = ei
            j = ej
        } else {
            val d = ca.lowercaseChar().compareTo(cb.lowercaseChar())
            if (d != 0) return d
            i++
            j++
        }
    }
    return (a.length - i).compareTo(b.length - j)
}
