package ditto.ide.textmate

/** An expression [Oniguruma] compiled, held in Oniguruma's memory until nothing holds this. */
expect class OnigurumaExpression

/**
 * Oniguruma 6.9.5 itself, as VS Code runs TextMate grammars' expressions (vscode-oniguruma: UTF-8, capture groups,
 * Oniguruma's default syntax): native code linked into a native program, its WebAssembly build on the JVM. It reads what
 * joni (the JVM's port) cannot: lookbehinds of varying length (`(?<=(?>["']|^)[\t ]*+):`), intervals written high to low
 * (`{2,0}`), and code point lists (`\x{FEFF FFFE}`).
 */
expect object Oniguruma {
    /** Makes Oniguruma ready (on the JVM, its module read and its memory made) off the interface's thread before it is needed. */
    fun warm()

    /** [source] compiled; null, or an expression that never matches, where Oniguruma cannot read it. */
    fun compile(source: String): OnigurumaExpression?

    /**
     * The first match of [expression] in [bytes] (UTF-8) from byte [start], as byte offsets of each capture (start and
     * end, -1 for a capture that took nothing); null for none.
     */
    fun search(expression: OnigurumaExpression, bytes: ByteArray, start: Int): IntArray?
}
