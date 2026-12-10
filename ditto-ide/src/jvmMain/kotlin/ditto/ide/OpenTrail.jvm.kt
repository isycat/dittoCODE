package ditto.ide

import toolkit.crash.Crashes

/**
 * What a file open has done, kept for a crash report: a process that dies with no stack still says which step of which
 * file it was in. The last steps stay, oldest dropped first ([Crashes.context], "opening a file").
 */
actual object OpenTrail {
    private val trail = Crashes.context.trail("opening a file", 12)

    /** [step] of opening [name], as `open requested`, `read`, `document made`, `shown as live`, `first layout`, `first paint`. */
    actual fun step(step: String, name: String) = trail.add("$step: $name")
}
