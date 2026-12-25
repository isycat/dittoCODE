package ditto.ide.csv

import toolkit.text.loc

/**
 * A column's filter as typed in its field, as Excel's custom filters and more:
 *
 * - `text` holds it (case ignored); `!text` does not; `^text` begins with it, `text$` ends with it;
 * - `*` and `?` in it match any run of characters and any one, over the whole value, as Excel's wildcards;
 * - `=`, `!=`, `>`, `<`, `>=`, `<=` compare, as numbers where both are, else as text (case ignored), a value that is
 *   no number being neither more nor less than a number; `=` alone is empty,
 *   `!=` alone is not;
 * - `a..b` lies between them, both included (as numbers where both are);
 * - `/expression/` is a regular expression found in the value (case ignored);
 * - `"…"` is its text as it stands, `&`, `|` and the rest included (a quote in it doubled);
 * - conditions joined by `&` must all hold and by `|` any, `&` binding first: `>10 & <20 | =0`.
 *
 * A filter that does not read (a regular expression's error, a quote left open) filters nothing and says why ([of]).
 */
class CellFilter private constructor(private val any: List<List<Condition>>) {
    fun matches(value: String?): Boolean {
        val cell = value ?: ""
        return any.any { all -> all.all { it.matches(cell) } }
    }

    /** One condition on a cell's value. */
    private fun interface Condition {
        fun matches(cell: String): Boolean
    }

    /** What [typed] reads as: its filter, or why it does not read. */
    class Reading(val filter: CellFilter?, val error: String?)

    companion object {
        private val OPS = listOf(">=", "<=", "!=", "=", ">", "<")

        /** [typed] as a filter; null where it is blank, filtering nothing, or does not read ([read] says why). */
        fun of(typed: String): CellFilter? = read(typed).filter

        /** [typed] read: its filter (none where blank), or why it does not read. */
        fun read(typed: String): Reading {
            if (typed.isBlank()) return Reading(null, null)
            return try {
                Reading(CellFilter(split(typed, '|').map { part -> split(part, '&').map { condition(it.trim()) } }), null)
            } catch (failure: FilterSyntax) {
                Reading(null, failure.description)
            }
        }

        /** [typed] in words, as a column's name and a chip show it: `>=20` as "≥ 20", `!ABS` as "not ABS"; null where it does not read. */
        fun said(typed: String): String? {
            if (typed.isBlank() || read(typed).filter == null) return null
            return split(typed, '|').joinToString(" or ".loc) { part -> split(part, '&').joinToString(" and ".loc) { sayCondition(it.trim()) } }
        }

        private fun sayCondition(typed: String): String {
            if (typed.startsWith("!") && !typed.startsWith("!=")) return "not {what}".loc("what" to sayCondition(typed.substring(1).trim()))
            val op = OPS.firstOrNull { typed.startsWith(it) }
            if (op != null) {
                val operand = typed.substring(op.length).trim()
                if (operand.isEmpty()) return if (op == "=") "empty".loc else "not empty".loc
                return (SIGNS[op] ?: op) + " " + operand
            }
            if (typed.startsWith("/") || typed.startsWith("\"") || between(typed) == null) return typed
            return "{low} to {high}".loc("low" to typed.substringBefore("..").trim(), "high" to typed.substringAfter("..").trim())
        }

        private val SIGNS = mapOf(">=" to "≥", "<=" to "≤", "!=" to "≠")

        private class FilterSyntax(val description: String) : Exception(description)

        /** [text] split at each [at] outside quotes and a regular expression's slashes. */
        private fun split(text: String, at: Char): List<String> {
            val out = ArrayList<String>()
            var from = 0
            var quoted = false
            var slashed = false
            var i = 0
            while (i < text.length) {
                val c = text[i]
                when {
                    quoted -> if (c == '"') quoted = false
                    slashed -> if (c == '\\') i++ else if (c == '/') slashed = false
                    c == '"' -> quoted = true
                    c == '/' && startsCondition(text, from, i) -> slashed = true
                    c == at -> {
                        out += text.substring(from, i)
                        from = i + 1
                    }
                }
                i++
            }
            if (quoted) throw FilterSyntax("A quote is left open".loc)
            out += text.substring(from)
            return out
        }

        /** Whether [i] begins a condition's operand in [text] from [from]: only a `!` or an operator and spaces before it. */
        private fun startsCondition(text: String, from: Int, i: Int): Boolean {
            val before = text.substring(from, i).trim().trimStart('!')
            return before.isEmpty() || before in OPS
        }

        private fun condition(typed: String): Condition {
            if (typed.isEmpty()) throw FilterSyntax("A condition is empty, beside & or |".loc)
            if (typed.startsWith("!") && !typed.startsWith("!=")) {
                val inner = condition(typed.substring(1).trim())
                return Condition { !inner.matches(it) }
            }
            val op = OPS.firstOrNull { typed.startsWith(it) }
            if (op != null) return compare(op, typed.substring(op.length).trim())
            if (typed.startsWith("/")) return regex(typed)
            if (typed.startsWith("\"")) {
                val literal = unquote(typed)
                return Condition { it.contains(literal, ignoreCase = true) }
            }
            between(typed)?.let { return it }
            val begins = typed.startsWith("^")
            val ends = typed.endsWith("$") && typed.length > (if (begins) 2 else 1)
            val text = typed.substring(if (begins) 1 else 0, typed.length - if (ends) 1 else 0)
            if ('*' in text || '?' in text) return wildcard(text, begins || !ends, ends || !begins)
            return when {
                begins && ends -> Condition { it.equals(text, ignoreCase = true) }
                begins -> Condition { it.startsWith(text, ignoreCase = true) }
                ends -> Condition { it.endsWith(text, ignoreCase = true) }
                else -> Condition { it.contains(text, ignoreCase = true) }
            }
        }

        /** A quoted operand's text; [typed] itself where it is not quoted. */
        private fun unquote(typed: String): String {
            if (!typed.startsWith("\"")) return typed
            if (typed.length < 2 || !typed.endsWith("\"")) throw FilterSyntax("A quote is left open".loc)
            return typed.substring(1, typed.length - 1).replace("\"\"", "\"")
        }

        private fun compare(op: String, typedOperand: String): Condition {
            val operand = unquote(typedOperand)
            if (operand.isEmpty()) {
                return when (op) {
                    "=" -> Condition { it.isEmpty() }
                    "!=" -> Condition { it.isNotEmpty() }
                    else -> throw FilterSyntax("{op} needs a value after it".loc("op" to op))
                }
            }
            val quoted = typedOperand.startsWith("\"")
            if ((op == "=" || op == "!=") && !quoted && ('*' in operand || '?' in operand)) {
                val like = wildcard(operand, fromStart = true, toEnd = true)
                return if (op == "=") like else Condition { !like.matches(it) }
            }
            val number = operand.toDoubleOrNull()
            return Condition { cell ->
                val cellNumber = number?.let { cell.trim().toDoubleOrNull() }
                // A value that is no number is neither more nor less than one, as spreadsheets compare.
                if (number != null && cellNumber == null && op != "=" && op != "!=") return@Condition false
                val order = if (number != null && cellNumber != null) cellNumber.compareTo(number) else cell.compareTo(operand, ignoreCase = true)
                when (op) {
                    "=" -> order == 0
                    "!=" -> order != 0
                    ">" -> order > 0
                    "<" -> order < 0
                    ">=" -> order >= 0
                    else -> order <= 0
                }
            }
        }

        /** `a..b`: between them, both included; null where [typed] is not one. */
        private fun between(typed: String): Condition? {
            val at = typed.indexOf("..")
            if (at <= 0 || at + 2 >= typed.length || typed.indexOf("..", at + 2) >= 0) return null
            val low = typed.substring(0, at).trim()
            val high = typed.substring(at + 2).trim()
            if (low.isEmpty() || high.isEmpty() || low.endsWith(".") || high.startsWith(".")) return null
            val lowNumber = low.toDoubleOrNull()
            val highNumber = high.toDoubleOrNull()
            if (lowNumber != null && highNumber != null) {
                return Condition { cell ->
                    val n = cell.trim().toDoubleOrNull()
                    n != null && n in lowNumber..highNumber
                }
            }
            return Condition { cell -> cell.compareTo(low, ignoreCase = true) >= 0 && cell.compareTo(high, ignoreCase = true) <= 0 }
        }

        private fun regex(typed: String): Condition {
            val end = typed.lastIndexOf('/')
            if (end == 0) throw FilterSyntax("A regular expression is left open: end it with /".loc)
            if (typed.substring(end + 1).isNotBlank()) throw FilterSyntax("Nothing goes after a regular expression's closing /".loc)
            val pattern = typed.substring(1, end)
            val regex = try {
                Regex(pattern, RegexOption.IGNORE_CASE)
            } catch (failure: Exception) {
                throw FilterSyntax(failure.message?.lineSequence()?.firstOrNull() ?: "The regular expression does not read".loc)
            }
            return Condition { regex.containsMatchIn(it) }
        }

        /** `*` any run of characters, `?` any one; held from the value's start where [fromStart], to its end where [toEnd]. */
        private fun wildcard(text: String, fromStart: Boolean, toEnd: Boolean): Condition {
            val pattern = StringBuilder()
            if (fromStart) pattern.append('^')
            for (c in text) when (c) {
                '*' -> pattern.append("[\\s\\S]*")
                '?' -> pattern.append("[\\s\\S]")
                else -> pattern.append(Regex.escape(c.toString()))
            }
            if (toEnd) pattern.append('$')
            val regex = Regex(pattern.toString(), RegexOption.IGNORE_CASE)
            return Condition { regex.containsMatchIn(it) }
        }
    }
}

/**
 * A column's values let through by its value list, as Excel's: those in [values] where [keep], all but them where not.
 * Every value shows where [keep] is false and [values] is empty.
 */
data class ValueFilter(val values: Set<String>, val keep: Boolean) {
    fun matches(value: String?): Boolean = ((value ?: "") in values) == keep

    /** Whether it lets every value through. */
    val all: Boolean get() = !keep && values.isEmpty()

    /** With [value] let through where [shown], else held back. */
    fun with(value: String, shown: Boolean): ValueFilter = if (shown == keep) copy(values = values + value) else copy(values = values - value)

    /** With every one of [these] let through where [shown], else held back. */
    fun withAll(these: Collection<String>, shown: Boolean): ValueFilter = if (shown == keep) copy(values = values + these) else copy(values = values - these.toSet())

    /** In words, as a column's name and a chip show it: the values themselves where they are few, else how many. */
    val said: String get() {
        val some = if (values.size > 3) "{count} values".loc("count" to values.size) else values.joinToString(", ") { it.ifEmpty { "(empty)".loc }.replace('\n', '⏎') }
        return if (keep) some else "not {what}".loc("what" to some)
    }

    companion object {
        val ALL = ValueFilter(emptySet(), keep = false)

        /** Only [value], as a cell's "Show only this value" asks. */
        fun only(value: String) = ValueFilter(setOf(value), keep = true)

        /** Every value but [value], as a cell's "Hide this value" asks. */
        fun not(value: String) = ValueFilter(setOf(value), keep = false)
    }
}

/** What a column lets through: what is typed in its field and its value list, both. */
class ColumnFilter(private val typed: CellFilter?, private val values: ValueFilter?) {
    fun matches(value: String?): Boolean = (values == null || values.matches(value)) && (typed == null || typed.matches(value))

    companion object {
        /** Every column's filter from what is [typed] and the value lists' [values], by column; only those that filter. */
        fun all(typed: Map<Int, String>, values: Map<Int, ValueFilter>): List<Pair<Int, ColumnFilter>> =
            (typed.keys + values.keys).mapNotNull { column ->
                val t = typed[column]?.let(CellFilter::of)
                val v = values[column]?.takeUnless { it.all }
                if (t == null && v == null) null else column to ColumnFilter(t, v)
            }.sortedBy { it.first }
    }
}
