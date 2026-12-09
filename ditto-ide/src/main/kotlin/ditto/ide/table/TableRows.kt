package ditto.ide.table

import ditto.ide.code.CodeFind
import ditto.ide.code.FindQuery

/**
 * Records as they stood at one moment: the text's lines and where each record begins, read off the UI thread while
 * the text is edited on it.
 */
class RecordsSnapshot(private val lines: List<String>, private val starts: IntArray, val size: Int, private val lastLine: Int, private val reader: DelimitedReader) {
    private fun line(index: Int): String = lines[index]
    private fun last(record: Int): Int = if (record + 1 < size) starts[record + 1] - 1 else lastLine

    fun values(record: Int): Array<String> = reader.values(::line, starts[record], last(record))
    fun value(record: Int, column: Int): String? = reader.value(::line, starts[record], last(record), column)
}

/** A column's sort: by [column], [descending] or not. */
data class TableSort(val column: Int, val descending: Boolean)

/**
 * A column's filter as typed: a value it contains (case ignored), or one compared with `=`, `!=`, `>`, `<`, `>=` or
 * `<=`, as numbers where both are, else as text (`=` and `!=` ignoring case).
 */
class CellFilter private constructor(private val op: String, private val operand: String) {
    private val number = operand.toDoubleOrNull()

    fun matches(value: String?): Boolean {
        val cell = value ?: ""
        if (op.isEmpty()) return cell.contains(operand, ignoreCase = true)
        val cellNumber = number?.let { cell.trim().toDoubleOrNull() }
        val order = if (number != null && cellNumber != null) cellNumber.compareTo(number) else cell.compareTo(operand, ignoreCase = true)
        return when (op) {
            "=" -> order == 0
            "!=" -> order != 0
            ">" -> order > 0
            "<" -> order < 0
            ">=" -> order >= 0
            else -> order <= 0
        }
    }

    companion object {
        private val OPS = listOf(">=", "<=", "!=", "=", ">", "<")

        /** [typed] as a filter; null where it is blank, filtering nothing. */
        fun of(typed: String): CellFilter? {
            if (typed.isBlank()) return null
            val op = OPS.firstOrNull { typed.startsWith(it) } ?: return CellFilter("", typed)
            return CellFilter(op, typed.substring(op.length).trim())
        }
    }
}

/** What the table shows: which records, in what order, and which of their cells [find] matches. */
class TableRows(
    /** The records shown, in order. */
    val order: IntArray,
    /** The cells the find query matches, `record shl 32 or column`, in order of record then column. */
    val matches: LongArray,
    /** Why the find query does not read (a regular expression's error), or null. */
    val error: String? = null,
) {
    /** Whether [record]'s cell in [column] matches the find query. */
    fun matches(record: Int, column: Int): Boolean = java.util.Arrays.binarySearch(matches, pack(record, column)) >= 0

    /** How many matches lie in the rows shown above [row], in the order they show; null where there are none. */
    fun matchesBefore(row: Int): Int? = before?.getOrNull(row)

    // Counted once, by record then over the rows in order: as many steps as there are rows and matches.
    private val before: IntArray? by lazy {
        if (matches.isEmpty()) return@lazy null
        val perRecord = IntArray((matches.last() ushr 32).toInt() + 1)
        for (match in matches) perRecord[(match ushr 32).toInt()]++
        val out = IntArray(order.size + 1)
        for (i in order.indices) out[i + 1] = out[i] + perRecord.getOrElse(order[i]) { 0 }
        out
    }

    /** Whether any of [record]'s cells match the find query. */
    fun anyIn(record: Int): Boolean {
        val at = java.util.Arrays.binarySearch(matches, pack(record, 0))
        val next = if (at >= 0) at else -at - 1
        return next < matches.size && (matches[next] ushr 32).toInt() == record
    }

    companion object {
        fun pack(record: Int, column: Int): Long = (record.toLong() shl 32) or column.toLong()

        /**
         * The rows of [records] past the [header] (a count of records, 0 or 1) that every one of [filters] (by column)
         * lets through, and where [onlyMatching] those [find] matches, in [sort]'s order (as written where null).
         * Numbers sort as numbers where every value in the column that is not empty is one; text sorts with its runs of
         * digits as numbers, case ignored. Empty values sort last either way. Stable, so ties keep the file's order.
         * Stops early, returning null, once [cancelled].
         */
        fun compute(
            records: RecordsSnapshot, header: Int, filters: Map<Int, String>, find: FindQuery, onlyMatching: Boolean, sort: TableSort?,
            cancelled: () -> Boolean = { false },
        ): TableRows? {
            val parsed = filters.mapNotNull { (column, typed) -> CellFilter.of(typed)?.let { column to it } }
            try {
                CodeFind.matches(find)
            } catch (failure: java.util.regex.PatternSyntaxException) {
                return TableRows(IntArray(0), LongArray(0), failure.description)
            }
            // Read in chunks of records side by side on every core, each with its own matcher, then put in order.
            val first = minOf(header, records.size)
            val chunks = (records.size - first + CHUNK - 1) / CHUNK
            val shownParts = arrayOfNulls<IntArray>(chunks)
            val matchParts = arrayOfNulls<LongArray>(chunks)
            val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
            java.util.stream.IntStream.range(0, chunks).parallel().forEach { chunk ->
                if (stopped.get() || cancelled()) {
                    stopped.set(true)
                    return@forEach
                }
                val matcher = CodeFind.matches(find)
                val from = first + chunk * CHUNK
                val to = minOf(records.size, from + CHUNK)
                val order = IntArray(to - from)
                var count = 0
                var matches = LongArray(16)
                var matched = 0
                for (record in from until to) {
                    val values = if (parsed.isEmpty() && matcher == null) null else records.values(record)
                    if (values != null && parsed.any { (column, filter) -> !filter.matches(values.getOrNull(column)) }) continue
                    if (values != null && matcher != null) {
                        val before = matched
                        for (column in values.indices) if (matcher(values[column])) {
                            if (matched == matches.size) matches = matches.copyOf(matches.size * 2)
                            matches[matched++] = pack(record, column)
                        }
                        if (onlyMatching && matched == before) continue
                    }
                    order[count++] = record
                }
                shownParts[chunk] = order.copyOf(count)
                matchParts[chunk] = matches.copyOf(matched)
            }
            if (stopped.get()) return null
            val shown = concat(shownParts.map { it!! })
            val matches = concatLongs(matchParts.map { it!! })
            if (sort != null) sortRows(records, shown, sort, cancelled) ?: return null
            return TableRows(shown, matches)
        }

        /** How many records one core reads at a time. */
        private const val CHUNK = 16_384

        /** Sorts [shown] by [sort]'s column; null where [cancelled] stopped it. */
        private fun sortRows(records: RecordsSnapshot, shown: IntArray, sort: TableSort, cancelled: () -> Boolean): Unit? {
            val keys = arrayOfNulls<String>(shown.size)
            val numbers = DoubleArray(shown.size)
            val text = java.util.concurrent.atomic.AtomicBoolean(false)
            java.util.stream.IntStream.range(0, (shown.size + CHUNK - 1) / CHUNK).parallel().forEach { chunk ->
                if (cancelled()) return@forEach
                for (i in chunk * CHUNK until minOf(shown.size, (chunk + 1) * CHUNK)) {
                    val value = records.value(shown[i], sort.column)?.takeIf { it.isNotEmpty() } ?: continue
                    keys[i] = value
                    if (!text.get()) {
                        val number = value.trim().toDoubleOrNull()
                        if (number == null) text.set(true) else numbers[i] = number
                    }
                }
            }
            if (cancelled()) return null
            val numeric = !text.get()
            val sign = if (sort.descending) -1 else 1
            // Positions into [shown], sorted side by side; ties kept in the file's order by their positions.
            val positions = Array(shown.size) { it }
            java.util.Arrays.parallelSort(positions) { a, b ->
                val ka = keys[a]
                val kb = keys[b]
                val order = when {
                    ka == null || kb == null -> (if (ka == null) 1 else 0) - (if (kb == null) 1 else 0)
                    numeric -> sign * numbers[a].compareTo(numbers[b])
                    else -> sign * naturalCompare(ka, kb)
                }
                if (order != 0) order else a.compareTo(b)
            }
            val sorted = IntArray(shown.size) { shown[positions[it]] }
            System.arraycopy(sorted, 0, shown, 0, shown.size)
            return Unit
        }

        private fun concat(parts: List<IntArray>): IntArray {
            val out = IntArray(parts.sumOf { it.size })
            var at = 0
            for (part in parts) {
                System.arraycopy(part, 0, out, at, part.size)
                at += part.size
            }
            return out
        }

        private fun concatLongs(parts: List<LongArray>): LongArray {
            val out = LongArray(parts.sumOf { it.size })
            var at = 0
            for (part in parts) {
                System.arraycopy(part, 0, out, at, part.size)
                at += part.size
            }
            return out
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
    }
}
