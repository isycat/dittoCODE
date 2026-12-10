package ditto.ide.table

import ditto.ide.code.parallelMap
import kotlin.concurrent.Volatile

/** A switch the cores reading side by side may turn on, and all see once it is: a read that is stopped, a column that is no number. */
internal class Flag {
    @Volatile
    var raised: Boolean = false
        private set

    fun raise() {
        raised = true
    }
}

/** How many entries one core sorts before the sorted runs are merged. */
private const val SORT_RUN = 32_768

/**
 * Sorts this array by [compare], the runs of it sorted on every core and then merged two by two, in order: the order
 * Java's `Arrays.parallelSort` gives where [compare] tells no two entries apart only where they are the same.
 */
internal fun Array<Int>.parallelSort(compare: (Int, Int) -> Int) {
    val order = Comparator<Int> { a, b -> compare(a, b) }
    if (size <= SORT_RUN) return sortWith(order)
    var runs: List<Array<Int>> = parallelMap((size + SORT_RUN - 1) / SORT_RUN) { run ->
        copyOfRange(run * SORT_RUN, minOf(size, (run + 1) * SORT_RUN)).also { it.sortWith(order) }
    }
    while (runs.size > 1) {
        val before = runs
        runs = parallelMap((before.size + 1) / 2) { i ->
            if (2 * i + 1 < before.size) merged(before[2 * i], before[2 * i + 1], order) else before[2 * i]
        }
    }
    runs[0].copyInto(this)
}

private fun merged(a: Array<Int>, b: Array<Int>, order: Comparator<Int>): Array<Int> {
    val out = arrayOfNulls<Int>(a.size + b.size)
    var i = 0
    var j = 0
    var at = 0
    while (i < a.size && j < b.size) out[at++] = if (order.compare(b[j], a[i]) < 0) b[j++] else a[i++]
    while (i < a.size) out[at++] = a[i++]
    while (j < b.size) out[at++] = b[j++]
    @Suppress("UNCHECKED_CAST")
    return out as Array<Int>
}
