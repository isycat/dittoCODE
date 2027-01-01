package ditto.ide.code

/**
 * A part of a text that folds, as IntelliJ's fold regions: from [start] to [end] (offsets of the text it was found in),
 * shown as [placeholder] while collapsed; [collapsedByDefault] where it starts collapsed as the file opens.
 */
data class FoldRegion(val start: Int, val end: Int, val placeholder: String, val collapsedByDefault: Boolean = false)

/** How a language finds its fold regions in a text (IntelliJ's `FoldingBuilder`); it may take a while, so it runs off the interface's thread. */
fun interface FoldingProvider {
    fun regions(text: CharSequence): List<FoldRegion>

    /** [regions], without holding the thread where another finds them, as a page's does, which has only one. */
    suspend fun found(text: CharSequence): List<FoldRegion> = regions(text)
}
