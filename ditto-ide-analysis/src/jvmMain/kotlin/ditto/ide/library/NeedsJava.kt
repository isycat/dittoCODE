package ditto.ide.library

/**
 * What of a project's own the analysis runs from its jars, as it runs: a compiler plugin, a script's template. In Java any
 * can be loaded. Compiled natively ([AnalysisServer]), only what was compiled in can, and what [say]s it could not be
 * loaded has the program go on with its Java.
 */
internal object NeedsJava {
    /** What could not be loaded, and why; null where all could. */
    @Volatile
    var why: String? = null
        private set

    fun say(why: String) {
        this.why = this.why ?: why
    }

    /** As the library starts: for tests, which share a process with those that leave plugins out. */
    fun forget() {
        why = null
    }
}
