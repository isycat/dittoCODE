package ditto.ide.code

/**
 * Whether a whole-text problem check fits the memory it may take: the most it holds at once, [bytesPerChar] for each of the
 * text's [chars] (measured on generated YAML, TOML and JSON, docs/ide-performance.md), within a quarter of the heap, so a
 * check never starves the editor it runs beside. A check that does not fit is not run; the text is shown without its problems.
 */
object CheckMemory {
    /** YAML's streamed problem checks: scans LinesText directly and releases completed block-collection items as they parse. */
    const val YAML = 4

    /** TOML's syntax tree and tables (25 measured). */
    const val TOML = 30

    /** TOML's streamed syntax and table-rule checks: only open table keys are kept. */
    const val TOML_STREAM = 4

    /** JSON's checks: streamed in place over LinesText without copying the text. */
    const val JSON = 1

    fun fits(chars: Int, bytesPerChar: Int, heap: Long = maxHeapBytes()): Boolean =
        chars.toLong() * bytesPerChar <= heap / 4
}
