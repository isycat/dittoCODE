package ditto.ide.textmate

/** An expression joni compiled. */
expect class JoniExpression

/**
 * joni, Oniguruma's Java port, where there is one (the JVM): it searches the expressions it reads faster there than
 * Oniguruma's WebAssembly build. Elsewhere there is none, and every expression goes to [Oniguruma].
 */
expect object Joni {
    /** [source] compiled; null where joni cannot read it, or there is no joni. */
    fun compile(source: String): JoniExpression?

    /**
     * The first match of [expression] in [bytes] (UTF-8) beginning from byte [start] and before byte [range], as byte
     * offsets of each capture (start and end, -1 for a capture that took nothing); null for none.
     */
    fun search(expression: JoniExpression, bytes: ByteArray, start: Int, range: Int): IntArray?
}

/** [value]'s identity hash, as the system gives it: equal objects that are not the same object differ. */
internal expect fun identityHash(value: Any): Int
